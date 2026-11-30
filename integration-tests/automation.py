#!/usr/bin/env python3
"""P8 checks of native follow-up runs and timer decisions on the installed HPI."""

import base64
import gzip
import json
from contextlib import contextmanager
from urllib.error import HTTPError
from urllib.parse import urlencode
from uuid import UUID, uuid4

from job_contract import (admin_script, expect_http, fixture_branch, fixture_commit, form, git_fixture,
                          processing_resources, run_number, signed_form_payload, start, submit)
from parameters import start as start_with_parameters
from run_details import details, native_result, reject_native_read
from smoke import command, get_json, post, request, until

MAIN = "main"
FEATURE = "feature/branch-only"
SOURCE = "git://git-fixture/gretljobs.git"
COMPOSE = ("docker", "compose")
AUTOMATION = "demo-automation"
ALW = "demo-alw"
AGI = "demo-agi"
REVIEWER = "demo-review"
DOWNSTREAM = "downstream"
MESSAGE = "Weitergabe aus Zürich (P8)"


@contextmanager
def changes_on(branch, commands):
    ref = "refs/heads/" + branch
    initial, updated = fixture_commit(ref, commands)
    try:
        yield updated
    finally:
        git_fixture("update-ref", ref, initial, updated)


def native_item(job, branch=MAIN):
    identity = "\0".join((SOURCE, branch, job)).encode()
    return "gretl-" + base64.b32encode(identity).decode().lower().rstrip("=")


def runs_for(item):
    try:
        return get_json(f"job/{item}/api/json?tree=builds[number,queueId,result,building]")["builds"]
    except HTTPError as error:
        if error.code == 404:
            return []
        raise


def queue_for(item):
    pending = get_json("queue/api/json?tree=items[id,task[name]]")["items"]
    return {entry["id"] for entry in pending if entry.get("task", {}).get("name") == item
            and entry["task"].get("_class") == "org.jenkinsci.plugins.workflow.job.WorkflowJob"}


def launches(item):
    return {build["queueId"] for build in runs_for(item)} | queue_for(item)


def status(queued, number, expected):
    path = f"job/{queued['item']}/{number}"
    actual = until(lambda: native_result(path), f"{path} did not finish")
    assert actual == expected, request(path + "/consoleText").decode()
    return details(queued, number)


def linked_followup(queued, number, job, state, *, started=False, user="demo-reader"):
    def find():
        return next((entry for entry in details(queued, number, user=user)["followups"]
                     if entry["job"] == job and entry["state"] == state and (not started or entry.get("number"))),
                    None)

    return until(find, f"{job}: follow-up never reached {state} for run {number}", timeout=40)


def replay(queued, number):
    admin_script(f"""
        import jenkins.model.Jenkins
        import ch.so.agi.jenkins.gretl.GretlAutomation
        def run = Jenkins.get().getItemByFullName({json.dumps(queued["item"])}).getBuildByNumber({int(number)})
        assert run != null
        GretlAutomation.dispatch(run)
    """)


def persist_pending(queued, number, followup):
    # Model the window between Jenkins accepting the child and the predecessor saving the queue ID.
    admin_script(f"""
        import jenkins.model.Jenkins
        import ch.so.agi.jenkins.gretl.GretlAutomation
        def run = Jenkins.get().getItemByFullName({json.dumps(queued["item"])}).getBuildByNumber({int(number)})
        synchronized (run) {{
            def ledger = run.getAction(GretlAutomation.Followups.class)
            def entriesField = GretlAutomation.Followups.class.getDeclaredField('entries')
            entriesField.setAccessible(true)
            def entries = new LinkedHashMap(entriesField.get(ledger))
            def target = {json.dumps(followup["job"])}
            def accepted = entries.get(target)
            assert accepted != null
            def read = {{ name ->
                def field = accepted.getClass().getDeclaredField(name)
                field.setAccessible(true)
                field.get(accepted)
            }}
            assert read('state') == 'QUEUED'
            assert read('item') == {json.dumps(followup["item"])}
            assert read('queueId') == {int(followup["queueId"])}L
            def constructor = accepted.getClass().getDeclaredConstructor(
                String.class, String.class, String.class, String.class, Long.TYPE)
            constructor.setAccessible(true)
            entries.put(target, constructor.newInstance('PENDING', 'Der Folgestart wird eingereiht.',
                read('item'), read('startId'), -1L))
            entriesField.set(ledger, entries)
            run.save()
        }}
    """)


