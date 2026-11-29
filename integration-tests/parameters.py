#!/usr/bin/env python3
"""Installed-plugin tests for scalar values, files, and upload lifetime."""

import gzip
import json
from concurrent.futures import ThreadPoolExecutor
from urllib.parse import urlencode
from uuid import uuid4

from job_contract import expect_http, form
from smoke import command, get_json, post, request, until


def start(token, values=None):
    body = urlencode({"token": token, **(values or {})}).encode()
    return json.loads(post("gretl/start", body, user="demo-starter"))["data"]


def upload(token, name, content, mime="application/octet-stream", values=None):
    boundary = uuid4().hex
    start_boundary = ("--" + boundary + "\r\n").encode()
    payload = json.dumps({"values": values or {}, "originalNames": {"attachment": name}},
                         ensure_ascii=False).encode()
    body = (start_boundary + b'Content-Disposition: form-data; name="token"\r\n\r\n'
            + token.encode() + b"\r\n" + start_boundary
            + b'Content-Disposition: form-data; name="payload"\r\n\r\n'
            + payload + b"\r\n" + start_boundary
            + b'Content-Disposition: form-data; name="attachment"; filename="upload.bin"\r\n'
            + ("Content-Type: " + mime + "\r\n\r\n").encode()
            + content + ("\r\n--" + boundary + "--\r\n").encode())
    return json.loads(post("gretl/start", body, "multipart/form-data; boundary=" + boundary,
                           user="demo-starter"))["data"]


def result(job, queued):
    number = until(
        lambda: get_json(f"queue/item/{queued['queueId']}/api/json").get("executable", {}).get("number"),
        "Missing native run",
    )
    run = f"job/{queued['item']}/{number}"
    status = until(lambda: get_json(f"{run}/api/json").get("result"), "Run did not finish")
    assert status == "SUCCESS", request(f"{run}/consoleText").decode()
    data = request(f"{run}/artifact/{job}/build/result.txt.gz")
    return json.loads(gzip.decompress(data))


def spool():
    output = command("docker", "compose", "exec", "-T", "controller", "sh", "-c",
                     'dir="$JENKINS_HOME/gretl-uploads"; if test -d "$dir"; then ls -1 "$dir"; fi')
    return set(output.splitlines())


def main():
    until(lambda: get_json("gretl/catalog"), "Jenkins did not start")
    token = form("parameters")["token"]
    for values, field in [
        ({}, "title"),
        ({"title": "a\nb"}, "title"),
        ({"title": "x", "count": "1.5"}, "count"),
        ({"title": "x", "count": "13"}, "count"),
        ({"title": "x", "confirmed": "yes"}, "confirmed"),
        ({"title": "x", "category": "Unbekannt"}, "category"),
        ({"title": "x", "other": "1"}, "other"),
    ]:
        expect_http(400, "parameters." + field, lambda: start(token, values))

    values = {
        "title": "Zürich ($HOME) \"A=B\"; 'Test'",
        "notes": "Erste Zeile\n$(printf FALSCH) & $JENKINS_HOME\nDritte Zeile",
        "count": "-2",
        "confirmed": "true",
        "category": "Linie Ost",
    }
    with ThreadPoolExecutor(max_workers=2) as pool:
        first, replay = pool.map(lambda _: start(token, values), range(2))
    assert first == replay
    actual = result("parameters", first)
    assert actual == {**values, "count": -2, "confirmed": True}, actual
    assert start(token, values) == first
    assert result("parameters", start(form("parameters")["token"], {"title": "Standardwerte"})) == {
        "title": "Standardwerte", "notes": "Erste Zeile", "count": 3,
        "confirmed": False, "category": "Fläche West",
    }
    empty = start(form("parameters")["token"], {"title": "Leeres Feld", "notes": ""})
    assert result("parameters", empty)["notes"] == ""
    print("All scalar values, defaults, validation, metacharacters and duplicate-submit protection verified")

    original = spool()
    token = form("file_upload")["token"]
    expect_http(400, "parameters.attachment", lambda: start(token))
    expect_http(400, "parameters.attachment", lambda: upload(token, "../unsafe.txt", b"hello"))
    expect_http(400, "parameters.attachment", lambda: upload(token, r"folder\unsafe.txt", b"hello"))
    expect_http(400, "parameters.attachment", lambda: upload(token, "unsafe.zip", b"hello", "text/plain"))
    expect_http(400, "parameters.attachment", lambda: upload(token, "bad.txt", b"\x00\xff", "text/plain"))
    expect_http(400, "parameters.attachment", lambda: upload(token, "oversized.txt", b"x" * 4097))
    assert spool() == original
    name = 'BFS 2524 "Übung" %22 $(printf X).txt'
    value = "Erste Übung\nZweite Zeile\n"
    remarks = "Erste Zeile\nZweite Zeile"
    assert result("file_upload", upload(token, name, value.encode(), values={"remarks": remarks})) == {
        "name": name, "path": "build/in/attachment.txt", "content": value, "remarks": remarks,
    }
    until(lambda: spool() == original, "Upload remains after successful run")

    post("quietDown")
    try:
        queued = upload(form("file_upload")["token"], "Wartend.txt", b"pending")
        queue_id = queued["queueId"]
        until(lambda: len(spool() - original) == 1, "Queued upload did not persist")
        post(f"queue/cancelItem?id={queue_id}", user="demo-starter")
        until(lambda: spool() == original, "Upload remains after queue cancellation")
    finally:
        post("cancelQuietDown")
    print("File bytes, original name, safe path, file validation and both upload cleanup paths verified")


if __name__ == "__main__":
    main()
