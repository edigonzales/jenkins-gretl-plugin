#!/usr/bin/env python3
"""Revision binding, native history and catalog permissions on the installed plugin."""

import json
from urllib.parse import urlencode
from uuid import uuid4

from automation import admin_script, native_item
from job_contract import ROOT, expect_http, fixture_commit, form, git_fixture, submit, verify_artifact
from smoke import command, get_json, post, until

BRANCH = "feature/branch-only"
REF = "refs/heads/" + BRANCH


def catalog(branch, user="demo-starter"):
    return get_json("gretl/catalog?" + urlencode({"branch": branch}), user=user)["data"]


def discover_only_collision():
    job = "collision_" + uuid4().hex[:10]
    name = native_item(job, branch=BRANCH)
    admin_script(f"""
        import hudson.model.FreeStyleProject
        import hudson.model.Item
        import hudson.model.User
        import hudson.security.AuthorizationMatrixProperty
        import jenkins.model.Jenkins
        import org.jenkinsci.plugins.matrixauth.AuthorizationType
        import org.jenkinsci.plugins.matrixauth.PermissionEntry
        import org.jenkinsci.plugins.matrixauth.inheritance.NonInheritingStrategy

        def jenkins = Jenkins.get()
        def name = {json.dumps(name)}
        assert jenkins.getItem(name) == null
        def item = jenkins.createProject(FreeStyleProject, name)
        try {{
            def entry = new PermissionEntry(AuthorizationType.USER, 'demo-reader')
            item.addProperty(new AuthorizationMatrixProperty([(Item.DISCOVER): [entry] as Set],
                new NonInheritingStrategy()))
            def reader = User.getById('demo-reader', false).impersonate2()
            assert item.getACL().hasPermission2(reader, Item.DISCOVER)
            assert !item.getACL().hasPermission2(reader, Item.READ)
        }} catch (Throwable failure) {{
            item.delete()
            throw failure
        }}
    """)
    try:
        original, updated = fixture_commit(REF, [f"cp -R branch_only {job}"])
        try:
            reader_jobs = {entry["path"] for entry in catalog(BRANCH, user="demo-reader")["jobs"]}
            assert "branch_only" in reader_jobs and job not in reader_jobs, reader_jobs
            admin_jobs = {entry["path"]: entry for entry in catalog(BRANCH, user="demo-admin")["jobs"]}
            assert "bereits belegt" in admin_jobs[job]["error"], admin_jobs[job]
        finally:
            git_fixture("update-ref", REF, original, updated)
    finally:
        post(f"job/{name}/doDelete")
    print("A foreign native item with only Job/Discover is hidden without blocking the catalog")


def main():
    until(lambda: get_json("api/json"), "Jenkins did not start")
    assert not catalog("main", user="demo-limited")["jobs"]
    assert "branch_only" not in {entry["path"] for entry in catalog("main")["jobs"]}
    feature = {entry["path"]: entry for entry in catalog(BRANCH)["jobs"]}
    assert feature["branch_only"]["canBuild"]
    assert "profile" in feature["simple_gretl2"]["error"]
    expect_http(404, "nicht freigegeben", lambda: catalog("secret"))
    expect_http(400, "profile", lambda: form("simple_gretl2", branch=BRANCH))
    discover_only_collision()

    context = form("branch_only", branch=BRANCH)
    token = context["token"]
    expect_http(400, "ungültig", lambda: submit("z" + token))
    expect_http(400, "ungültig", lambda: submit(token, user="demo-admin"))
    expected = (ROOT / "demo/branch-only/branch_only/input.txt").read_bytes()
    previous_name = context["definition"]["name"]
    original, edited = fixture_commit(REF, [
        "printf 'Neuer Stand\n' > branch_only/input.txt",
        "sed -i 's/^name:.*/name: Neuer Jobname/' branch_only/job.yaml",
        "mkdir branch_only/child",
        "cp branch_only/build.gradle branch_only/job.yaml branch_only/child/",
    ])
    assert original == context["revision"]
    current = edited
    deleted = False
    try:
        edited_form = form("branch_only", branch=BRANCH)
        assert edited_form["revision"] == edited and edited_form["definition"]["name"] == "Neuer Jobname"
        assert "branch_only/child" in {entry["path"] for entry in catalog(BRANCH)["jobs"]}
        command("docker", "compose", "stop", "gretl3")
        try:
            until(lambda: get_json("computer/gretl3/api/json")["offline"], "Agent gretl3 remained online")
            queued = submit(token)
            assert queued["revision"] == original
            until(
                lambda: any("gretl3" in str(item.get("why")) for item in get_json("queue/api/json")["items"]),
                "The pinned job did not wait at its required label",
            )
            _, current = fixture_commit(REF, ["printf 'Stand nach dem Einreihen\n' > branch_only/input.txt"])
        finally:
            command("docker", "compose", "start", "gretl3")
        run = verify_artifact("branch_only", queued, expected)
        assert get_json(f"{run}/api/json")["displayName"].endswith(previous_name)
        next_form = form("branch_only", branch=BRANCH)
        assert next_form["revision"] == current
        next_run = submit(next_form["token"])
        assert next_run["item"] == queued["item"]
        verify_artifact("branch_only", next_run, b"Stand nach dem Einreihen\n")

        git_fixture("update-ref", "-d", REF, current)
        deleted = True
        expect_http(404, "nicht verfügbar", lambda: catalog(BRANCH))
        assert get_json(f"{run}/api/json")["result"] == "SUCCESS"
        print("Feature branch job discovered, form and queued revisions fixed, native history retained")
    finally:
        git_fixture("update-ref", REF, original, "0" * 40 if deleted else current)


if __name__ == "__main__":
    main()
