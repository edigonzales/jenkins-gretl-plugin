const {execFileSync} = require("node:child_process");
const {randomUUID} = require("node:crypto");
const path = require("node:path");
const {gunzipSync} = require("node:zlib");
const {expect, request, test} = require("@playwright/test");

const jenkins = new URL((process.env.GRETL_TEST_URL || "http://localhost:18080/jenkins").replace(/\/$/, "") + "/");
if (jenkins.protocol !== "http:" || !["localhost", "127.0.0.1", "[::1]"].includes(jenkins.hostname)) {
  throw new Error("Die Freigabeprüfung verwendet nur den lokalen Jenkins.");
}
const app = new URL("gretl/", jenkins);
const repo = path.join(__dirname, "..");
const mainRef = "refs/heads/main";
const starterUser = "demo-starter";
const reviewerUser = "demo-review";
const adminUser = "demo-admin";
const readerUser = "demo-reader";
const processingJob = "review_processing_db";
const publicationStage = "PostGIS-Ergebnis publizieren";
const processingOwnerLabel = "ch.so.agi.gretl.processing-run";

function native(relative) {
  const url = new URL(relative, jenkins);
  if (url.origin !== jenkins.origin || !url.pathname.startsWith(jenkins.pathname)) {
    throw new Error("Der getestete Jenkins-Link verweist ausserhalb des lokalen Kontextpfads.");
  }
  return url.href;
}

function docker(...args) {
  return execFileSync("docker", args, {cwd: repo, encoding: "utf8", timeout: 60_000}).trim();
}

function compose(...args) {
  return docker("compose", ...args);
}

function fixtureCommit(changes) {
  const code = "import json,sys; from job_contract import fixture_commit; " +
    "print(json.dumps(fixture_commit('refs/heads/main', json.load(sys.stdin))))";
  return JSON.parse(execFileSync("python3", ["-c", code], {
    cwd: repo,
    env: {...process.env, PYTHONPATH: __dirname},
    input: JSON.stringify(changes),
    encoding: "utf8",
    timeout: 30_000,
  }));
}

function restoreFixture([original, updated]) {
  compose("exec", "-T", "git-fixture", "git", "--git-dir=/srv/gretljobs.git", "update-ref", mainRef, original, updated);
}

async function apiUser(user) {
  return request.newContext({
    extraHTTPHeaders: {Authorization: "Basic " + Buffer.from(user + ":" + user).toString("base64")},
  });
}

async function browserUser(browser, user) {
  const context = await browser.newContext({locale: "de-CH"});
  try {
    const page = await context.newPage();
    await page.goto(native("login"), {waitUntil: "domcontentloaded"});
    await page.locator("input[name='j_username']").fill(user);
    await page.locator("input[name='j_password']").fill(user);
    await page.locator("button[type='submit']").click();
    await expect(page).not.toHaveURL(/\/login(?:\?|$)/);
    return {context, page};
  } catch (error) {
    await context.close();
    throw error;
  }
}

function view(name, parameters) {
  const url = new URL(app);
  const query = name === "run" ? {item: parameters.item, number: parameters.number} : parameters;
  url.search = new URLSearchParams({view: name, ...query});
  return url.href;
}

async function json(api, url) {
  const response = await api.get(url, {timeout: 10_000});
  if (!response.ok()) {
    throw new Error("GET " + url + ": HTTP " + response.status());
  }
  return response.json();
}

async function startJob(page, job) {
  await page.goto(view("start", {branch: "main", job}), {waitUntil: "domcontentloaded"});
  const [submission] = await Promise.all([
    page.waitForResponse(response => response.url() === new URL("start", app).href && response.request().method() === "POST"),
    page.getByRole("button", {name: "Job starten"}).click(),
  ]);
  expect(submission.ok()).toBe(true);
  const token = new URLSearchParams(submission.request().postData()).get("token");
  const form = JSON.parse(Buffer.from(token.split(".")[0], "base64url").toString("utf8"));
  expect(form).toMatchObject({branch: "main", job, user: starterUser});
  await expect(page).toHaveURL(/view=executions&queued=\d+/);
  const queueId = Number(new URL(page.url()).searchParams.get("queued"));
  let executable;
  await expect.poll(async () => {
    try {
      ({executable} = await json(page.request, native("queue/item/" + queueId + "/api/json")));
    } catch {
      return false;
    }
    return Boolean(executable);
  }, {timeout: 30_000}).toBe(true);
  const [, item, number] = new URL(executable.url).pathname.match(/\/job\/([^/]+)\/(\d+)\/?$/);
  return {item: decodeURIComponent(item), number: Number(number), queueId, formId: form.id, token};
}

async function detail(api, {item, number}) {
  const query = new URLSearchParams({item, number});
  return (await json(api, new URL("run?" + query, app).href)).data;
}