def causes(build):
    data = get_json(build["url"] + "api/json?tree=actions[causes[*]]")
    return [cause for action in data["actions"] for cause in action.get("causes", [])]


def assert_only_child(item, number, earlier_builds, earlier_queue):
    current = {build["number"] for build in runs_for(item)}
    assert current - earlier_builds == {number}, (item, current, earlier_builds)
    new_queue_items = queue_for(item) - earlier_queue
    assert not new_queue_items, (item, new_queue_items)


def followup_identity(followup):
    return tuple(followup[field] for field in ("item", "number", "url", "queueId"))


def dynamic_branch_followup():
    branch = "adhoc/followup-" + uuid4().hex[:8]
    with fixture_branch(branch), changes_on(branch, [
        "sed -i 's/^profile: gretl2$/profile: gretl3/' downstream/job.yaml",
    ]) as revision:
        context = form("upstream", branch=branch)
        queued = start_with_parameters(context["token"], {"sourceValue": MESSAGE})
        number = run_number(queued)
        upstream = status(queued, number, "SUCCESS")
        child = linked_followup(queued, number, DOWNSTREAM, "QUEUED", started=True)
        downstream = status(child, child["number"], "SUCCESS")
        assert upstream["branch"] == downstream["branch"] == branch
        assert upstream["revision"] == downstream["revision"] == revision
        output = request(downstream["url"] + f"artifact/{DOWNSTREAM}/build/result.txt.gz")
        assert MESSAGE.encode() in gzip.decompress(output)
    print("An eligible follow-up keeps the source revision on a newly discovered Git branch")


def followup_resource_policy():
    suffix = uuid4().hex[:8]
    branch = "adhoc/followup-resource-" + suffix
    upstream, target = "resource_origin_" + suffix, "resource_target_" + suffix
    with fixture_branch(branch), changes_on(branch, [
        *copy_job("simple_gretl3", upstream, followup_definition(target, {})),
        f"cp -R database_processing {target}",
    ]):
        # The branch and exact same execution profile are available to both definitions.
        assert form(upstream, branch=branch)["definition"]["profile"] == "gretl3"
        expect_http(400, "processingDatabase", lambda: form(target, branch=branch))
        queued = start(upstream, branch=branch)
        number = run_number(queued)
        status(queued, number, "SUCCESS")
        rejection = linked_followup(queued, number, target, "REJECTED", user="demo-admin")
        assert "processingDatabase" in rejection["message"], rejection
        assert not launches(native_item(target, branch=branch))
    print("A follow-up cannot inherit permission for a Processing DB restricted on its branch")


