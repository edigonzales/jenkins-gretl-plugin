#!/usr/bin/env python3
"""Exercise the installed plugin's native start, checkout and basic GRETL demos."""

import argparse
import base64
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
PROCESSING_RUN_LABEL = "ch.so.agi.gretl.processing-run"


def form(job, user="demo-starter", branch="main"):
    return get_json("gretl/form?" + urlencode({"job": job, "branch": branch}), user=user)["data"]


def submit(token, user="demo-starter"):
    return json.loads(post("gretl/start", urlencode({"token": token}).encode(), user=user))["data"]


def start(job, user="demo-starter", branch="main"):
    return submit(form(job, user=user, branch=branch)["token"], user=user)


def signed_form_payload(token):
    encoded = token.split(".", 1)[0]
    return json.loads(base64.urlsafe_b64decode(encoded + "=" * (-len(encoded) % 4)))


def processing_run_id(token):
    return str(uuid.UUID(signed_form_payload(token)["id"]))


def processing_resources(run_id):
    label = f"label={PROCESSING_RUN_LABEL}={run_id}"
    return {
        "container": command("docker", "container", "ls", "-a", "--filter", label, "--format", "{{.Names}}"),
        "network": command("docker", "network", "ls", "--filter", label, "--format", "{{.Name}}"),
        "volume": command("docker", "volume", "ls", "--filter", label, "--format", "{{.Name}}"),
    }


def docker_time():
    return command("docker", "info", "--format", "{{.SystemTime}}")


def processing_events(run_id, since):
    names = {f"gretl-processing-{kind}-{run_id}" for kind in ("db", "net", "data")}
    found = []
    lines = command("docker", "events", "--since", since, "--until", docker_time(),
                    "--format", "{{json .}}").splitlines()
    for line in lines:
        event = json.loads(line)
        actor = event["Actor"]
        if actor["ID"] in names or actor["Attributes"].get("name") in names:
            found.append(f"{event['Type']} {event['Action']}")
    return found


def expect_http(status, field, operation):
    try:
        operation()
    except urllib.error.HTTPError as error:
        message = error.read().decode(error.headers.get_content_charset() or "latin-1")
        title = re.search(r"<title>([^<]*)</title>", message)
        assert error.code == status and field in message, (error.code, title.group(1) if title else "")
    else:
        raise AssertionError(f"Expected HTTP {status} with {field}")


def admin_script(script):
    output = post("scriptText", urlencode({"script": script + "\nprintln 'GRETL_TEST_OK'"}).encode()).decode()
    assert "GRETL_TEST_OK" in output.splitlines(), output


def run_number(queued):
    return until(
        lambda: (get_json(f"queue/item/{queued['queueId']}/api/json").get("executable") or {}).get("number"),
        f"Queue #{queued['queueId']} did not yield a run number",
    )


def native_path(queued):
    return f"job/{queued['item']}/{run_number(queued)}"