async function waitDetail(api, run, status, earlierApproval) {
  let data;
  await expect.poll(async () => {
    try {
      data = await detail(api, run);
    } catch {
      return "";
    }
    if (status === "REVIEW" && (!data.approval || data.approval.id === earlierApproval)) {
      if (["REVIEW", "RUNNING", "QUEUED"].includes(data.status)) return "";
    }
    if (data.status !== status && ["SUCCESS", "FAILURE", "ABORTED", "UNSTABLE"].includes(data.status)) {
      const tail = (await consoleText(api, data)).slice(-4000);
      throw new Error(`Lauf ${run.number} endete mit ${data.status} vor ${status}\n${tail}`);
    }
    return data.status;
  }, {timeout: 80_000}).toBe(status);
  return data;
}

async function waitComputer(api, name, offline) {
  await expect.poll(async () => {
    try {
      const computer = await json(api, native("computer/" + name + "/api/json?tree=offline"));
      return computer.offline;
    } catch {
      return null;
    }
  }, {timeout: 45_000}).toBe(offline);
}

async function waitWithoutExecutor(api, name) {
  await expect.poll(async () => {
    const computer = await json(api, native("computer/" + name + "/api/json?tree=offline,executors[idle]"));
    return !computer.offline && computer.executors.length > 0 && computer.executors.every(executor => executor.idle);
  }, {timeout: 15_000}).toBe(true);
}

async function artifact(api, data, filename) {
  const published = data.artifacts.find(result => result.url.endsWith("/" + filename));
  expect(published, "published artifact " + filename).toBeTruthy();
  const response = await api.get(native(published.url));
  expect(response.ok()).toBe(true);
  return gunzipSync(await response.body()).toString("utf8");
}

async function consoleText(api, data) {
  const response = await api.get(native(data.downloadUrl));
  expect(response.ok()).toBe(true);
  return response.text();
}

async function crumb(api) {
  const crumbData = await json(api, native("crumbIssuer/api/json"));
  return {[crumbData.crumbRequestField]: crumbData.crumb};
}

async function nativePost(api, target, form, headers) {
  return api.post(native(target), {form, headers: headers || await crumb(api), maxRedirects: 0});
}

function approve(comment) {
  return {json: JSON.stringify({parameter: [
    {name: "gretlDecision", value: "approve"},
    {name: "gretlComment", value: comment},
  ]})};
}

function expectDecision(log, decision, user, comment = "") {
  const prefix = decision + " · " + user + " · ";
  const lines = log.split(/\r?\n/).filter(line => line.startsWith(prefix));
  expect(lines).toHaveLength(1);
  const [stamp, annotation] = lines[0].slice(prefix.length).split(" · ");
  expect(stamp).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$/);
  expect(annotation).toBe(comment ? "Kommentar " + comment : undefined);
}

async function stopRemainingRun(api, run) {
  if (!run) return;
  const data = await detail(api, run).catch(() => null);
  if (data?.canCancel && data.cancelUrl) {
    const response = await nativePost(api, data.cancelUrl);
    expect(response.status()).toBeLessThan(400);
    await waitDetail(api, run, "ABORTED");
  }
}

function agentWorkspace(service, volumeKey, ...profile) {
  const container = compose(...profile, "ps", "-q", service);
  expect(container).toBeTruthy();
  const agent = JSON.parse(docker("inspect", container))[0];
  const volume = compose(...profile, "exec", "-T", service, "printenv", "GRETL_WORKSPACE_VOLUME");
  const owner = JSON.parse(docker("volume", "inspect", volume))[0];
  const labels = agent.Config.Labels;
  expect(labels["com.docker.compose.project"]).toBeTruthy();
  expect(labels["com.docker.compose.service"]).toBe(service);
  expect(owner.Labels["com.docker.compose.project"]).toBe(labels["com.docker.compose.project"]);
  expect(owner.Labels["com.docker.compose.volume"]).toBe(volumeKey);
  expect(agent.Mounts).toEqual(expect.arrayContaining([
    expect.objectContaining({Type: "volume", Name: volume, Destination: "/work"}),
  ]));
  return {container, volume};
}

function restartController() {
  const controller = compose("ps", "-q", "controller");
  const started = docker("inspect", "--format", "{{.State.StartedAt}}", controller);
  compose("restart", "controller");
  expect(compose("ps", "-q", "controller")).toBe(controller);
  expect(docker("inspect", "--format", "{{.State.StartedAt}}", controller)).not.toBe(started);
}

function replaceAgent(volume) {
  compose("stop", "gretl3");
  compose("rm", "-f", "gretl3");
  docker("volume", "rm", volume);
  expect(docker("volume", "ls", "-q", "--filter", "name=" + volume).split("\n")).not.toContain(volume);
  compose("--profile", "replacement", "up", "-d", "--no-deps", "--no-build", "gretl3-alt");
}

async function restoreOriginalAgent(api) {
  try {
    compose("--profile", "replacement", "stop", "gretl3-alt");
  } finally {
    compose("up", "-d", "--no-deps", "--no-build", "gretl3");
    await waitComputer(api, "gretl3", false);
  }
}