def successful_followup():
    context = form("upstream")
    initial_target = form(DOWNSTREAM)
    assert initial_target["revision"] == context["revision"]
    target_item = native_item(DOWNSTREAM)
    earlier_builds = {build["number"] for build in runs_for(target_item)}
    earlier_queue = queue_for(target_item)
    with changes_on(MAIN, [
        "sed -i 's/^name:.*/name: Ziel am neueren Stand/' downstream/job.yaml",
        """printf "\\nthrow new GradleException('Falscher Checkout für Folgestart')\\n" >> downstream/build.gradle""",
    ]) as newer:
        new_target = form(DOWNSTREAM)
        assert new_target["revision"] == newer
        assert new_target["definition"]["name"] == "Ziel am neueren Stand"
        command(*COMPOSE, "stop", "gretl2")
        try:
            until(lambda: get_json("computer/gretl2/api/json")["offline"], "GRETL 2 is still online")
            queued = start_with_parameters(context["token"], {"sourceValue": MESSAGE})
            number = run_number(queued)
            upstream = status(queued, number, "SUCCESS")
            assert queued["revision"] == upstream["revision"] == context["revision"]
            followup = linked_followup(queued, number, DOWNSTREAM, "QUEUED", started=True)
            assert followup["item"] == target_item, followup
            child_number = followup["number"]
            until(lambda: details(followup, child_number)["status"] == "QUEUED",
                  "Child run did not wait for GRETL 2")
            assert get_json(followup["url"] + "api/json?tree=queueId")["queueId"] == followup["queueId"]
            assert_only_child(target_item, child_number, earlier_builds, earlier_queue)

            persist_pending(queued, number, followup)
            pending = linked_followup(queued, number, DOWNSTREAM, "PENDING")
            assert "queueId" not in pending and "url" not in pending
            assert_only_child(target_item, child_number, earlier_builds, earlier_queue)

            controller = command(*COMPOSE, "ps", "-q", "controller")
            started = command("docker", "inspect", "--format", "{{.State.StartedAt}}", controller)
            command(*COMPOSE, "restart", "controller")
            until(lambda: get_json("api/json"), "Controller did not respond after restart", timeout=150)
            assert command(*COMPOSE, "ps", "-q", "controller") == controller
            assert command("docker", "inspect", "--format", "{{.State.StartedAt}}", controller) != started
            restored = linked_followup(queued, number, DOWNSTREAM, "QUEUED", started=True)
            # Pipeline may assign its resumed native run a new queue ID. The follow-up retains its initial admission.
            assert followup_identity(restored) == followup_identity(followup)
            assert_only_child(target_item, child_number, earlier_builds, earlier_queue)
            replay(queued, number)
            replay(queued, number)
            assert followup_identity(linked_followup(queued, number, DOWNSTREAM, "QUEUED", started=True)) == (
                followup_identity(restored)
            )
        finally:
            command(*COMPOSE, "start", "gretl2")
        child = status(followup, child_number, "SUCCESS")
        assert child["url"] == followup["url"]
        assert child["upstream"] == {"item": queued["item"], "number": number, "url": upstream["url"]}
        assert any(cause.get("upstreamProject") == queued["item"] and cause.get("upstreamBuild") == number
                   for cause in causes(child)), child
        assert child["revision"] == context["revision"] and child["branch"] == MAIN
        assert child["name"] == initial_target["definition"]["name"]
        result = child["url"] + "artifact/downstream/build/result.txt.gz"
        assert gzip.decompress(request(result)) == f"message={MESSAGE}\ncount=2\n".encode()

        replay(queued, number)
        completed = linked_followup(queued, number, DOWNSTREAM, "QUEUED", started=True)
        assert followup_identity(completed) == followup_identity(followup)
        assert_only_child(target_item, child_number, earlier_builds, earlier_queue)

        second = start_with_parameters(form("upstream")["token"], {"sourceValue": "Neuere Revision"})
        second_number = run_number(second)
        status(second, second_number, "SUCCESS")
        second_link = linked_followup(second, second_number, DOWNSTREAM, "QUEUED")
        second_child = run_number({"item": target_item, "queueId": second_link["queueId"]})
        failed_child = status({"item": target_item}, second_child, "FAILURE")
        assert failed_child["revision"] == newer
        assert b"Falscher Checkout" in request(failed_child["downloadUrl"])
        assert details(second, second_number)["status"] == "SUCCESS"
    print("Follow-ups: explicit values, older revisions, native links, persisted PENDING recovery, replay and independent results verified")


def followup_definition(target, values):
    return "onSuccess:\n  - job: " + target + "\n    parameters: " + json.dumps(values, ensure_ascii=False)


def append_definition(job, definition):
    return [f"cat >> {job}/job.yaml <<'GRETL_AUTOMATION_YAML'", "", definition, "GRETL_AUTOMATION_YAML"]


def copy_job(source, target, definition):
    return [f"cp -R {source} {target}", *append_definition(target, definition)]


def check_rejection(upstream_job, target, reason=None, hidden=False):
    item = native_item(target)
    before = launches(item)
    queued = start(upstream_job)
    number = run_number(queued)
    status(queued, number, "SUCCESS")
    rejection = linked_followup(queued, number, target, "REJECTED", user="demo-admin" if hidden else "demo-reader")
    assert rejection["message"] and not rejection.get("url") and not rejection.get("queueId"), rejection
    if reason:
        assert reason.casefold() in rejection["message"].casefold(), rejection
    if hidden:
        visible = linked_followup(queued, number, target, "REJECTED")
        assert visible["message"] == "Details zum Zieljob sind hier nicht verfügbar."
        assert not any(field in visible for field in ("item", "queueId", "url")), visible
    replay(queued, number)
    assert launches(item) == before, rejection
    return queued, number


