#!/usr/bin/env python3
"""Verify that the installed Jenkins Mail step delivers to the isolated demo mailbox."""

import json
import os
import urllib.request
from urllib.parse import quote

from job_contract import start
from run_details import native_result, run_number
from smoke import command, request, until


def mailbox(path):
    port = int(os.environ.get("GRETL_DEMO_MAIL_PORT", "18025"))
    with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/v1/{path}", timeout=10) as response:
        return json.load(response)


def delivered(run_path):
    for summary in mailbox("messages?limit=100")["messages"]:
        if summary["Subject"] != "GRETL · SUCCESS":
            continue
        message = mailbox("message/" + quote(summary["ID"], safe=""))
        if "/" + run_path + "/" in message.get("Text", ""):
            return message
    return None


def main():
    queued = start("scheduled")
    number = run_number(queued)
    run_path = f"job/{queued['item']}/{number}"
    assert until(lambda: native_result(run_path), "The notification demo did not finish") == "SUCCESS"
    message = until(lambda: delivered(run_path), "Jenkins did not deliver the GRETL notification")
    assert any(recipient["Address"] == "demo@example.invalid" for recipient in message["To"]), message["To"]
    assert "Zeitgesteuerte Verarbeitung" in message["Text"]
    print(f"Native Jenkins SMTP delivered the result and run URL for {run_path}")

    command("docker", "compose", "stop", "mailpit")
    try:
        queued = start("scheduled")
        number = run_number(queued)
        run_path = f"job/{queued['item']}/{number}"
        result = until(lambda: native_result(run_path), "The run did not finish with SMTP unavailable")
        log = request(run_path + "/consoleText").decode()
        assert result == "SUCCESS" and "Die GRETL-E-Mail konnte nicht gesendet werden." in log, log
        print("Unavailable SMTP was recorded and the GRETL result stayed successful")
    finally:
        command("docker", "compose", "start", "mailpit")


if __name__ == "__main__":
    main()
