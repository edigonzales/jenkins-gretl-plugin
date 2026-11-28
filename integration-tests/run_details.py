#!/usr/bin/env python3
"""Live P6 checks of native queue entries, runs, artifacts, logs and cancellation."""

import base64
import gzip
import json
import re
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen
from uuid import uuid4

from job_contract import expect_http, fixture_commit, form, git_fixture, start
from parameters import start as start_with_parameters
from smoke import BASE, command, get_json, post, request, until


READER = "demo-reader"
STARTER = "demo-starter"
LIMITED = "demo-limited"


def details(queued, number, user=READER):
    query = urlencode({"item": queued["item"], "number": number})
    return get_json("gretl/run?" + query, user=user)["data"]


def run_number(queued):
    return until(
        lambda: get_json(f"queue/item/{queued['queueId']}/api/json").get("executable", {}).get("number"),
        "The job did not leave the initial queue",
    )


def native_result(path):
    run = get_json(path + "/api/json")
    return None if run["building"] else run["result"]


def reject_native_read(path):
    try:
        request(path, user=LIMITED)
    except HTTPError as error:
        assert error.code in (403, 404), (path, error.code)
    else:
        raise AssertionError(f"A user without Job/Read could access {path}")


def progressive(path, offset):
    # Offsets refer to the native log storage, which can contain console annotations.
    assert not urlsplit(path).netloc and path.startswith("job/")
    credentials = base64.b64encode(f"{READER}:{READER}".encode()).decode()
    url = BASE + "/" + path + "?" + urlencode({"start": offset})
    with urlopen(Request(url, headers={"Authorization": "Basic " + credentials}), timeout=10) as response:
        return response.read(), int(response.headers["X-Text-Size"]), response.headers.get("X-More-Data") == "true"


def plain_log(content):
    notes = rb"\x1b\[8mha:////[A-Za-z0-9+/=]+\x1b\[0m"
    return re.sub(notes, b"", content).replace(b"\r\n", b"\n")


def successful_run():
    values = {"title": "Ergebnis für P6", "count": "7"}
    queued = start_with_parameters(form("parameters")["token"], values)
    number = run_number(queued)
    path = f"job/{queued['item']}/{number}"
    status = until(lambda: native_result(path), "The parameter job did not finish")
    assert status == "SUCCESS", request(path + "/consoleText").decode()

    detail = details(queued, number)
    assert detail["item"] == queued["item"] and detail["number"] == number
    assert detail["url"].rstrip("/") == path
    assert (detail["branch"], detail["status"], detail["revision"]) == ("main", "SUCCESS", queued["revision"])
    assert detail["image"] == command("docker", "compose", "exec", "-T", "gretl3", "printenv", "GRETL_IMAGE")
    plugins = get_json("pluginManager/api/json?tree=plugins[shortName,version]")["plugins"]
    assert detail["pluginVersion"] == next(plugin["version"] for plugin in plugins if plugin["shortName"] == "jenkins-gretl")
    assert detail["start"] > 0 and "demo-starter" in detail["trigger"]
    assert not detail["canCancel"]
    assert [stage["name"] for stage in detail["stages"]] == [
        "Jobdateien laden", "Werte ausgeben", "Ergebnisse sichern",
    ]
    displayed = {parameter["label"]: parameter["value"] for parameter in detail["parameters"]}
    assert displayed["Titel"] == values["title"] and str(displayed["Anzahl"]) == values["count"]

    artifact, = detail["artifacts"]
    assert artifact["name"] and artifact["url"] == path + "/artifact/parameters/build/result.txt.gz"
    archived = json.loads(gzip.decompress(request(artifact["url"], user=READER)))
    assert archived["title"] == values["title"] and archived["count"] == int(values["count"])

    log = request(detail["downloadUrl"], user=READER)
    assert queued["revision"].encode() in log and b"Finished: SUCCESS" in log
    for native_url in (artifact["url"], detail["downloadUrl"], detail["logUrl"]):
        reject_native_read(native_url)
    for item, run in [(queued["item"], number), (queued["item"], 1000000000), ("nicht_vorhanden", number)]:
        query = urlencode({"item": item, "number": run})
        expect_http(404, "", lambda: get_json("gretl/run?" + query, user=LIMITED))
    expect_http(404, "", lambda: details(queued, 1000000000))

    runs = get_json("gretl/runs", user=READER)["data"]["runs"]
    assert any(run["item"] == queued["item"] and run["number"] == number and run["status"] == "SUCCESS"
               for run in runs)
    hidden = get_json("gretl/runs", user=LIMITED)["data"]["runs"]
    assert not any(run.get("item") == queued["item"] for run in hidden)
    print("Successful run: native metadata, ordered stages, submitted parameters, artifact and read access verified")


def failed_run():
    queued = start("failure")
    number = run_number(queued)
    path = f"job/{queued['item']}/{number}"
    status = until(lambda: native_result(path), "The failure demo did not finish")
    assert status == "FAILURE", request(path + "/consoleText").decode()
    detail = details(queued, number)
    assert detail["status"] == "FAILURE" and not detail["artifacts"]
    assert any(stage["name"] == "Fehlende Datei komprimieren" and stage["status"] == "FAILURE"
               for stage in detail["stages"])
    console = request(detail["downloadUrl"], user=READER)
    assert b"datenquelle-fehlt.txt" in console and b"Finished: FAILURE" in console
    print("Failure demo: original GRETL reports its missing input, and Jenkins records a failed stage and run")