function processingSql(database, sql) {
  return docker("exec", database.id, "psql", "-X", "-qAt", "-v", "ON_ERROR_STOP=1",
    "-U", "demo", "-d", "processing", "-c", sql);
}

function processingResources(run) {
  expect(run.formId).toMatch(/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
  return {
    owner: run.formId,
    container: "gretl-processing-db-" + run.formId,
    volume: "gretl-processing-data-" + run.formId,
    network: "gretl-processing-net-" + run.formId,
  };
}

function processingPresence({container, volume, network}) {
  return {
    container: docker("ps", "--all", "--format", "{{.Names}}").split("\n").includes(container),
    volume: docker("volume", "ls", "--format", "{{.Name}}").split("\n").includes(volume),
    network: docker("network", "ls", "--format", "{{.Name}}").split("\n").includes(network),
  };
}

function expectProcessingState(run, easting = 2600000) {
  const resources = processingResources(run);
  const [container] = JSON.parse(docker("container", "inspect", resources.container));
  const [volume] = JSON.parse(docker("volume", "inspect", resources.volume));
  const [network] = JSON.parse(docker("network", "inspect", resources.network));
  expect(container.State.Running).toBe(true);
  expect(container.Config.Labels[processingOwnerLabel]).toBe(resources.owner);
  expect(volume.Labels[processingOwnerLabel]).toBe(resources.owner);
  expect(network.Labels[processingOwnerLabel]).toBe(resources.owner);
  expect(network.Internal).toBe(true);
  expect(Object.keys(container.HostConfig.PortBindings || {})).toHaveLength(0);
  expect(Object.keys(container.NetworkSettings.Networks)).toEqual([resources.network]);
  expect(container.Mounts).toEqual(expect.arrayContaining([
    expect.objectContaining({Type: "volume", Name: resources.volume, Destination: "/var/lib/postgresql/data"}),
  ]));
  const database = {...resources, id: container.Id};
  expect(processingSql(database, "SELECT nspname FROM pg_namespace WHERE nspname IN " +
    "('gretl_input', 'gretl_output') ORDER BY nspname")).toBe("gretl_input\ngretl_output");
  expect(processingSql(database, "SELECT ST_AsText(location), ST_SRID(location) FROM gretl_input.gretl_demo_point"))
    .toBe(`POINT(${easting} 1200000)|2056`);
  return database;
}

async function expectProcessingCleanup(resources) {
  await expect.poll(() => processingPresence(resources), {timeout: 15_000})
    .toEqual({container: false, volume: false, network: false});
}

function removeProcessingContainer(database) {
  const since = new Date().toISOString();
  docker("rm", "--force", "--volumes", database.id);
  expect(processingPresence(database)).toEqual({container: false, volume: true, network: true});
  return since;
}

function expectNoProcessingRecreation(database, since) {
  const actions = docker("events", "--since", since, "--until", new Date().toISOString(),
    "--filter", "type=container", "--filter", "label=" + processingOwnerLabel + "=" + database.owner,
    "--format", "{{.Action}}").split("\n");
  expect(actions).toContain("destroy");
  expect(actions).not.toContain("create");
}

function expectNoPublication(data) {
  expect(data.stages.map(stage => stage.name)).not.toContain(publicationStage);
  expect(data.artifacts.some(result => result.url.endsWith("/result.txt.gz"))).toBe(false);
}

test("Dateiprüfung setzt nach Controller-Neustart und Agent-Ersatz denselben Lauf fort", async ({browser}, testInfo) => {
  test.setTimeout(240_000);
  const admin = await apiUser(adminUser);
  const startApi = await apiUser(starterUser);
  let starter, reviewer, run, sourceChange;
  let replacementStarted = false;
  try {
    await waitComputer(admin, "gretl3", false);
    const original = agentWorkspace("gretl3", "work3");
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, "review");
    const before = await waitDetail(starter.context.request, run, "REVIEW");
    expect(before.number).toBe(run.number);
    expect(before.approval.canProceed).toBe(false);
    expect(before.approval.repeat).toBe(false);
    await starter.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await expect(starter.page.getByText(before.approval.message, {exact: true})).toBeVisible();
    await expect(starter.page.getByRole("button", {name: "Freigeben", exact: true})).toHaveCount(0);
    await expect(starter.page.getByRole("button", {name: "Erneut prüfen", exact: true})).toHaveCount(0);
    await waitWithoutExecutor(admin, "gretl3");
    await expectProcessingCleanup(processingResources(run));
    expect(docker("ps", "--all", "--filter", "volume=" + original.volume, "-q").split("\n"))
      .toEqual([original.container.slice(0, 12)]);
    expect(await consoleText(starter.context.request, before)).toContain("Running on gretl3 in ");
    expect(await artifact(starter.context.request, before, "review.txt.gz")).toBe("Prüfstand: Zürich West\n");

    sourceChange = fixtureCommit([
      "sed -i 's/Freigabe verbindlich./Neu vom Branch./' review/build.gradle",
      "sed -i 's/Datei prüfen und freigeben/Geänderte Definition/' review/job.yaml",
    ]);
    expect(sourceChange[0]).toBe(before.revision);
    const current = await json(starter.context.request, new URL("form?branch=main&job=review", app).href);
    expect(current.data.revision).toBe(sourceChange[1]);
    expect(current.data.definition.name).toBe("Geänderte Definition");

    await starter.context.close();
    starter = null;
    restartController();
    replacementStarted = true;
    replaceAgent(original.volume);
    await waitComputer(admin, "gretl3", true);
    await waitComputer(admin, "gretl3-alt", false);
    await waitWithoutExecutor(admin, "gretl3-alt");
    const replacement = agentWorkspace("gretl3-alt", "work3alt", "--profile", "replacement");
    expect(replacement.volume).not.toBe(original.volume);
    expect(replacement.container).not.toBe(original.container);

    reviewer = await browserUser(browser, reviewerUser);
    await reviewer.page.goto(view("executions", {}), {waitUntil: "domcontentloaded"});
    await reviewer.page.getByRole("link", {name: "Freigabe erforderlich", exact: true}).click();
    await expect(reviewer.page).toHaveURL(/view=executions&review=true/);
    const queuedReview = reviewer.page.getByRole("row").filter({
      has: reviewer.page.locator('a[href="' + view("run", {item: run.item, number: run.number}) + '"]'),
    });
    await expect(queuedReview).toContainText("Freigabe erforderlich");
    await queuedReview.getByRole("link", {name: "Lauf öffnen"}).click();
    await expect(reviewer.page.getByText(before.approval.message, {exact: true})).toBeVisible();
    const review = reviewer.page.locator(".gretl-review-form");
    await expect(review.getByText("Frist je Prüfrunde", {exact: true})).toBeVisible();
    await expect(review.getByText("8 Minuten", {exact: true})).toBeVisible();
    await expect(review.getByText("Freigabeberechtigte", {exact: true})).toBeVisible();
    await expect(review.getByText(reviewerUser, {exact: true})).toBeVisible();
    await expect(reviewer.page.getByRole("button", {name: "Erneut prüfen", exact: true})).toHaveCount(0);
    await reviewer.page.screenshot({path: testInfo.outputPath("freigabe.png")});
    const reopened = await waitDetail(reviewer.context.request, run, "REVIEW");
    expect(reopened.approval).toMatchObject({id: before.approval.id, canProceed: true});
    const replayedForm = await nativePost(startApi, "gretl/start", {token: run.token});
    expect(replayedForm.ok()).toBe(true);
    expect((await replayedForm.json()).data.queueId).toBe(run.queueId);
    const runIdentity = {
      name: before.name, number: run.number, url: before.url, revision: before.revision,
      image: before.image, pluginVersion: before.pluginVersion,
    };
    expect(reopened).toMatchObject(runIdentity);
    const comment = "Prüfung nach Agent-Ersatz";
    await reviewer.page.getByLabel("Kommentar").fill(comment);
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();

    const finished = await waitDetail(reviewer.context.request, run, "SUCCESS");
    expect(finished).toMatchObject(runIdentity);
    const nativeRun = await json(reviewer.context.request, native(finished.url + "api/json"));
    expect(nativeRun).toMatchObject({number: run.number, id: String(run.number), result: "SUCCESS"});
    const output = await artifact(reviewer.context.request, finished, "result.txt.gz");
    expect(output).toBe("Prüfstand: Zürich West\nFreigabe verbindlich.\n");
    const log = await consoleText(reviewer.context.request, finished);
    expect(log).toContain("Running on gretl3-alt in ");
    expectDecision(log, "Freigegeben", reviewerUser, comment);
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        try {
          if (replacementStarted) await restoreOriginalAgent(admin);
        } finally {
          await startApi.dispose();
          await admin.dispose();
        }
      }
    }
  }
});