def rejected_followups():
    suffix = uuid4().hex[:8]
    required = {"count": {"value": 2}}
    jobs = {
        "invalid_value": (DOWNSTREAM, {"message": {"value": "Vorgänger erfolgreich"}, "count": {"value": "kein Integer"}}),
        "required_value": (DOWNSTREAM, required),
        "unknown_target": ("missing_" + suffix, {"message": {"value": "Fehlendes Ziel"}, **required}),
    }
    paths = {case: case + "_" + suffix for case in jobs}
    edits = []
    for case, (target, values) in jobs.items():
        edits += copy_job("simple_gretl3", paths[case], followup_definition(target, values))
    with changes_on(MAIN, edits):
        for case, (target, _) in jobs.items():
            reason = {"invalid_value": "count", "required_value": "message", "unknown_target": "fehlt"}[case]
            check_rejection(paths[case], target, reason)
    print("Invalid and absent required values and missing target are visible without changing upstream SUCCESS")


def target_permissions():
    suffix = uuid4().hex[:8]
    upstream = "acl_source_" + suffix
    target = "acl_target_" + suffix
    edits = ["cp -R downstream " + target, *copy_job("simple_gretl3", upstream, followup_definition(target, {
        "message": {"value": "Ziel braucht Build-Recht"}, "count": {"value": 2},
    }))]
    with changes_on(MAIN, edits):
        get_json("gretl/catalog?branch=main")
        target_item = native_item(target)
        form(target, user=AUTOMATION)
        original = request(f"job/{target_item}/config.xml")
        deleted = False
        try:
            admin_script(f"""
                import jenkins.model.Jenkins
                import hudson.model.Item
                import hudson.security.AuthorizationMatrixProperty
                import org.jenkinsci.plugins.matrixauth.AuthorizationType
                import org.jenkinsci.plugins.matrixauth.PermissionEntry
                import org.jenkinsci.plugins.matrixauth.inheritance.NonInheritingStrategy
                def target = Jenkins.get().getItemByFullName({json.dumps(target_item)})
                def starter = new PermissionEntry(AuthorizationType.USER, 'demo-starter')
                def automation = new PermissionEntry(AuthorizationType.USER, 'demo-automation')
                def permissions = [(Item.READ): [starter, automation] as Set, (Item.BUILD): [starter] as Set]
                target.removeProperty(AuthorizationMatrixProperty.class)
                target.addProperty(new AuthorizationMatrixProperty(permissions, new NonInheritingStrategy()))
            """)
            form(target)
            expect_http(403, "Build", lambda: form(target, user=AUTOMATION))
            queued, number = check_rejection(upstream, target, "Startrecht", hidden=True)
            post(f"job/{target_item}/doDelete")
            deleted = True
            expect_http(404, "", lambda: get_json(f"job/{target_item}/api/json"))
            historical = linked_followup(queued, number, target, "REJECTED")
            assert historical["message"] == "Der Zieljob fehlt oder steht nicht zur Verfügung.", historical
            assert not any(field in historical for field in ("item", "queueId", "url")), historical
        finally:
            if not deleted:
                post(f"job/{target_item}/config.xml", original, "application/xml")
    print("Follow-up dispatch respects the automation identity's native target Job/Build permission")


def cycle():
    suffix = uuid4().hex[:8]
    first, second = "cycle_source_" + suffix, "cycle_target_" + suffix
    with changes_on(MAIN, [*copy_job("simple_gretl3", first, followup_definition(second, {})),
                           *copy_job("simple_gretl3", second, followup_definition(first, {}))]):
        expect_http(400, "Zykl", lambda: start(first))
        assert not launches(native_item(first)) and not launches(native_item(second))
    print("A cyclic graph is rejected before either job can enter the native queue")


def no_child(queued, number, result, target, before):
    finished = status(queued, number, result)
    assert not finished["followups"], finished["followups"]
    replay(queued, number)
    assert launches(native_item(target)) == before
    return finished


