#!/usr/bin/env python3
"""Check resolved limits, mounts and native locks on the local Compose HPI."""

import gzip
import json
from contextlib import contextmanager
from urllib.parse import urlencode
from uuid import uuid4

from job_contract import fixture_commit, form, git_fixture, run_number
from parameters import start
from run_details import details, native_result
from smoke import command, get_json, post, request, until

COMPOSE = ("docker", "compose", "--profile", "replacement")
AGENTS = ("gretl3", "gretl3-alt")
STARTER = "demo-starter"
LOCK = "demo-shared-target"
EXTERNAL_LOCK = "demo-external-target"
MOUNT = "/gretl-volumes/shared"
READY = b"GRETL-Ressourcenlauf wartet auf Abbruch"


@contextmanager
def with_both_agents():
    started = not command(*COMPOSE, "ps", "-q", AGENTS[1])
    try:
        if started:
            command(*COMPOSE, "up", "-d", "--no-deps", "--no-build", AGENTS[1])
        for agent in AGENTS:
            until(lambda: not get_json(f"computer/{agent}/api/json?tree=offline")["offline"],
                  f"Agent {agent} did not connect")
        yield
    finally:
        if started:
            command(*COMPOSE, "stop", AGENTS[1])


@contextmanager
def temporary_job(branch, job, held_message, *, release_after_inspection=False):
    ref = "refs/heads/" + branch
    if release_after_inspection:
        settings = [
            rf"sed -i 's/^volumes: \[shared\]$/volumes: [shared-alternate, reference]/; /^  memoryMiB:/d' {job}/job.yaml",
            f"sed -i 's@/gretl-volumes/shared@/gretl-volumes/shared-alternate@' {job}/build.gradle",
        ]
        wait = [
            "            def permit = file('build/test-permit')",
            "            long deadline = System.nanoTime() + 120_000_000_000L",
            "            while (!permit.isFile() && System.nanoTime() < deadline) Thread.sleep(100L)",
            "            assert permit.isFile()",
        ]
    else:
        settings = [f"sed -i '/^execution:$/a\\  cpus: 2\\n  lockResource: {EXTERNAL_LOCK}' {job}/job.yaml"]
        wait = ["            Thread.sleep(180_000L)"]
    original, updated = fixture_commit(ref, [
        f"mkdir {job}",
        f"sed '/^schedule:/,$d' scheduled/job.yaml > {job}/job.yaml",
        f"cp scheduled/build.gradle {job}/build.gradle",
        *settings,
        f"cat >> {job}/build.gradle <<'GRETL_GRADLE'",
        "",
        "tasks.named('prepareOutput') {",
        "    doLast {",
        f"        if (project.property('automationMessage') == {json.dumps(held_message)}) {{",
        f"            println {json.dumps(READY.decode())}",
        *wait,
        "        }",
        "    }",
        "}",
        "GRETL_GRADLE",
    ])
    try:
        yield updated
    finally:
        git_fixture("update-ref", ref, original, updated)


@contextmanager
def native_run(branch, job, revision, message):
    context = form(job, branch=branch)
    assert context["revision"] == revision and context["definition"]["profile"] == "gretl3", context
    assert not context["definition"].get("schedule")
    queued = start(context["token"], {"message": message})
    queue_id = queued["queueId"]
    number = None
    try:
        number = run_number(queued)
        yield (queued, number, f"job/{queued['item']}/{number}")
    finally:
        if number is None:
            state = get_json(f"queue/item/{queue_id}/api/json")
            number = (state.get("executable") or {}).get("number")
        if number is None:
            post(f"queue/cancelItem?id={queue_id}", user=STARTER)
        else:
            path = f"job/{queued['item']}/{number}"
            if get_json(path + "/api/json")["building"]:
                post(path + "/stop", user=STARTER)
                until(lambda: native_result(path), f"{path} did not stop", timeout=35)


def original_container(job, volume):
    ids = command("docker", "ps", "--filter", "name=^/gretl-", "--filter", f"volume={volume}", "-q").splitlines()
    matches = [container for container in json.loads(command("docker", "inspect", *ids))
               if container["Config"]["WorkingDir"] == "/workspace/" + job] if ids else []
    assert len(matches) <= 1, matches
    return matches[0] if matches else None


def verify_native_lock(first, second, idle_agent):
    first_item, first_number, _ = first
    second_item, second_number, _ = second
    first_id = json.dumps(f"{first_item['item']}#{first_number}")
    second_id = json.dumps(f"{second_item['item']}#{second_number}")
    script = f"""
        import hudson.tasks.LogRotator
        import jenkins.model.Jenkins
        import org.jenkins.plugins.lockableresources.LockableResourcesManager
        import org.jenkinsci.plugins.workflow.job.properties.DisableConcurrentBuildsJobProperty

        def jenkins = Jenkins.get()
        def manager = LockableResourcesManager.get()
        if (!manager.currentQueuedContext.any {{ it.build?.externalizableId == {second_id} }}) {{
            println 'GRETL_RESOURCES_WAIT_PENDING'
            return
        }}
        def lock = manager.fromName({json.dumps(LOCK)})
        assert lock && !lock.ephemeral && lock.buildExternalizableId == {first_id}
        def externalLock = manager.fromName({json.dumps(EXTERNAL_LOCK)})
        assert externalLock && !externalLock.ephemeral && externalLock.buildExternalizableId == {first_id}
        def computer = jenkins.getComputer({json.dumps(idle_agent)})
        assert !computer.offline && computer.assignedLabels.any {{ it.name == 'demo-gretl3' }}
        assert computer.executors && computer.executors.every {{ it.idle }}

        [{json.dumps(first_item["item"])}, {json.dumps(second_item["item"])}].each {{ name ->
            def job = jenkins.getItemByFullName(name)
            assert job.buildDiscarder instanceof LogRotator
            assert job.buildDiscarder.numToKeep == 50
            def concurrency = job.getProperty(DisableConcurrentBuildsJobProperty)
            assert concurrency && !concurrency.abortPrevious
        }}
        println 'GRETL_RESOURCES_TEST_OK'
    """
    payload = urlencode({"script": script}).encode()

    def holds_and_waits():
        output = post("scriptText", payload).decode().splitlines()
        if "GRETL_RESOURCES_WAIT_PENDING" in output:
            return False
        assert "GRETL_RESOURCES_TEST_OK" in output, "\n".join(output)
        return True

    until(holds_and_waits, "The second branch did not wait for the native shared lock", timeout=40)