test("Verzeichnis-Symlink im Checkpoint verhindert die Dateifreigabe", async ({browser}) => {
  test.setTimeout(150_000);
  const admin = await apiUser(adminUser);
  let starter, run, sourceChange;
  try {
    const fixture = "review_checkpoint_link_" + randomUUID().slice(0, 8);
    sourceChange = fixtureCommit([
      "cp -R review " + fixture,
      "sed -i 's#build/state.txt#build/link/state.txt#' " + fixture + "/job.yaml",
      "cat >> " + fixture + "/build.gradle <<'GRETL_LINK'",
      "",
      "tasks.named('createState') {",
      "    doLast {",
      "        def target = file('build/synthetic')",
      "        target.mkdirs()",
      "        new File(target, 'state.txt').setText(state.getText('UTF-8'), 'UTF-8')",
      "        java.nio.file.Files.createSymbolicLink(file('build/link').toPath(), java.nio.file.Paths.get('synthetic'))",
      "    }",
      "}",
      "GRETL_LINK",
    ]);
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, fixture);
    const failed = await waitDetail(starter.context.request, run, "FAILURE");
    expect(failed.approval).toBeUndefined();
    expect(failed.stages).toContainEqual({name: "Prüfstand vorbereiten", status: "SUCCESS"});
    expect(failed.stages).toContainEqual({name: "Arbeitsstand sichern", status: "FAILURE"});
    expect(failed.stages.some(stage => stage.name.startsWith("Datei freigeben"))).toBe(false);
    expect(failed.stages.some(stage => stage.name === "Prüfstand publizieren")).toBe(false);
    expect(await consoleText(starter.context.request, failed)).toContain(
      "Für die Fortsetzung ist eine reguläre Datei ohne symbolische Links erforderlich: build/link/state.txt");
  } finally {
    await starter?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        await admin.dispose();
      }
    }
  }
});