def verify_artifact(job, queued, expected=None, *, user="demo-admin"):
    run = native_path(queued)
    result = until(lambda: get_json(f"{run}/api/json", user=user).get("result"), f"{job} did not finish")
    console = request(f"{run}/consoleText", user=user).decode()
    assert result == "SUCCESS", console
    assert queued["revision"] in console, console
    if expected is None:
        expected = (ROOT / "demo" / "gretljobs" / job / "input.txt").read_bytes()
    actual = gzip.decompress(request(f"{run}/artifact/{job}/build/result.txt.gz", user=user))
    assert actual == expected
    print(f"{job}: job definition, exact checkout and native artifact verified for run {run.rsplit('/', 1)[-1]}")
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
    source = (ROOT / "demo" / "gretljobs" / "simple_gretl3" / "job.yaml").read_text()
    cases = {
        "legacy": (source.replace("version: 2", "version: 1"), "version"),
        "label": (source + "nodeLabel: demo-gretl3\n", "nodeLabel"),
        "controller": (source.replace("profile: gretl3", "profile: test-controller"), "nodeLabel"),
        "volume": (source + "volumes: [reference, absent-volume]\n", "volumes"),
        "cpu": (source + "execution: {cpus: 5}\n", "cpus"),
        "memory": (source + "execution: {memoryMiB: 2049}\n", "memoryMiB"),
        "notification": (source + "execution: {notification: absent-mail}\n", "notification"),
        "lock": (source + "execution: {lockResource: absent-lock}\n", "lockResource"),
    }
    names = {f"invalid_{case}_{marker}": (definition, field) for case, (definition, field) in cases.items()}
    changes = []
    for name, (definition, _) in names.items():
        changes.extend([
            f"mkdir {name}",
            f"cp simple_gretl3/build.gradle {name}/build.gradle",
            f"cat > {name}/job.yaml <<'GRETL_YAML'",
            definition.rstrip(),
            "GRETL_YAML",
        ])
    original, updated = fixture_commit(branch, changes)
    try:
        admin_script("""
            import ch.so.agi.jenkins.gretl.GretlConfiguration
            import jenkins.model.Jenkins
            def config = GretlConfiguration.get()
            assert !config.profiles.any { it.name == 'test-controller' }
            def image = config.profiles.find { it.name == 'gretl3' }.image
            def controllerLabel = Jenkins.get().selfLabel.name
            config.setProfiles(config.profiles + new GretlConfiguration.Profile('test-controller', controllerLabel, image, ['main']))
        """)
        try:
            before = {item["name"] for item in get_json("api/json?tree=jobs[name]")["jobs"]}
            for name, (_, field) in names.items():
                expect_http(400, field, lambda: start(name))
            after = {item["name"] for item in get_json("api/json?tree=jobs[name]")["jobs"]}
            assert before == after, "An invalid definition left a native job behind"
            catalog = get_json("gretl/catalog", user="demo-starter")["data"]["jobs"]
            entries = {entry["path"]: entry for entry in catalog}
            assert entries["simple_gretl3"]["canBuild"]
            assert all(field in entries[name]["error"] for name, (_, field) in names.items())
        finally:
            admin_script("""
                def config = ch.so.agi.jenkins.gretl.GretlConfiguration.get()
                config.setProfiles(config.profiles.findAll { it.name != 'test-controller' })
            """)
        print("REST and catalog rejected V1, job-level or controller labels, unknown resources and excessive CPU/RAM")
    finally:
        git_fixture("update-ref", branch, original, updated)


def resource_branch_policy():
    name = "adhoc/resources-" + uuid.uuid4().hex[:8]
    with fixture_branch(name):
        assert form("simple_gretl3", branch=name)["definition"]["profile"] == "gretl3"
        cases = {"database_processing": "processingDatabase", "scheduled": "volumes"}
        branch_query = urlencode({"branch": name})
        catalog = get_json(f"gretl/catalog?{branch_query}", user="demo-starter")["data"]
        entries = {entry["path"]: entry for entry in catalog["jobs"]}
        for job, field in cases.items():
            expect_http(400, field, lambda: form(job, branch=name))
            assert field in entries[job]["error"] and not entries[job].get("canBuild")

        # Obtain a valid signed form, then verify that POST uses the current DB branch allowlist.
        admin_script(f"""
            import ch.so.agi.jenkins.gretl.GretlConfiguration
            def config = GretlConfiguration.get()
            def db = config.processingDatabase
            assert db.branches == ['main']
            config.setProcessingDatabase(new GretlConfiguration.ProcessingDatabase(
                db.image, db.databaseCredentialsId, ['main', {json.dumps(name)}]))
        """)
        try:
            token = form("database_processing", branch=name)["token"]
        finally:
            admin_script("""
                import ch.so.agi.jenkins.gretl.GretlConfiguration
                def config = GretlConfiguration.get()
                def db = config.processingDatabase
                config.setProcessingDatabase(new GretlConfiguration.ProcessingDatabase(
                    db.image, db.databaseCredentialsId, ['main']))
            """)
        run_id = processing_run_id(token)
        since = docker_time()
        expect_http(400, "processingDatabase", lambda: submit(token))
        assert not processing_events(run_id, since)
        assert not any(processing_resources(run_id).values())
    print("A new branch rejects restricted DB/volume requests and a stale signed start provisions no processing resources")


def successful_processing_job():
    job = "database_processing"
    token = form(job)["token"]
    run_id = processing_run_id(token)
    since = docker_time()
    verify_artifact(job, submit(token), b'"wkt","srid"\n"POINT(2600000 1200000)","2056"\n')
    events = processing_events(run_id, since)
    assert {"container create", "network create", "volume create"}.issubset(events), events
    assert not any(processing_resources(run_id).values())
    print("A successful processing run provisions its own PostGIS resources and removes them before finishing")