def exercise_resources():
    suffix = uuid4().hex[:10]
    job = "resource_fixture_" + suffix
    held_message, final_message = "Halt-" + suffix, "Ergebnis-" + suffix
    shared = json.loads(command(*COMPOSE, "config", "--format", "json"))["volumes"]["shared"]["name"]
    with with_both_agents(), temporary_job("main", job, held_message) as main_revision, \
            temporary_job("feature/branch-only", job, final_message, release_after_inspection=True) as feature_revision:
        workspace_volumes = {
            command(*COMPOSE, "exec", "-T", agent, "printenv", "GRETL_WORKSPACE_VOLUME"): agent
            for agent in AGENTS
        }
        with native_run("main", job, main_revision, held_message) as first:
            first_item, first_number, first_path = first
            until(lambda: READY in request(first_path + "/consoleText"),
                  "The installed GRETL task did not reach its hold marker")
            container = until(lambda: original_container(job, shared), "The active GRETL container was not found")
            assert container["Config"]["Image"] == details(first_item, first_number)["image"]
            assert container["HostConfig"]["NanoCpus"] == 2_000_000_000
            assert container["HostConfig"]["Memory"] == 768 * 1024 * 1024
            assert not any(value.startswith(("ORG_GRADLE_PROJECT_dbUriProcessing=", "ORG_GRADLE_PROJECT_dbPwdProcessing="))
                           for value in container["Config"]["Env"])
            mounts = {mount["Destination"]: mount for mount in container["Mounts"]}
            assert mounts[MOUNT]["Type"] == "volume" and mounts[MOUNT]["Name"] == shared and mounts[MOUNT]["RW"]
            active_agent = workspace_volumes[mounts["/workspace"]["Name"]]
            idle_agent, = set(AGENTS) - {active_agent}
            agent = (*COMPOSE, "exec", "-T", active_agent)
            workspace = f"/work/workspace/{first_item['item']}/{job}"
            command(*agent, "test", "-d", workspace)
            source = command(*agent, "cat", "/demo-shared/input.txt")
            assert command(*agent, "cat", "/demo-shared/last.txt") == f"{source}\n{held_message}"

            with native_run("feature/branch-only", job, feature_revision, final_message) as second:
                second_item, second_number, second_path = second
                assert second_item["item"] != first_item["item"]

                verify_native_lock(first, second, idle_agent)
                assert not details(second_item, second_number)["stages"]
                assert original_container(job, shared)["Id"] == container["Id"]

                post(first_path + "/stop", user=STARTER)
                result = until(lambda: native_result(first_path), "The held run did not stop")
                assert result == "ABORTED", request(first_path + "/consoleText").decode()
                assert not details(first_item, first_number)["artifacts"]
                until(lambda: not command("docker", "ps", "-aq", "--filter", "id=" + container["Id"]),
                      "The stopped GRETL container remained", timeout=30)
                command(*agent, "test", "!", "-e", workspace)

                until(lambda: READY in request(second_path + "/consoleText"),
                      "The second alias did not reach the container inspection marker")
                second_container = until(lambda: original_container(job, shared), "The second container was not found")
                assert second_container["Id"] != container["Id"]
                assert second_container["HostConfig"]["NanoCpus"] == 1_000_000_000
                assert second_container["HostConfig"]["Memory"] == 896 * 1024 * 1024
                second_mounts = {mount["Destination"]: mount for mount in second_container["Mounts"]}
                assert second_mounts["/gretl-volumes/shared-alternate"]["Name"] == shared
                assert second_mounts["/gretl-volumes/shared-alternate"]["RW"]
                assert second_mounts["/gretl-volumes/reference"]["Name"] == shared
                assert not second_mounts["/gretl-volumes/reference"]["RW"]
                command("docker", "exec", second_container["Id"], "touch", "build/test-permit")

                result = until(lambda: native_result(second_path), "The second branch did not finish after lock release")
                assert result == "SUCCESS", request(second_path + "/consoleText").decode()
                run = details(second_item, second_number)
                assert run["branch"] == "feature/branch-only" and run["revision"] == feature_revision
                artifact, = run["artifacts"]
                assert artifact["url"].endswith(f"/{job}/build/result.txt.gz")
                assert gzip.decompress(request(artifact["url"])) == f"message={final_message}\n".encode()
                assert command(*agent, "cat", "/demo-shared/last.txt") == f"{source}\n{final_message}"
    print("Default, profile and job limits, volume modes, cross-alias lock and additional lock verified with actual containers")


if __name__ == "__main__":
    until(lambda: get_json("gretl/catalog"), "Jenkins did not start")
    exercise_resources()