def failed_and_aborted():
    before = launches(native_item(DOWNSTREAM))
    context = form("failure")
    assert any(entry["job"] == DOWNSTREAM for entry in context["definition"]["onSuccess"])
    failed = start_with_parameters(context["token"])
    no_child(failed, run_number(failed), "FAILURE", DOWNSTREAM, before)

    suffix = uuid4().hex[:8]
    job = "automation_abort_" + suffix
    followup = followup_definition(DOWNSTREAM, {"message": {"value": "Abgebrochen"}, "count": {"value": 2}})
    edits = [*copy_job("simple_gretl3", job, followup),
             f"sed -i 's/task: pack/task: waitForCancellation/' {job}/job.yaml"]
    with changes_on(MAIN, edits):
        queued = start(job)
        number = run_number(queued)
        path = f"job/{queued['item']}/{number}"
        try:
            until(lambda: b"GRETL-Abbruchtest gestartet" in request(path + "/consoleText"),
                  "The original GRETL job did not reach the long-running task")
            post(path + "/stop", user="demo-starter")
            no_child(queued, number, "ABORTED", DOWNSTREAM, before)
        finally:
            if get_json(path + "/api/json")["building"]:
                post(path + "/stop", user="demo-starter")
                until(lambda: native_result(path), "The test job did not stop")
    print("A GRETL failure and a native abort do not start the configured success target")


def processing_loss():
    job = "automation_processing_" + uuid4().hex[:8]
    followup = followup_definition(DOWNSTREAM, {"message": {"value": "Publikation"}, "count": {"value": 2}})
    target = native_item(DOWNSTREAM)
    before = launches(target)
    with changes_on(MAIN, copy_job("review_processing_db", job, followup)):
        context = form(job)
        payload = signed_form_payload(context["token"])
        assert (payload["job"], payload["branch"], payload["user"]) == (job, MAIN, "demo-starter")
        run_id = str(UUID(payload["id"]))
        container = f"gretl-processing-db-{run_id}"
        queued = start_with_parameters(context["token"])
        number = run_number(queued)
        path = f"job/{queued['item']}/{number}"
        try:
            def review():
                pending = details(queued, number, user=REVIEWER)
                return pending.get("approval") if pending["status"] == "REVIEW" else None

            approval = until(review, "Processing job did not wait for native review")
            assert approval["canProceed"]
            resources = processing_resources(run_id)
            assert resources == {
                "container": container,
                "network": f"gretl-processing-net-{run_id}",
                "volume": f"gretl-processing-data-{run_id}",
            }, resources
            db = ("docker", "exec", container, "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
                  "-U", "demo", "-d", "processing", "-c")
            assert command(*db, "SELECT count(*) FROM pg_namespace WHERE nspname IN ('gretl_input', 'gretl_output')") == "2"
            assert command(*db, "SELECT ST_AsText(location), ST_SRID(location) FROM gretl_input.gretl_demo_point") == (
                "POINT(2600000 1200000)|2056"
            )
            command(*db, "ALTER TABLE gretl_input.gretl_demo_point SET SCHEMA public")
            assert command(*db, "SELECT count(*) FROM public.gretl_demo_point") == "1"
            values = {"parameter": [{"name": "gretlComment", "value": "Verarbeitungsstand kontrolliert"}]}
            post(approval["proceedUrl"], urlencode({"json": json.dumps(values)}).encode(), user=REVIEWER)
            failed = no_child(queued, number, "FAILURE", DOWNSTREAM, before)
            assert not failed["artifacts"], failed
            assert "PostGIS-Ergebnis publizieren" not in {stage["name"] for stage in failed["stages"]}
            assert "Der für die Fortsetzung benötigte Processing-Zustand fehlt" in request(failed["downloadUrl"]).decode()
            assert not any(processing_resources(run_id).values())
        finally:
            if get_json(path + "/api/json")["building"]:
                post(path + "/stop", user="demo-starter")
                until(lambda: native_result(path), "The test processing job did not stop")
    print("Missing prepared PostGIS data ignores the public decoy and prevents publication and the success follow-up")