test("Symbolischer Zielpfad verhindert die Wiederherstellung nach der Dateifreigabe", async ({browser}) => {
  test.setTimeout(150_000);
  const admin = await apiUser(adminUser);
  let starter, reviewer, run, sourceChange;
  try {
    const fixture = "review_restore_link_" + randomUUID().slice(0, 8);
    sourceChange = fixtureCommit([
      "cp -R review " + fixture,
      "mkdir -p " + fixture + "/build/synthetic",
      "touch " + fixture + "/build/synthetic/.keep",
      "ln -s synthetic " + fixture + "/build/restore-link",
      "sed -i 's#build/state.txt#build/restore-link/state.txt#' " + fixture + "/job.yaml",
      "sed -i \"s#finalText.setText(state.getText#finalText.setText(file('build/restore-link/state.txt').getText#\" " + fixture + "/build.gradle",
      "cat >> " + fixture + "/build.gradle <<'GRETL_RESTORE_LINK'",
      "",
      "tasks.named('createState') {",
      "    doLast {",
      "        def destination = projectDir.toPath().resolve('build/restore-link')",
      "        if (!java.nio.file.Files.isSymbolicLink(destination)) {",
      "            throw new GradleException('Der synthetische Restore-Link fehlt im Checkout.')",
      "        }",
      "        java.nio.file.Files.delete(destination)",
      "        java.nio.file.Files.createDirectory(destination)",
      "        java.nio.file.Files.copy(state.toPath(), destination.resolve('state.txt'))",
      "    }",
      "}",
      "GRETL_RESTORE_LINK",
    ]);
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, fixture);
    const pending = await waitDetail(starter.context.request, run, "REVIEW");
    expect(pending.stages).toContainEqual({name: "Arbeitsstand sichern", status: "SUCCESS"});
    expect(await artifact(starter.context.request, pending, "review.txt.gz")).toBe("Prüfstand: Zürich West\n");

    reviewer = await browserUser(browser, reviewerUser);
    await reviewer.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    const comment = "Datei zur Publikation bestätigt";
    await reviewer.page.getByLabel("Kommentar").fill(comment);
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();

    const failed = await waitDetail(reviewer.context.request, run, "FAILURE");
    expect(failed.stages.some(stage => stage.name === "Prüfstand publizieren")).toBe(false);
    expect(failed.artifacts.some(result => result.url.endsWith("/result.txt.gz"))).toBe(false);
    const log = await consoleText(reviewer.context.request, failed);
    expectDecision(log, "Freigegeben", reviewerUser, comment);
    expect(log).toContain("Für die Fortsetzung ist ein Pfad ohne symbolische Links erforderlich");
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        await admin.dispose();
      }
    }
  }
});

test("PostGIS-Freigabe verwendet nach Controller-Neustart und Agent-Ersatz dieselbe Datenbank", async ({browser}) => {
  test.setTimeout(240_000);
  const admin = await apiUser(adminUser);
  let starter, reviewer, run;
  let replacementStarted = false;
  try {
    await waitComputer(admin, "gretl3", false);
    const original = agentWorkspace("gretl3", "work3");
    const engine = compose("exec", "-T", "gretl3", "docker", "info", "--format", "{{.ID}}");
    expect(engine).toBeTruthy();
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, processingJob);
    const before = await waitDetail(starter.context.request, run, "REVIEW");
    await starter.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await expect(starter.page.getByText(before.approval.message, {exact: true})).toBeVisible();
    expect(await consoleText(starter.context.request, before)).toContain("Running on gretl3 in ");
    await waitWithoutExecutor(admin, "gretl3");
    const database = expectProcessingState(run);

    await starter.context.close();
    starter = null;
    restartController();
    replacementStarted = true;
    replaceAgent(original.volume);
    await waitComputer(admin, "gretl3", true);
    await waitComputer(admin, "gretl3-alt", false);
    await waitWithoutExecutor(admin, "gretl3-alt");
    const replacement = agentWorkspace("gretl3-alt", "work3alt", "--profile", "replacement");
    expect(replacement.container).not.toBe(original.container);
    expect(replacement.volume).not.toBe(original.volume);
    expect(compose("--profile", "replacement", "exec", "-T", "gretl3-alt", "docker", "info", "--format", "{{.ID}}"))
      .toBe(engine);

    reviewer = await browserUser(browser, reviewerUser);
    await reviewer.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await expect(reviewer.page.getByText(before.approval.message, {exact: true})).toBeVisible();
    const reopened = await waitDetail(reviewer.context.request, run, "REVIEW");
    expect(reopened.approval).toMatchObject({id: before.approval.id, canProceed: true});
    expect(expectProcessingState(run)).toEqual(database);
    const comment = "Geometrie nach Neustart bestätigt";
    await reviewer.page.getByLabel("Kommentar").fill(comment);
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();

    const finished = await waitDetail(reviewer.context.request, run, "SUCCESS");
    expect(finished).toMatchObject({number: run.number, url: before.url, revision: before.revision});
    const nativeRun = await json(reviewer.context.request, native(finished.url + "api/json"));
    expect(nativeRun).toMatchObject({number: run.number, id: String(run.number), result: "SUCCESS"});
    expect(finished.stages).toContainEqual({name: publicationStage, status: "SUCCESS"});
    expect(await artifact(reviewer.context.request, finished, "result.txt.gz"))
      .toMatch(/^"?wkt"?,\s*"?srid"?\r?\n"?POINT\(2600000 1200000\)"?,\s*"?2056"?\r?\n?$/);
    const log = await consoleText(reviewer.context.request, finished);
    expect(log).toContain("Running on gretl3-alt in ");
    expectDecision(log, "Freigegeben", reviewerUser, comment);
    await expectProcessingCleanup(database);
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (replacementStarted) await restoreOriginalAgent(admin);
      } finally {
        await admin.dispose();
      }
    }
  }
});

