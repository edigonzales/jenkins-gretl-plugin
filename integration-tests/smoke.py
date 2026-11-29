#!/usr/bin/env python3
"""P1 smoke test against the HPI installed by the local Docker Compose build."""

import base64
import gzip
import http.cookiejar
import io
import json
import os
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid
from urllib.parse import urlsplit
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

BASE = os.environ.get("GRETL_TEST_URL", "http://localhost:18080/jenkins").rstrip("/")
LAUNCH = "ch/so/agi/jenkins/gretl/run-gretl.sh"
USER = "demo-admin"
HTTP = {}


def request(path, data=None, headers=None, user=USER):
    target = urlsplit(BASE)
    if target.scheme != "http" or target.hostname not in ("localhost", "127.0.0.1", "::1"):
        raise ValueError("The demo smoke test accepts only a local Jenkins URL")
    authorization = base64.b64encode(f"{user}:{user}".encode()).decode()
    request = urllib.request.Request(BASE + "/" + path.lstrip("/"), data, {
        "Authorization": "Basic " + authorization,
        **(headers or {}),
    })
    if user not in HTTP:
        HTTP[user] = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    opener = HTTP[user]
    with opener.open(request, timeout=10) as response:
        return response.read()


def get_json(path, user=USER):
    return json.loads(request(path, user=user))


def until(predicate, description, timeout=120):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            result = predicate()
            if result:
                return result
        except urllib.error.HTTPError as error:
            if error.code not in (404, 503):
                raise
        except (urllib.error.URLError, ConnectionError, TimeoutError):
            pass
        time.sleep(1)
    raise AssertionError(description)


def post(path, data=b"", content_type="application/x-www-form-urlencoded", user=USER):
    crumb = get_json("crumbIssuer/api/json", user=user)
    return request(path, data, {
        crumb["crumbRequestField"]: crumb["crumb"],
        "Content-Type": content_type,
    }, user=user)


def create_job(name, version, task, payload, launcher):
    script = launcher.replace(
        "#!/bin/sh\n", f"#!/bin/sh\nset -- {task}\n", 1
    )
    encoded_script = json.dumps(script).replace("$", r"\$")
    job = f"simple_gretl{version}"
    checkout = f"""
    deleteDir()
    git branch: 'main', url: 'git://git-fixture/gretljobs.git', changelog: false, poll: false
    sh 'test -r {job}/input.txt && mkdir -p {job}/build/in'
    writeFile file: '{job}/build/in/demo.txt', text: {json.dumps(payload, ensure_ascii=False)}, encoding: 'UTF-8'
    withEnv(['GRETL_CONTAINER={name}', 'GRETL_JOB_PATH={job}']) {{
        sh script: {encoded_script}
    }}
"""
    if task != "waitForCancellation":
        checkout += f"""
    sh 'test -w {job}/build/result.txt.gz && stat -c %u {job}/build/result.txt.gz | grep -qx 1001'
    archiveArtifacts artifacts: '{job}/build/result.txt.gz', fingerprint: false
"""
    project = ET.Element("flow-definition")
    definition = ET.SubElement(project, "definition", {"class": "org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition"})
    ET.SubElement(definition, "script").text = f"node('demo-gretl{version}') {{{checkout}}}"
    ET.SubElement(definition, "sandbox").text = "true"
    post(f"createItem?name={name}", ET.tostring(project), "application/xml")
    post(f"job/{name}/build")


def run_result(name):
    run = get_json(f"job/{name}/lastBuild/api/json")
    return run if not run["building"] else None


def command(*args):
    return subprocess.check_output(args, text=True).strip()


def installed_launcher():
    with tempfile.TemporaryDirectory() as directory:
        hpi = Path(directory) / "installed.hpi"
        command("docker", "compose", "cp", "controller:/var/jenkins_home/plugins/jenkins-gretl.jpi", str(hpi))
        with zipfile.ZipFile(hpi) as archive:
            assert not any(name.startswith("WEB-INF/lib/postgresql-") for name in archive.namelist())
            plugin = archive.read("WEB-INF/lib/jenkins-gretl.jar")
        with zipfile.ZipFile(io.BytesIO(plugin)) as jar:
            return jar.read(LAUNCH).decode()


def main():
    until(lambda: get_json("api/json"), "Jenkins did not start", timeout=180)
    assert get_json("api/json")["numExecutors"] == 0, "Controller has build executors"
    assert any(
        plugin["shortName"] == "jenkins-gretl" and plugin["active"]
        for plugin in get_json("pluginManager/api/json?depth=1")["plugins"]
    ), "HPI is not active"
    command("docker", "compose", "exec", "-T", "controller", "cmp",
            "/usr/share/jenkins/ref/plugins/jenkins-gretl.jpi.override",
            "/var/jenkins_home/plugins/jenkins-gretl.jpi")
    command("docker", "compose", "exec", "-T", "controller", "test", "!", "-e", "/var/run/docker.sock")
    assert "postgis" not in command("docker", "compose", "config", "--services").splitlines()
    for version in (2, 3):
        until(lambda: not get_json(f"computer/gretl{version}/api/json")["offline"],
              f"Agent gretl{version} did not connect")

    launcher = installed_launcher()
    stamp = uuid.uuid4().hex[:12]
    payload = "Übergabe von Agent an GRETL\nzweite Zeile\n"
    for version in (2, 3):
        name = f"p1-gretl{version}-{stamp}"
        create_job(name, version, "pack", payload, launcher)
        run = until(lambda: run_result(name), f"GRETL {version} did not finish")
        console_url = f"job/{name}/lastBuild/consoleText"
        assert run["result"] == "SUCCESS", request(console_url).decode()
        expected = gzip.decompress(request(f"job/{name}/lastBuild/artifact/simple_gretl{version}/build/result.txt.gz"))
        assert expected == payload.encode(), expected
        try:
            request(console_url, user="nobody")
        except urllib.error.HTTPError as error:
            assert error.code in (401, 403), error.code
        else:
            raise AssertionError("Unauthorized console access")
        post(f"job/{name}/doDelete")
        print(f"GRETL {version}: native agent, installed HPI, upload handover, UID and Gzip artifact verified")

    name = f"p1-cancel-{stamp}"
    create_job(name, 3, "waitForCancellation", payload, launcher)
    until(lambda: b"GRETL-Abbruchtest gestartet" in request(f"job/{name}/lastBuild/consoleText"),
          "GRETL did not reach cancellation marker")
    assert command("docker", "inspect", "-f", "{{.State.Running}}", name) == "true"
    post(f"job/{name}/lastBuild/stop")
    run = until(lambda: run_result(name), "Cancelled run did not finish")
    assert run["result"] == "ABORTED", request(f"job/{name}/lastBuild/consoleText").decode()
    until(lambda: not command("docker", "ps", "-a", "--filter", f"name=^/{name}$", "--format", "{{.ID}}"),
          "Cancelled GRETL container was not removed", timeout=30)
    post(f"job/{name}/doDelete")
    print("Native Jenkins cancellation terminated and removed the GRETL container")


if __name__ == "__main__":
    main()
