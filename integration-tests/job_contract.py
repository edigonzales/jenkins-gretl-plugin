#!/usr/bin/env python3
"""Exercise the installed plugin's native start, checkout and basic GRETL demos."""

import gzip
import json
import re
import shlex
import subprocess
import urllib.error
import uuid
from contextlib import contextmanager
from pathlib import Path
from urllib.parse import urlencode

from smoke import command, get_json, post, request, until

ROOT = Path(__file__).resolve().parents[1]


def form(job, user="demo-starter", branch="main"):
    return get_json("gretl/form?" + urlencode({"job": job, "branch": branch}), user=user)["data"]


def submit(token, user="demo-starter"):
    return json.loads(post("gretl/start", urlencode({"token": token}).encode(), user=user))["data"]


def start(job, user="demo-starter", branch="main"):
    return submit(form(job, user=user, branch=branch)["token"], user=user)


def expect_http(status, field, operation):
    try:
        operation()
    except urllib.error.HTTPError as error:
        message = error.read().decode(error.headers.get_content_charset() or "latin-1")
        title = re.search(r"<title>([^<]*)</title>", message)
        assert error.code == status and field in message, (error.code, title.group(1) if title else "")
    else:
        raise AssertionError(f"Expected HTTP {status} with {field}")


def verify_artifact(job, queued, expected=None):
    number = until(
        lambda: get_json(f"queue/item/{queued['queueId']}/api/json").get("executable", {}).get("number"),
        f"{job} did not leave the initial queue",
    )
    run = f"job/{queued['item']}/{number}"
    result = until(lambda: get_json(f"{run}/api/json").get("result"), f"{job} did not finish")
    console = request(f"{run}/consoleText").decode()
    assert result == "SUCCESS", console
    assert queued["revision"] in console, console
    if expected is None:
        expected = (ROOT / "demo" / "gretljobs" / job / "input.txt").read_bytes()
    actual = gzip.decompress(request(f"{run}/artifact/{job}/build/result.txt.gz"))
    assert actual == expected
    print(f"{job}: schema, exact checkout and native artifact verified for run {number}")
    return run


FIXTURE = ("docker", "compose", "exec", "-T", "git-fixture")
REPOSITORY = "/srv/gretljobs.git"


def git_fixture(*args):
    return command(*FIXTURE, "git", "--git-dir", REPOSITORY, *args)


@contextmanager
def fixture_branch(name, source="refs/heads/main"):
    ref = "refs/heads/" + name
    git_fixture("update-ref", ref, source, "0" * 40)
    try:
        yield ref
    finally:
        git_fixture("update-ref", "-d", ref)


def fixture_commit(branch, changes):
    original = git_fixture("rev-parse", branch)
    commands = [
        "set -eu",
        'workdir=$(mktemp -d)',
        f'git --git-dir={REPOSITORY} worktree add -q --detach "$workdir" {original}',
        f"""trap 'git --git-dir={REPOSITORY} worktree remove --force "$workdir"' EXIT""",
        'cd "$workdir"',
        *changes,
        "git add .",
        "git -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm 'Temporärer Integrationstest'",
        'updated=$(git rev-parse HEAD)',
        f'git --git-dir={REPOSITORY} update-ref {shlex.quote(branch)} "$updated" {original}',
        r'printf "%s\n" "$updated"',
    ]
    updated = subprocess.check_output((*FIXTURE, "sh", "-s"), input="\n".join(commands) + "\n", text=True).strip()
    return original, updated


def invalid_definitions():
    branch = "refs/heads/main"
    marker = uuid.uuid4().hex[:10]
    names = [f"invalid_{case}_{marker}" for case in ("missing", "empty", "forbidden")]
    source = (ROOT / "demo" / "gretljobs" / "simple_gretl3" / "job.yaml").read_text()
    label = "nodeLabel: demo-gretl3\n"
    cases = (source.replace(label, ""), source.replace(label, "nodeLabel: ''\n"),
             source.replace(label, "nodeLabel: built-in\n"))
    changes = []
    for name, definition in zip(names, cases):
        changes.extend([
            f"mkdir {name}",
            f"cp simple_gretl3/build.gradle {name}/build.gradle",
            f"cat > {name}/job.yaml <<'GRETL_YAML'",
            definition.rstrip(),
            "GRETL_YAML",
        ])
    original, updated = fixture_commit(branch, changes)
    try:
        before = {item["name"] for item in get_json("api/json?tree=jobs[name]")["jobs"]}
        for name in names:
            expect_http(400, "nodeLabel", lambda: start(name))
        after = {item["name"] for item in get_json("api/json?tree=jobs[name]")["jobs"]}
        assert before == after, "An invalid definition left a native job behind"
        catalog = get_json("gretl/catalog", user="demo-starter")["data"]["jobs"]
        entries = {entry["path"]: entry for entry in catalog}
        assert entries["simple_gretl3"]["canBuild"]
        assert all("nodeLabel" in entries[name]["error"] for name in names)
        print("REST rejected missing, empty and administratively forbidden node labels")
    finally:
        git_fixture("update-ref", branch, original, updated)


def main():
    until(lambda: get_json("api/json"), "Jenkins did not start")
    for path in ("simple_gretl3", "does_not_exist"):
        expect_http(404, "nicht verfügbar", lambda: start(path, user="demo-limited"))
    queued = start("simple_gretl3")
    run = verify_artifact("simple_gretl3", queued)
    expect_http(403, "Build", lambda: start("simple_gretl3", user="demo-reader"))
    expect_http(405, "", lambda: request("gretl/start?job=simple_gretl3", user="demo-starter"))
    post(f"job/{queued['item']}/build", user="demo-starter")
    assert not any(item["task"]["name"] == queued["item"] for item in get_json("queue/api/json")["items"])
    assert get_json(f"{run}/api/json")["number"] == get_json(f"job/{queued['item']}/lastBuild/api/json")["number"]

    verify_artifact("database_processing", start("database_processing"),
                    b'"wkt","srid"\n"POINT(2600000 1200000)","2056"\n')

    invalid_definitions()

    command("docker", "compose", "stop", "gretl2")
    try:
        until(lambda: get_json("computer/gretl2/api/json")["offline"], "Stopped gretl2 is still online")
        queued = start("simple_gretl2")
        until(
            lambda: any("gretl2" in str(item.get("why")) for item in get_json("queue/api/json")["items"]),
            "The run did not explicitly wait for the required agent",
        )
        print("A must-match label with a stopped agent waits in the native Jenkins queue")
    finally:
        command("docker", "compose", "start", "gretl2")
    verify_artifact("simple_gretl2", queued)


if __name__ == "__main__":
    main()