for (const resource of ["Schema", "Tabelle", "Datenbankcontainer"]) {
  test("Processing-Verlust verhindert die Publikation: " + resource, async ({browser}) => {
    test.setTimeout(210_000);
    const admin = await apiUser(adminUser);
    let starter, reviewer, run;
    try {
      starter = await browserUser(browser, starterUser);
      run = await startJob(starter.page, processingJob);
      await waitDetail(starter.context.request, run, "REVIEW");
      const database = expectProcessingState(run);
      let removedAt;
      if (resource === "Tabelle") {
        processingSql(database, "DROP TABLE gretl_input.gretl_demo_point");
        expect(processingSql(database, "SELECT to_regclass('gretl_input.gretl_demo_point') IS NULL")).toBe("t");
      } else if (resource === "Schema") {
        processingSql(database, "DROP SCHEMA gretl_input CASCADE");
        expect(processingSql(database, "SELECT to_regnamespace('gretl_input') IS NULL")).toBe("t");
      } else {
        removedAt = removeProcessingContainer(database);
      }

      reviewer = await browserUser(browser, reviewerUser);
      await reviewer.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
      await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();
      const failed = await waitDetail(reviewer.context.request, run, "FAILURE");
      expect(failed.stages).toContainEqual({name: "PostGIS-Verarbeitungsstand prüfen", status: "FAILURE"});
      expectNoPublication(failed);
      if (removedAt) {
        expectNoProcessingRecreation(database, removedAt);
      } else {
        expect(await consoleText(reviewer.context.request, failed))
          .toContain("Der für die Fortsetzung benötigte Processing-Zustand fehlt");
      }
      await expectProcessingCleanup(database);
    } finally {
      await starter?.context.close();
      await reviewer?.context.close();
      try {
        await stopRemainingRun(admin, run);
      } finally {
        await admin.dispose();
      }
    }
  });
}

test("Dateifreigabe läuft nach Verlust der nur zur Vorbereitung benötigten Datenbank weiter", async ({browser}) => {
  test.setTimeout(210_000);
  const admin = await apiUser(adminUser);
  const job = "review_file_processing_" + randomUUID().slice(0, 8);
  let starter, reviewer, run, sourceChange;
  try {
    sourceChange = fixtureCommit([
      `cp -R review ${job}`,
      `sed -i '/^profile:/a\\processingDatabase: true\\nvolumes: [reference]' ${job}/job.yaml`,
      `sed -i '/^steps:$/a\\  - name: PostGIS nur zur Vorbereitung verwenden\\n    task: prepareDatabase' ${job}/job.yaml`,
      `cat >> ${job}/build.gradle <<'GRETL_GRADLE'`,
      "",
      "apply from: '../database_processing/tasks.gradle'",
      "",
      "tasks.named('createState') {",
      "    doFirst { assert file('/gretl-volumes/reference/input.txt').isFile() }",
      "}",
      "GRETL_GRADLE",
    ]);
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, job);
    const pending = await waitDetail(starter.context.request, run, "REVIEW");
    expect(pending.stages).toContainEqual({name: "PostGIS nur zur Vorbereitung verwenden", status: "SUCCESS"});
    const database = expectProcessingState(run);
    await waitWithoutExecutor(admin, "gretl3");
    const removedAt = removeProcessingContainer(database);
    docker("network", "rm", database.network);
    expect(processingPresence(database)).toEqual({container: false, volume: true, network: false});

    reviewer = await browserUser(browser, reviewerUser);
    await reviewer.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();
    const completed = await waitDetail(reviewer.context.request, run, "SUCCESS");
    expect(completed).toMatchObject({number: run.number, revision: pending.revision});
    expect(await artifact(reviewer.context.request, completed, "result.txt.gz"))
      .toBe("Prüfstand: Zürich West\nFreigabe verbindlich.\n");
    expectNoProcessingRecreation(database, removedAt);
    await expectProcessingCleanup(database);
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        await admin.dispose();
      }
    }
  }
});