def failed_processing_start():
    job = "database_processing"
    token = form(job)["token"]
    run_id = processing_run_id(token)
    name = f"gretl-processing-db-{run_id}"
    image = command("docker", "compose", "exec", "-T", "gretl3", "printenv", "GRETL_IMAGE")
    foreign = command("docker", "create", "--name", name, "--entrypoint", "/bin/true", image)
    try:
        since = docker_time()
        run = native_path(submit(token))
        result = until(lambda: get_json(f"{run}/api/json").get("result"), "Conflicting database start did not finish")
        log = request(f"{run}/consoleText").decode()
        assert result == "FAILURE", log
        assert "Processing-DB starten" in log and name in log, log
        assert "PostGIS-Ergebnis publizieren" not in log and not get_json(f"{run}/api/json")["artifacts"], log
        assert command("docker", "container", "inspect", "--format", "{{.Id}}", name) == foreign
        events = processing_events(run_id, since)
        assert {"network create", "volume create"}.issubset(events), events
        assert not any(processing_resources(run_id).values()), events
    finally:
        if command("docker", "container", "ls", "-aq", "--filter", f"id={foreign}"):
            command("docker", "container", "rm", "-v", foreign)
    print("A conflicting database container fails provisioning, cleans partial resources and preserves the foreign container")


def start_rechecks_resource_limits():
    branch = "refs/heads/main"
    job = "resource_recheck_" + uuid.uuid4().hex[:8]
    original, updated = fixture_commit(branch, [
        f"cp -R simple_gretl3 {job}",
        f"printf '\\nexecution: {{cpus: 2}}\\n' >> {job}/job.yaml",
    ])
    try:
        token = form(job)["token"]
        before = {entry["id"] for entry in get_json("queue/api/json")["items"]}
        admin_script("""
            import ch.so.agi.jenkins.gretl.GretlConfiguration
            def config = GretlConfiguration.get()
            assert config.limits.cpus == 4 && config.limits.memoryMiB == 2048
            config.setLimits(new GretlConfiguration.ResourceLimits(1, 2048))
        """)
        try:
            expect_http(400, "cpus", lambda: submit(token))
            assert not ({entry["id"] for entry in get_json("queue/api/json")["items"]} - before)
        finally:
            admin_script("""
                import ch.so.agi.jenkins.gretl.GretlConfiguration
                GretlConfiguration.get().setLimits(new GretlConfiguration.ResourceLimits(4, 2048))
            """)
        print("Direct POST with a signed form rechecked the current resource limit before queueing")
    finally:
        git_fixture("update-ref", branch, original, updated)


def smoke_job():
    until(lambda: get_json("gretl/catalog", user="demo-starter"), "GRETL did not start", timeout=180)
    token = form("simple_gretl3")["token"]
    run_id = processing_run_id(token)
    since = docker_time()
    queued = submit(token)
    run = verify_artifact("simple_gretl3", queued, user="demo-reader")
    assert not processing_events(run_id, since) and not any(processing_resources(run_id).values())
    print("An ordinary GRETL job creates no Processing-DB resources")
    expect_http(403, "Build", lambda: form("simple_gretl3", user="demo-reader"))
    expect_http(403, "Build", lambda: post(f"{run.rsplit('/', 1)[0]}/build", user="demo-reader"))
    print("The read-only user can read the result, while Jenkins refuses both start paths")
    return queued, run


def main():
    queued, run = smoke_job()
    for path in ("simple_gretl3", "does_not_exist"):
        expect_http(404, "nicht verfügbar", lambda: start(path, user="demo-limited"))
    expect_http(405, "", lambda: request("gretl/start?job=simple_gretl3", user="demo-starter"))
    post(f"job/{queued['item']}/build", user="demo-starter")
    assert not any(item["task"]["name"] == queued["item"] for item in get_json("queue/api/json")["items"])
    assert get_json(f"{run}/api/json")["number"] == get_json(f"job/{queued['item']}/lastBuild/api/json")["number"]

    successful_processing_job()
    failed_processing_start()

    invalid_definitions()
    resource_branch_policy()
    start_rechecks_resource_limits()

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
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--smoke", action="store_true", help="Only run the GRETL smoke and permission checks")
    if parser.parse_args().smoke:
        smoke_job()
    else:
        main()
