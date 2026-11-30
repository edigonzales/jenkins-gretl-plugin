#!/usr/bin/env python3
"""Revision binding, native history and catalog permissions on the installed plugin."""

import json
from urllib.parse import urlencode
from uuid import uuid4

from automation import native_item
from job_contract import (ROOT, admin_script, expect_http, fixture_branch, fixture_commit, form, git_fixture,
                          run_number, submit, verify_artifact)
from run_details import details
from smoke import command, get_json, post, until

BRANCH = "feature/branch-only"
REF = "refs/heads/" + BRANCH


def catalog(branch=None, user="demo-starter"):
    query = "?" + urlencode({"branch": branch}) if branch is not None else ""
    return get_json("gretl/catalog" + query, user=user)["data"]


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


def explicit_branch_policy():
    with fixture_branch("temporary/explicit-" + uuid4().hex[:8], REF) as ref:
        branch = ref.removeprefix("refs/heads/")
        assert branch in catalog()["branches"]
        token = form("branch_only", branch=branch)["token"]
        admin_script(f"ch.so.agi.jenkins.gretl.GretlConfiguration.get().setBranches(['main', '{BRANCH}'])")
        try:
            assert catalog()["branches"] == ["main", BRANCH]
            assert form("branch_only", branch=BRANCH)["branch"] == BRANCH
            expect_http(404, "nicht freigegeben", lambda: catalog(branch))
            expect_http(404, "nicht freigegeben", lambda: form("branch_only", branch=branch))
            expect_http(404, "nicht freigegeben", lambda: submit(token))
        finally:
            admin_script("ch.so.agi.jenkins.gretl.GretlConfiguration.get().setBranches(['*'])")
    print("Explicit source branch lists still limit both the catalog and direct forms")


def default_without_main(branch):
    main_ref = "refs/heads/main"
    revision = git_fixture("rev-parse", main_ref)
    git_fixture("update-ref", "-d", main_ref, revision)
    try:
        result = catalog()
        assert result["branch"] == branch and result["branches"][0] == branch
        default_form = get_json("gretl/form?job=branch_only", user="demo-starter")["data"]
        assert default_form["branch"] == branch and default_form["revision"] == result["revision"]
    finally:
        git_fixture("update-ref", main_ref, revision, "0" * 40)


def await_active_status(queued, number, expected):
    def match():
        run = details(queued, number)
        return run if run["status"] == expected else None

    return until(match, f"Run {number} did not reach {expected}")


def dynamic_branch_runs(branch, ref, job):
    git_fixture("tag", "dynamic-tag-" + job, ref)
    try:
        default = catalog()
        assert default["branch"] == "main" and branch in default["branches"]
        assert "dynamic-tag-" + job not in default["branches"]
        assert job not in {entry["path"] for entry in default["jobs"]}
    finally:
        git_fixture("tag", "-d", "dynamic-tag-" + job)
    feature = {entry["path"]: entry for entry in catalog(branch)["jobs"]}
    assert feature[job]["canBuild"]
    assert "profile" in feature["simple_gretl2"]["error"]
    expect_http(400, "profile", lambda: form("simple_gretl2", branch=branch))
    expect_http(403, "Build", lambda: form(job, branch=branch, user="demo-reader"))

    context = form(job, branch=branch)
    token = context["token"]
    expect_http(400, "ungültig", lambda: submit("z" + token))
    expect_http(400, "ungültig", lambda: submit(token, user="demo-admin"))
    expected = (ROOT / "demo/branch-only/branch_only/input.txt").read_bytes()
    previous_name = context["definition"]["name"]
    original, edited = fixture_commit(ref, [
        f"printf 'Neuer Stand\n' > {job}/input.txt",
        f"sed -i 's/^name:.*/name: Neuer Jobname/' {job}/job.yaml",
        f"mkdir {job}/child",
        f"cp {job}/build.gradle {job}/job.yaml {job}/child/",
    ])
    assert original == context["revision"]

    edited_form = form(job, branch=branch)
    assert edited_form["revision"] == edited and edited_form["definition"]["name"] == "Neuer Jobname"
    assert f"{job}/child" in {entry["path"] for entry in catalog(branch)["jobs"]}
    command("docker", "compose", "stop", "gretl3")
    try:
        until(lambda: get_json("computer/gretl3/api/json")["offline"], "Agent gretl3 remained online")
        queued = submit(token)
        assert queued["revision"] == original
        until(
            lambda: any("gretl3" in str(item.get("why")) for item in get_json("queue/api/json")["items"]),
            "The pinned job did not wait at its required label",
        )
        _, current = fixture_commit(ref, [f"printf 'Stand nach dem Einreihen\n' > {job}/input.txt"])
    finally:
        command("docker", "compose", "start", "gretl3")
    run = verify_artifact(job, queued, expected)
    assert get_json(f"{run}/api/json")["displayName"].endswith(previous_name)
    next_form = form(job, branch=branch)
    assert next_form["revision"] == current
    next_run = submit(next_form["token"])
    assert next_run["item"] == queued["item"]
    verify_artifact(job, next_run, b"Stand nach dem Einreihen\n")

    waiting = submit(form("review", branch=branch)["token"])
    number = run_number(waiting)
    review_run = f"job/{waiting['item']}/{number}"
    try:
        approval = await_active_status(waiting, number, "REVIEW")["approval"]
        command("docker", "compose", "stop", "gretl3")
        queued_run = None
        try:
            until(lambda: get_json("computer/gretl3/api/json")["offline"], "Agent gretl3 remained online")
            pending = submit(form(job, branch=branch)["token"])
            pending_number = run_number(pending)
            queued_run = f"job/{pending['item']}/{pending_number}"
            await_active_status(pending, pending_number, "QUEUED")
            git_fixture("update-ref", "-d", ref, current)
            assert branch not in catalog()["branches"]
            expect_http(404, "nicht verfügbar", lambda: catalog(branch))
            expect_http(404, "nicht verfügbar", lambda: submit(next_form["token"]))
            assert get_json(f"{run}/api/json")["result"] == "SUCCESS"
            assert details(pending, pending_number)["status"] == "QUEUED"
            still_waiting = details(waiting, number)
            assert still_waiting["status"] == "REVIEW" and still_waiting["approval"]["id"] == approval["id"]
        finally:
            try:
                if queued_run is not None and get_json(f"{queued_run}/api/json")["building"]:
                    post(f"{queued_run}/stop")
                    until(lambda: get_json(f"{queued_run}/api/json")["result"], "The test queue did not stop")
            finally:
                command("docker", "compose", "start", "gretl3")
    finally:
        if get_json(f"{review_run}/api/json")["building"]:
            post(f"{review_run}/stop")
            until(lambda: get_json(f"{review_run}/api/json")["result"], "The test review did not stop")
    print("New branch, exact form and queue revisions, retained queue, review and history after branch deletion verified")


def main():
    until(lambda: get_json("api/json"), "Jenkins did not start")
    assert not catalog("main", user="demo-limited")["jobs"]
    assert "branch_only" not in {entry["path"] for entry in catalog("main")["jobs"]}
    expect_http(404, "nicht freigegeben", lambda: catalog("secret"))
    discover_only_collision()

    suffix = uuid4().hex[:8]
    branch = "adhoc/$BUILD_NUMBER-" + suffix
    assert branch not in catalog()["branches"]
    with fixture_branch(branch, REF) as ref:
        job = "dynamic_" + suffix
        fixture_commit(ref, [f"cp -R branch_only {job}"])
        default_without_main(branch)
        dynamic_branch_runs(branch, ref, job)
    explicit_branch_policy()


if __name__ == "__main__":
    main()