def scheduled_copy(revision, job):
    source = ("git --git-dir=/srv/gretljobs.git show " + revision + ":scheduled/")
    return [
        f"mkdir {job}",
        f"{source}build.gradle > {job}/build.gradle",
        f"{source}job.yaml > {job}/job.yaml",
        f"""sed -i "s/^  cron: .*$/  cron: '* * * * *'/" {job}/job.yaml""",
    ]


def wait_timer(item, exclude=()):
    def next_timer():
        for build in runs_for(item):
            if build["number"] in exclude:
                continue
            detail = details({"item": item}, build["number"])
            if any(cause.get("_class", "").endswith("TimerTrigger$TimerTriggerCause")
                   for cause in causes(detail)):
                return build
        return None

    return until(next_timer, "No native Jenkins minute event for the permitted timer", timeout=150)


def group_starts(job):
    for user in (ALW, AGI):
        queued = start(job, user=user)
        finished = status(queued, run_number(queued), "SUCCESS")
        assert finished["trigger"] == f"Manuell – {user}", finished["trigger"]
    url = finished["url"]
    artifact = url + f"artifact/{job}/build/result.txt.gz"
    assert gzip.decompress(request(artifact, user=ALW)).startswith(b"message=")
    assert b"Finished: SUCCESS" in request(url + "consoleText", user=ALW)
    reject_native_read(artifact)
    expect_http(404, "", lambda: post(f"job/{queued['item']}/build", user="demo-limited"))

    stale = form(job, user=ALW)["token"]
    with changes_on(MAIN, [f"sed -i 's/^  startGroups:.*/  startGroups: []/' {job}/job.yaml"]):
        def access_revoked():
            try:
                request(artifact, user=ALW)
            except HTTPError as error:
                assert error.code in (403, 404), error.code
                return True
            return False

        until(access_revoked, "The periodic task did not revoke native artifact access", timeout=100)
        expect_http(404, "nicht verfügbar", lambda: submit(stale, user=ALW))
        assert form(job, user=AGI)["definition"]["authorization"]["startGroups"] == []

    def access_restored():
        try:
            return request(artifact, user=ALW)
        except HTTPError as error:
            assert error.code in (403, 404), error.code
            return None

    until(access_restored, "The periodic task did not restore native artifact access", timeout=100)
    stale = form(job, user=ALW)["token"]
    with changes_on(MAIN, [f"sed -i 's/^  startGroups:.*/  startGroups: []/' {job}/job.yaml"]):
        expect_http(404, "nicht verfügbar", lambda: submit(stale, user=ALW))
    print("ALW and AGI started the same Cron job manually. The start checks the current groups, and periodic sync revokes and restores native reads.")