test("Parallele Processing-Läufe verwenden dieselben Schemanamen in getrennten Datenbanken", async ({browser}) => {
  test.setTimeout(300_000);
  const admin = await apiUser(adminUser);
  const otherJob = "review_db_parallel_" + randomUUID().slice(0, 8);
  let starter, reviewer, first, second, sourceChange;
  try {
    starter = await browserUser(browser, starterUser);
    first = await startJob(starter.page, processingJob);
    const firstPending = await waitDetail(starter.context.request, first, "REVIEW");
    const firstDatabase = expectProcessingState(first);
    await waitWithoutExecutor(admin, "gretl3");

    sourceChange = fixtureCommit([
      `cp -R ${processingJob} ${otherJob}`,
      "sed -i 's/2600000/2610000/g' database_processing/prepare.sql",
    ]);
    expect(sourceChange[0]).toBe(firstPending.revision);
    second = await startJob(starter.page, otherJob);
    const secondPending = await waitDetail(starter.context.request, second, "REVIEW");
    expect(secondPending.revision).toBe(sourceChange[1]);
    const secondDatabase = expectProcessingState(second, 2610000);
    expect(secondDatabase.id).not.toBe(firstDatabase.id);
    expect(secondDatabase.network).not.toBe(firstDatabase.network);
    expect(secondDatabase.volume).not.toBe(firstDatabase.volume);
    expect(expectProcessingState(first)).toEqual(firstDatabase);

    reviewer = await browserUser(browser, reviewerUser);
    await reviewer.page.goto(view("run", first), {waitUntil: "domcontentloaded"});
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();
    const firstResult = await waitDetail(reviewer.context.request, first, "SUCCESS");
    expect(await artifact(reviewer.context.request, firstResult, "result.txt.gz")).toContain("POINT(2600000 1200000)");
    await expectProcessingCleanup(firstDatabase);
    const stillWaiting = await detail(reviewer.context.request, second);
    expect(stillWaiting.status).toBe("REVIEW");
    expect(stillWaiting.approval.id).toBe(secondPending.approval.id);
    expect(expectProcessingState(second, 2610000)).toEqual(secondDatabase);

    await reviewer.page.goto(view("run", second), {waitUntil: "domcontentloaded"});
    await reviewer.page.getByRole("button", {name: "Freigeben", exact: true}).click();
    const secondResult = await waitDetail(reviewer.context.request, second, "SUCCESS");
    expect(await artifact(reviewer.context.request, secondResult, "result.txt.gz")).toContain("POINT(2610000 1200000)");
    await expectProcessingCleanup(secondDatabase);
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await Promise.all([stopRemainingRun(admin, first), stopRemainingRun(admin, second)]);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        await admin.dispose();
      }
    }
  }
});

for (const timeout of [false, true]) {
  test("Processing-Datenbank wird nach " + (timeout ? "Freigabefrist" : "Abbruch") + " entfernt", async ({browser}) => {
    test.setTimeout(210_000);
    const admin = await apiUser(adminUser);
    let starter, run, sourceChange;
    try {
      let job = processingJob;
      if (timeout) {
        job = "review_db_timeout_" + randomUUID().slice(0, 8);
        sourceChange = fixtureCommit([
          "cp -R " + processingJob + " " + job,
          "sed -i 's/timeoutSeconds: 480/timeoutSeconds: 15/' " + job + "/job.yaml",
        ]);
      }
      starter = await browserUser(browser, starterUser);
      run = await startJob(starter.page, job);
      await waitDetail(starter.context.request, run, "REVIEW");
      const database = expectProcessingState(run);

      if (!timeout) {
        await starter.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
        await starter.page.getByRole("button", {name: "Abbrechen", exact: true}).click();
      }
      const stopped = await waitDetail(admin, run, "ABORTED");
      expectNoPublication(stopped);
      const log = await consoleText(admin, stopped);
      if (timeout) {
        expect(log).toMatch(/Freigabefrist abgelaufen · \d{4}-\d{2}-\d{2}T/);
      } else {
        expectDecision(log, "Freigabe abgebrochen", starterUser);
      }
      await expectProcessingCleanup(database);
    } finally {
      await starter?.context.close();
      try {
        await stopRemainingRun(admin, run);
      } finally {
        try {
          if (sourceChange) restoreFixture(sourceChange);
        } finally {
          await admin.dispose();
        }
      }
    }
  });
}

