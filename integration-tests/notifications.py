#!/usr/bin/env python3
"""Verify that the installed Jenkins Mail step delivers to the isolated demo mailbox."""

import json
import os
import urllib.request
from urllib.parse import quote
from uuid import uuid4

from automation import changes_on
from job_contract import admin_script, expect_http, form, native_path, run_number, start
from run_details import details, native_result
from smoke import command, get_json, post, request, until


AGI = "gretl-betrieb@example.invalid"
ALW = "alw-gretl@example.invalid"
LEGACY = "demo@example.invalid"
CHANGED = "replacement@example.invalid"


def mailbox(path):
    port = int(os.environ.get("GRETL_DEMO_MAIL_PORT", "18025"))
    with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/v1/{path}", timeout=10) as response:
        return json.load(response)


def delivered(run_path, outcome):
    messages = []
    for summary in mailbox("messages?limit=100")["messages"]:
        if summary["Subject"] != f"GRETL · {outcome}":
            continue
        message = mailbox("message/" + quote(summary["ID"], safe=""))
        if "/" + run_path + "/" in message.get("Text", ""):
            messages.append(message)
    return messages


def expect_mail(run_path, outcome, recipients):
    messages = until(lambda: delivered(run_path, outcome), f"Jenkins did not deliver {outcome} mail")
    assert len(messages) == 1, messages
    message = messages[0]
    assert sorted(entry["Address"] for entry in message["To"]) == sorted(recipients), message["To"]
    assert "Branch: main" in message["Text"] and f"Ergebnis: {outcome}" in message["Text"]
    return message


def set_alw_address(address):
    admin_script(f"""
        import ch.so.agi.jenkins.gretl.GretlConfiguration
        def config = GretlConfiguration.get()
        config.setNotifications(config.notifications.collect {{ previous ->
            if (previous.alias != 'alw-fachkontakt') return previous
            def entry = new GretlConfiguration.Notification(previous.alias, {json.dumps(address)}, previous.branches)
            entry.setIncludeTimeouts(previous.isIncludeTimeouts())
            entry
        }})
    """)


def failure_mail():
    expect_http(400, "failureNotifications", lambda: form("failure", branch="feature/branch-only"))
    with changes_on("main", ["sed -i 's/alw-fachkontakt/unknown-contact/' failure/job.yaml"]):
        expect_http(400, "unknown-contact", lambda: form("failure"))
    job = "mail_failure_" + uuid4().hex[:8]
    with changes_on("main", [
        f"cp -R failure {job}",
        rf"sed -i '/^execution:$/a\  notification: alw-fachkontakt' {job}/job.yaml",
    ]):
        command("docker", "compose", "stop", "gretl3")
        try:
            until(lambda: get_json("computer/gretl3/api/json")["offline"], "The GRETL agent did not stop")
            assert get_json("computer/gretl3-alt/api/json")["offline"]
            queued = start(job)
            set_alw_address(CHANGED)
            command("docker", "compose", "start", "gretl3")
            run_path = native_path(queued)
            assert until(lambda: native_result(run_path), "GRETL did not finish") == "FAILURE"
            expect_mail(run_path, "FAILURE", [AGI, ALW])
        finally:
            set_alw_address(ALW)
            command("docker", "compose", "start", "gretl3")
    print("GRETL failure notified both addresses from queue time once. Unknown and branch-restricted aliases were rejected.")


def timeout_mail():
    job = "mail_timeout_" + uuid4().hex[:8]
    with changes_on("main", [
        f"cp -R review {job}",
        f"sed -i 's/timeoutSeconds: 480/timeoutSeconds: 25/' {job}/job.yaml",
        f"printf '\\nexecution: {{failureNotifications: [alw-fachkontakt]}}\\n' >> {job}/job.yaml",
    ]):
        queued = start(job)
        number = run_number(queued)
        run_path = f"job/{queued['item']}/{number}"
        approval = until(lambda: details(queued, number).get("approval"), "The review did not begin")
        post(approval["abortUrl"], user="demo-review")
        assert until(lambda: native_result(run_path), "The abort did not finish") == "ABORTED"
        assert not delivered(run_path, "ABORTED")

        queued = start(job)
        run_path = native_path(queued)
        assert until(lambda: native_result(run_path), "The review did not time out") == "ABORTED"
        expect_mail(run_path, "ABORTED", [ALW])
        assert b"Freigabefrist abgelaufen" in request(run_path + "/consoleText")
    print("A manual abort sent no failure mail. Review expiry notified only the opted-in contact.")

    with changes_on("main", [
        f"cp -R simple_gretl3 {job}",
        f"sed -i 's/timeoutMinutes: 15/timeoutMinutes: 1/; s/task: pack/task: waitForCancellation/' {job}/job.yaml",
        f"printf '\\nexecution: {{failureNotifications: [alw-fachkontakt]}}\\n' >> {job}/job.yaml",
    ]):
        queued = start(job)
        run_path = native_path(queued)
        assert until(lambda: native_result(run_path), "The GRETL run did not time out") == "ABORTED"
        expect_mail(run_path, "ABORTED", [ALW])
    print("The overall run deadline notified only the opted-in contact.")


def main():
    queued = start("scheduled")
    number = run_number(queued)
    run_path = f"job/{queued['item']}/{number}"
    assert until(lambda: native_result(run_path), "The notification demo did not finish") == "SUCCESS"
    message = expect_mail(run_path, "SUCCESS", [LEGACY])
    assert "Zeitgesteuerte Verarbeitung" in message["Text"]
    print(f"Native Jenkins SMTP delivered the result and run URL for {run_path}")

    command("docker", "compose", "stop", "mailpit")
    try:
        queued = start("scheduled")
        run_path = native_path(queued)
        result = until(lambda: native_result(run_path), "The run did not finish with SMTP unavailable")
        log = request(run_path + "/consoleText").decode()
        assert result == "SUCCESS" and "Die GRETL-E-Mail konnte nicht gesendet werden." in log, log
        print("Unavailable SMTP was recorded and the GRETL result stayed successful")
    finally:
        command("docker", "compose", "start", "mailpit")

    failure_mail()
    timeout_mail()


if __name__ == "__main__":
    main()