def active_container(job):
    agent = ("docker", "compose", "exec", "-T", "gretl3")
    volume = command(*agent, "printenv", "GRETL_WORKSPACE_VOLUME")
    docker = (*agent, "docker")
    candidates = command(*docker, "ps", "--filter", "name=^/gretl-", "--filter", f"volume={volume}",
                         "--format", "{{.ID}}").splitlines()
    if not candidates:
        return None
    containers = command(*docker, "inspect", "--format", "{{.Id}} {{.Config.WorkingDir}}", *candidates)
    matching = [container.split(" ", 1)[0] for container in containers.splitlines()
                if container.endswith(" /workspace/" + job)]
    assert len(matching) <= 1, matching
    return matching[0] if matching else None


def cancel_run():
    job = "cancel_fixture_" + uuid4().hex[:10]
    ref = "refs/heads/main"
    original, updated = fixture_commit(ref, [
        f"mkdir {job}",
        f"cp simple_gretl3/build.gradle {job}/build.gradle",
        f"cat > {job}/job.yaml <<'GRETL_YAML'",
        "version: 1",
        "name: Abbruchprüfung",
        "description: Langer Lauf zur Prüfung des nativen Abbruchs.",
        "nodeLabel: demo-gretl3",
        "profile: gretl3",
        "timeoutMinutes: 4",
        "steps:",
        "  - name: Auf Abbruch warten",
        "    task: waitForCancellation",
        "GRETL_YAML",
    ])
    queued = None
    path = None
    aborted = False
    try:
        post("quietDown")
        try:
            queued = start(job)
            identifier = queued["queueId"]
            pending = until(lambda: next((run for run in get_json("gretl/runs", user=STARTER)["data"]["runs"]
                                          if run.get("queueId") == identifier and run["status"] == "QUEUED"), None),
                            "The initial queue entry was not shown")
            assert pending["item"] == queued["item"] and pending["queueReason"] and pending["canCancel"]
            assert pending["cancelUrl"] == f"queue/cancelItem?id={identifier}"
            expect_http(422, "", lambda: post(pending["cancelUrl"], user=READER))
            assert any(run.get("queueId") == identifier for run in get_json("gretl/runs")["data"]["runs"])
        finally:
            post("cancelQuietDown")

        number = run_number(queued)
        path = f"job/{queued['item']}/{number}"
        detail = details(queued, number, user=STARTER)
        assert detail["canCancel"] and detail["cancelUrl"] == path + "/stop"
        reject_native_read(detail["logUrl"])
        expect_http(403, "", lambda: request(detail["cancelUrl"], data=b"", user=STARTER))

        def initial_output():
            text, offset, more = progressive(detail["logUrl"], 0)
            return (text, offset) if text and offset > 0 and more else None

        first, offset = until(initial_output, "The native incremental log did not report running output")
        until(lambda: b"GRETL-Abbruchtest gestartet" in request(detail["downloadUrl"], user=READER),
              "The dedicated GRETL container did not reach the long-running task")
        assert details(queued, number, user=STARTER)["status"] == "RUNNING"
        assert not details(queued, number, user=READER)["canCancel"]
        expect_http(403, "", lambda: post(detail["cancelUrl"], user=READER))
        assert get_json(path + "/api/json", user=READER)["building"]

        container = until(lambda: active_container(job), "The long-running fixture container was not found")
        agent = ("docker", "compose", "exec", "-T", "gretl3")
        workspace = f"/work/workspace/{queued['item']}/{job}"
        command(*agent, "test", "-d", workspace)

        post(detail["cancelUrl"], user=STARTER)
        result = until(lambda: native_result(path), "Jenkins did not terminate the GRETL run")
        aborted = result == "ABORTED"
        assert aborted, result
        assert details(queued, number)["status"] == "ABORTED"
        rest, end, more = progressive(detail["logUrl"], offset)
        complete = request(detail["downloadUrl"], user=READER)
        assert rest and end > offset and not more
        assert plain_log(first + rest) == complete and b"Finished: ABORTED" in complete
        empty, unchanged, more = progressive(detail["logUrl"], end)
        assert not empty and unchanged == end and not more

        until(lambda: not command(*agent, "docker", "ps", "-a", "--filter", f"id={container}", "-q"),
              "The cancelled GRETL container remained", timeout=30)
        command(*agent, "test", "!", "-e", workspace)
        print("Queued and active cancellation: ACL and CSRF, incremental offsets, native result and cleanup verified")
    finally:
        try:
            if path and not aborted and get_json(path + "/api/json")["building"]:
                post(path + "/stop", user=STARTER)
                until(lambda: native_result(path), "The retained test run did not terminate", timeout=30)
            elif queued and not path:
                state = get_json(f"queue/item/{queued['queueId']}/api/json")
                executable = state.get("executable")
                if executable:
                    native = f"job/{queued['item']}/{executable['number']}"
                    if get_json(native + "/api/json")["building"]:
                        post(native + "/stop", user=STARTER)
                else:
                    post(f"queue/cancelItem?id={queued['queueId']}", user=STARTER)
        finally:
            git_fixture("update-ref", ref, original, updated)


def main():
    until(lambda: get_json("gretl/catalog"), "Jenkins did not start")
    successful_run()
    failed_run()
    cancel_run()


if __name__ == "__main__":
    main()