test("Erneute Prüfung erzeugt eine neue Eingabe und schützt vor alten oder doppelten Entscheidungen", async ({browser}) => {
  test.setTimeout(225_000);
  const admin = await apiUser(adminUser);
  let starter, reviewer, run;
  try {
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, "review_repeat");
    reviewer = await browserUser(browser, reviewerUser);
    const first = await waitDetail(reviewer.context.request, run, "REVIEW");
    expect(first.approval).toMatchObject({repeat: true, canProceed: true});
    expect(await artifact(reviewer.context.request, first, "review.txt.gz")).toBe("Prüfrunde 1\n");
    const denied = await nativePost(starter.context.request, first.approval.proceedUrl, approve("Unbefugt"));
    expect(denied.status()).toBe(400);
    expect(denied.headers()["x-error"]).toContain(reviewerUser);

    await reviewer.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await reviewer.page.getByLabel("Kommentar").fill("Bitte erneut prüfen");
    await reviewer.page.getByRole("button", {name: "Erneut prüfen", exact: true}).click();
    const second = await waitDetail(reviewer.context.request, run, "REVIEW", first.approval.id);
    expect(second.approval.id).not.toBe(first.approval.id);
    expect(await artifact(reviewer.context.request, second, "review.txt.gz")).toBe("Prüfrunde 1\nPrüfrunde 2\n");
    const stale = await nativePost(reviewer.context.request, first.approval.proceedUrl, approve("Veraltet"));
    expect(stale.status()).toBe(404);
    expect((await detail(reviewer.context.request, run)).approval.id).toBe(second.approval.id);

    const asAdmin = await detail(admin, run);
    expect(asAdmin.approval.canProceed).toBe(true);
    const headers = await crumb(admin);
    const duplicate = await Promise.all([1, 2].map(() =>
      nativePost(admin, asAdmin.approval.proceedUrl, approve("Doppelklick"), headers)));
    expect(duplicate.map(response => response.status())).toContain(200);
    const replay = await nativePost(admin, asAdmin.approval.proceedUrl, approve("Veraltet"), headers);
    expect(replay.status()).toBe(404);
    const finished = await waitDetail(reviewer.context.request, run, "SUCCESS");
    expect(finished.number).toBe(run.number);
    expect(finished.stages.filter(stage => stage.name === "Prüfrunden publizieren")).toHaveLength(1);
    expect(await artifact(reviewer.context.request, finished, "result.txt.gz")).toBe("Prüfrunde 1\nPrüfrunde 2\n");
    const log = await consoleText(reviewer.context.request, finished);
    expectDecision(log, "Erneut prüfen", reviewerUser, "Bitte erneut prüfen");
    expectDecision(log, "Freigegeben", adminUser, "Doppelklick");
  } finally {
    await starter?.context.close();
    await reviewer?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      await admin.dispose();
    }
  }
});

test("Native Abbruchrechte und Ablauf einer kurzen Freigabefrist", async ({browser}) => {
  test.setTimeout(225_000);
  const admin = await apiUser(adminUser);
  const reader = await apiUser(readerUser);
  let starter, run, sourceChange;
  try {
    starter = await browserUser(browser, starterUser);
    run = await startJob(starter.page, "review");
    const pending = await waitDetail(starter.context.request, run, "REVIEW");
    expect(pending.approval).toMatchObject({canProceed: false, canAbort: true});
    expect((await detail(reader, run)).approval).toMatchObject({canProceed: false, canAbort: false});
    const denied = await nativePost(reader, pending.approval.abortUrl);
    expect(denied.status()).toBe(400);
    expect(denied.headers()["x-error"]).toContain("Job/Cancel");
    await starter.page.goto(view("run", run), {waitUntil: "domcontentloaded"});
    await starter.page.getByRole("button", {name: "Abbrechen", exact: true}).click();
    const cancelled = await waitDetail(admin, run, "ABORTED");
    expect(cancelled.artifacts.some(result => result.url.endsWith("/result.txt.gz"))).toBe(false);
    expectDecision(await consoleText(admin, cancelled), "Freigabe abgebrochen", starterUser);

    const fixture = "review_timeout_" + randomUUID().slice(0, 8);
    sourceChange = fixtureCommit([
      "cp -R review " + fixture,
      "sed -i 's/timeoutSeconds: 480/timeoutSeconds: 8/' " + fixture + "/job.yaml",
    ]);
    run = await startJob(starter.page, fixture);
    await waitDetail(starter.context.request, run, "REVIEW");
    const expired = await waitDetail(admin, run, "ABORTED");
    expect(expired.artifacts.some(result => result.url.endsWith("/result.txt.gz"))).toBe(false);
    expect(await consoleText(admin, expired)).toMatch(/Freigabefrist abgelaufen · \d{4}-\d{2}-\d{2}T/);
  } finally {
    await starter?.context.close();
    try {
      await stopRemainingRun(admin, run);
    } finally {
      try {
        if (sourceChange) restoreFixture(sourceChange);
      } finally {
        await reader.dispose();
        await admin.dispose();
      }
    }
  }
});