def timer_policy():
    suffix = uuid4().hex[:8]
    job = "timer_" + suffix
    wrong_profile = "timer_wrong_profile_" + suffix
    wrong_volume = "timer_wrong_volume_" + suffix
    revision = git_fixture("rev-parse", "refs/heads/main")
    wrong_profile_edits = scheduled_copy(revision, wrong_profile) + [
        f"sed -i 's/^profile: gretl3$/profile: gretl2/' {wrong_profile}/job.yaml",
    ]
    wrong_volume_edits = scheduled_copy(revision, wrong_volume) + [
        rf"sed -i 's/^volumes: \[shared\]$/volumes: [not-configured]/' {wrong_volume}/job.yaml",
    ]
    dynamic_branch = "adhoc/timer-" + suffix
    dynamic_edits = scheduled_copy(revision, job) + [
        rf"sed -i 's/^volumes: \[shared\]$/volumes: [reference]/; /^  notification: demo$/d' {job}/job.yaml",
        f"sed -i \"s@/gretl-volumes/shared@/gretl-volumes/reference@; /new File(shared, 'last.txt').setText/d\" {job}/build.gradle",
    ]
    eligible = native_item(job)
    denied = [native_item(job, branch=FEATURE), native_item(wrong_profile), native_item(wrong_volume),
              native_item(job, branch=dynamic_branch)]
    feature_edits = scheduled_copy(revision, job) + [f"sed -i 's/^  startGroups:.*/  startGroups: []/' {job}/job.yaml"]
    with fixture_branch(dynamic_branch), changes_on(dynamic_branch, dynamic_edits), changes_on(
            FEATURE, feature_edits), changes_on(
            MAIN, scheduled_copy(revision, job) + wrong_profile_edits + wrong_volume_edits) as first_revision:
        initial = form(job)
        assert initial["revision"] == first_revision
        assert initial["definition"]["schedule"]["cron"] == "* * * * *"
        assert form(job, branch=FEATURE)["definition"]["profile"] == "gretl3"
        assert form(job, user=ALW, branch=dynamic_branch)["definition"]["authorization"]["startGroups"] == ["GA_Gretl_vlwaa"]
        expect_http(404, "nicht verfügbar", lambda: form(job, user=ALW, branch=FEATURE))
        expect_http(404, "nicht verfügbar", lambda: form(job, user="demo-limited"))
        assert form(wrong_profile)["definition"]["profile"] == "gretl2"
        expect_http(400, "volumes", lambda: form(wrong_volume))
        dynamic_form = form(job, branch=dynamic_branch)
        assert dynamic_form["definition"]["profile"] == "gretl3"
        assert dynamic_form["definition"]["schedule"]["cron"] == "* * * * *"
        expected_value = initial["definition"]["schedule"]["parameters"]["message"]

        newer = None
        try:
            command(*COMPOSE, "stop", "gretl3")
            try:
                until(lambda: get_json("computer/gretl3/api/json")["offline"], "GRETL 3 is still online")
                assert get_json("computer/gretl3-alt/api/json")["offline"], "Replacement agent must be stopped"
                first = wait_timer(eligible)
                queued = {"item": eligible, "queueId": first["queueId"]}
                until(lambda: details(queued, first["number"])["status"] == "QUEUED",
                      "The first timer run did not wait for the demo GRETL agent")
                before = details(queued, first["number"])
                assert before["revision"] == first_revision and before["branch"] == MAIN
                first_ref, newer = fixture_commit("refs/heads/main", [
                    f"sed -i 's/^name:.*/name: Zeitplan nach Git-Wechsel/' {job}/job.yaml",
                ])
                assert first_ref == first_revision
                assert form(job)["revision"] == newer
            finally:
                command(*COMPOSE, "start", "gretl3")
            finished = status(queued, first["number"], "SUCCESS")
            assert finished["revision"] == first_revision
            assert finished["name"] == initial["definition"]["name"]
            assert first_revision in request(finished["downloadUrl"]).decode()
            output = request(finished["url"] + f"artifact/{job}/build/result.txt.gz")
            assert gzip.decompress(output) == f"message={expected_value}\n".encode()

            second = wait_timer(eligible, exclude=(first["number"],))
            assert second["queueId"] != first["queueId"]
            newer_run = status({"item": eligible}, second["number"], "SUCCESS")
            assert newer_run["revision"] == newer and newer_run["name"] == "Zeitplan nach Git-Wechsel"
            assert all(not launches(item) for item in denied), [(item, launches(item)) for item in denied]
            group_starts(job)
            context = form(job, user=ALW, branch=dynamic_branch)
            dynamic = submit(context["token"], user=ALW)
            dynamic_run = status(dynamic, run_number(dynamic), "SUCCESS")
            retained_artifact = dynamic_run["url"] + f"artifact/{job}/build/result.txt.gz"
            with changes_on(dynamic_branch, [f"rm {job}/job.yaml"]):
                expect_http(404, "nicht verfügbar", lambda: submit(context["token"], user=ALW))
                assert request(retained_artifact, user=ALW)
        finally:
            if newer:
                git_fixture("update-ref", "refs/heads/main", first_revision, newer)
    expect_http(404, "Branch", lambda: form(job, user=ALW, branch=dynamic_branch))
    assert request(retained_artifact, user=ALW)
    print("Two genuine timer events show queue-time Git binding and branch, profile and resource schedule rules")
    print("Deleting the branch or job preserved the original group's native artifact access.")


def main():
    until(lambda: get_json("gretl/catalog"), "Jenkins did not start", timeout=150)
    successful_followup()
    dynamic_branch_followup()
    followup_resource_policy()
    rejected_followups()
    target_permissions()
    cycle()
    failed_and_aborted()
    processing_loss()
    timer_policy()


if __name__ == "__main__":
    main()
