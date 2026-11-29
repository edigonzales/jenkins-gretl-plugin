const {test, expect} = require("@playwright/test");
const {gunzipSync} = require("node:zlib");
const {execFileSync} = require("node:child_process");
const {randomUUID} = require("node:crypto");
const path = require("node:path");

const jenkins = new URL((process.env.GRETL_TEST_URL || "http://localhost:18080/jenkins").replace(/\/$/, "") + "/");
if (jenkins.protocol !== "http:" || !["localhost", "127.0.0.1", "[::1]"].includes(jenkins.hostname)) {
  throw new Error("Die Browserprüfung verwendet nur den lokalen Jenkins.");
}
const app = new URL("gretl/", jenkins);

async function signIn(page, user) {
  await page.goto(new URL("login", jenkins).href, {waitUntil: "domcontentloaded"});
  await page.locator("input[name='j_username']").fill(user);
  await page.locator("input[name='j_password']").fill(user);
  await page.locator("button[type='submit']").click();
  await expect(page).not.toHaveURL(/\/login(?:\?|$)/);
}

async function queuedRunUrl(page) {
  const queueId = new URL(page.url()).searchParams.get("queued");
  const queueURL = new URL('queue/item/' + queueId + '/api/json', jenkins);
  await expect.poll(async () => {
    const response = await page.request.get(queueURL.href);
    return response.ok() ? (await response.json()).executable?.url : "";
  }, {timeout: 20_000}).toBeTruthy();
  return (await (await page.request.get(queueURL.href)).json()).executable.url;
}

async function successfulRun(page) {
  const runURL = await queuedRunUrl(page);
  await expect.poll(async () => {
    const response = await page.request.get(runURL + "api/json");
    return (await response.json()).result;
  }, {timeout: 75_000}).toBe("SUCCESS");
  return runURL;
}

test("Jobkatalog, Start und Ausführungen unter einem Kontextpfad", async ({page}, testInfo) => {
  const assets = [];
  page.on("request", request => {
    if (request.url().includes("/plugin/jenkins-gretl/")) assets.push(request.url());
  });
  await signIn(page, "demo-starter");
  await page.goto(app.href, {waitUntil: "domcontentloaded"});
  await expect(page.getByRole("heading", {name: "Jobs", exact: true})).toBeVisible();
  const search = page.getByRole("searchbox", {name: "Job suchen"});
  await expect(search).toBeVisible();
  await expect(page.getByText("Textdatei mit GRETL 2 komprimieren")).toBeVisible();
  await expect(page.getByText("Textdatei im Feature-Branch komprimieren")).toHaveCount(0);
  await search.fill("keine solche Datei");
  await expect(page.getByText("Keine Jobs entsprechen der Suche.")).toBeVisible();
  await search.fill("");
  await search.focus();
  await page.keyboard.press("Tab");
  const focus = await page.locator(":focus").evaluate(node => ({
    outline: getComputedStyle(node).outlineStyle,
    inside: Boolean(node.closest(".gretl")),
  }));
  expect(focus).toEqual({outline: "solid", inside: true});

  await page.getByLabel("Branch", {exact: true}).selectOption("feature/branch-only");
  const job = page.getByRole("article").filter({hasText: "Textdatei im Feature-Branch komprimieren"});
  await expect(job).toBeVisible();
  await expect(job.getByRole("link", {name: "Job starten"})).toHaveCSS("background-color", "rgb(43, 92, 138)");
  await expect(page.getByRole("article").filter({hasText: "simple_gretl2"})).toContainText("nicht zugelassen");
  const deniedDb = page.getByRole("article").filter({hasText: "database_processing"});
  await expect(deniedDb).toContainText("processingDatabase");
  await expect(deniedDb.getByRole("link", {name: "Job starten"})).toHaveCount(0);
  await page.evaluate(async () => {
    await document.fonts.load('16px "GRETL Source Sans 3"');
    await document.fonts.load('13px "GRETL JetBrains Mono"');
  });
  for (const name of ["gretl.css", "gretl.js", "fonts/source-sans-3.woff2", "fonts/jetbrains-mono.woff2"]) {
    expect(assets).toContain(new URL("plugin/jenkins-gretl/" + name, jenkins).href);
  }
  await page.screenshot({path: testInfo.outputPath("jobs.png")});
  await job.getByRole("link", {name: "Job starten"}).click();
  await expect(page.getByRole("heading", {name: "Job starten", exact: true})).toBeVisible();
  await expect(page.getByText("Textdatei im Feature-Branch komprimieren")).toBeVisible();
  const compose = (...args) => execFileSync("docker", ["compose", ...args], {
    cwd: path.join(__dirname, ".."), stdio: "ignore",
  });
  compose("stop", "gretl3");
  let runURL, detail, number;
  try {
    await page.getByRole("button", {name: "Job starten"}).click();
    await expect(page).toHaveURL(/view=executions&queued=[0-9]+/);
    runURL = await queuedRunUrl(page);
    const ids = new URL(runURL).pathname.split("/").filter(Boolean).slice(-2);
    number = ids[1];
    detail = new URL(app);
    detail.search = new URLSearchParams({view: "run", item: ids[0], number}).toString();
    let logRequests = 0;
    await page.route("**/logText/progressiveText?*", route => {
      if (++logRequests === 1) return route.fulfill({status: 503, body: "temporarily unavailable"});
      return route.continue();
    });
    await page.addInitScript(() => {
      const nativeFetch = window.fetch.bind(window);
      const responses = [];
      window.gretlTestLogResponses = responses;
      let interrupted = false;
      window.fetch = async (...args) => {
        const response = await nativeFetch(...args);
        if (!response.ok || !response.body || !response.url) return response;
        const url = new URL(response.url);
        if (!url.pathname.endsWith("/logText/progressiveText")) return response;
        const entry = {start: Number(url.searchParams.get("start")), end: Number(response.headers.get("X-Text-Size"))};
        responses.push(entry);
        if (interrupted || entry.end <= entry.start) return response;

        const getReader = response.body.getReader.bind(response.body);
        response.body.getReader = () => {
          const reader = getReader();
          const read = reader.read.bind(reader);
          reader.read = async () => {
            if (entry.bytes) {
              interrupted = true;
              entry.interrupted = true;
              void reader.cancel().catch(() => {});
              throw new TypeError("Synthetischer Abbruch nach einem nativen Log-Teilchunk");
            }
            const chunk = await read();
            if (chunk.done || chunk.value.length < 2) return chunk;
            const prefix = chunk.value.slice(0, Math.floor(chunk.value.length / 2));
            entry.bytes = prefix.length;
            return {value: prefix, done: false};
          };
          return reader;
        };
        return response;
      };
    });
    await page.goto(detail.href, {waitUntil: "domcontentloaded"});
    await expect(page.getByRole("heading", {name: "Textdatei im Feature-Branch komprimieren #" + number})).toBeVisible();
    await expect(page.locator(".gretl-run-summary .gretl-status")).toHaveText("Wartet", {timeout: 15_000});
  } finally {
    compose("start", "gretl3");
  }
  const state = page.locator(".gretl-run-summary .gretl-status");
  await expect(state).toHaveText("Läuft", {timeout: 25_000});
  await expect(state).toHaveText("Erfolgreich", {timeout: 75_000});
  await expect(page.getByRole("heading", {name: "Ablauf", exact: true})).toBeVisible();
  await expect(page.getByRole("heading", {name: "Ergebnisse", exact: true})).toBeVisible();
  await expect(page.getByRole("link", {name: /result\.txt\.gz/})).toBeVisible();
  await expect.poll(() => page.evaluate(() => window.gretlTestLogResponses.some((entry, index, responses) =>
    entry.interrupted && entry.bytes > 0 && entry.end > entry.start && responses[index + 1]?.start === entry.start
  )), {timeout: 15_000}).toBe(true);
  const completeLog = await page.request.get(runURL + "consoleText");
  expect(completeLog.ok()).toBe(true);
  const consoleText = (await completeLog.text()).replace(/\r\n/g, "\n");
  expect(consoleText).toContain("BUILD SUCCESSFUL");
  expect(consoleText).toContain("Finished: SUCCESS");
  await expect.poll(() => page.getByLabel("Logausgabe").textContent(), {timeout: 15_000}).toBe(consoleText);
  await page.getByRole("searchbox", {name: "Suche im geladenen Log"}).fill("BUILD SUCCESSFUL");
  await expect(page.locator(".gretl-log mark")).toHaveText("BUILD SUCCESSFUL");
  await expect(page.getByRole("link", {name: "Vollständiges Log herunterladen"})).toHaveAttribute("href", runURL + "consoleText");
  await page.getByText("Technische Details", {exact: true}).click();
  await expect(page.getByText("Git-Commit", {exact: true})).toBeVisible();
  await page.screenshot({path: testInfo.outputPath("laufdetail.png")});
  await page.getByRole("link", {name: "Ausführungen"}).click();
  await expect(page.getByRole("heading", {name: "Ausführungen", exact: true})).toBeVisible();
  await expect(page.getByRole("link", {name: "Ausführungen"})).toHaveAttribute("aria-current", "page");
  const row = page.getByRole("row").filter({has: page.locator('a[href="' + detail.href + '"]')});
  await expect(row).toContainText("Erfolgreich");
  await expect(row).toContainText("Manuell");
  await page.screenshot({path: testInfo.outputPath("ausfuehrungen.png")});

});

test("Rechte, schmale Ansicht, Textvergrösserung und CSS-Grenze", async ({page}, testInfo) => {
  await signIn(page, "demo-reader");
  await page.goto(app.href, {waitUntil: "domcontentloaded"});
  await expect(page.getByText("Textdatei mit GRETL 2 komprimieren")).toBeVisible();
  await expect(page.getByRole("link", {name: "Job starten"})).toHaveCount(0);
  await page.setViewportSize({width: 480, height: 820});
  await page.evaluate(() => { document.documentElement.style.fontSize = "200%"; });
  expect(await page.locator(".gretl").evaluate(node => node.scrollWidth <= node.clientWidth)).toBe(true);
  await expect(page.getByLabel("Job suchen")).toBeVisible();
  await page.screenshot({path: testInfo.outputPath("jobs-textvergroessert.png")});
  await page.goto(jenkins.href, {waitUntil: "domcontentloaded"});
  await expect(page.locator('link[href*="/plugin/jenkins-gretl/gretl.css"]')).toHaveCount(0);
  expect(await page.evaluate(() => getComputedStyle(document.body).getPropertyValue("--dw-action-bg"))).toBe("");
});

test("Aktualisieren erkennt neue Branches und hält die Auswahl nach einer Löschung bedienbar", async ({page}) => {
  const branch = "adhoc/" + randomUUID().slice(0, 8);
  const ref = "refs/heads/" + branch;
  const fixture = (...args) => execFileSync("docker", ["compose", "exec", "-T", "git-fixture", "git",
    "--git-dir=/srv/gretljobs.git", ...args], {cwd: path.join(__dirname, ".."), encoding: "utf8"});
  await signIn(page, "demo-limited");
  await page.goto(app.href, {waitUntil: "domcontentloaded"});
  const choices = page.getByLabel("Branch", {exact: true});
  await expect(choices).toHaveValue("main");
  await expect(choices.locator(`option[value="${branch}"]`)).toHaveCount(0);
  fixture("update-ref", ref, "refs/heads/feature/branch-only", "0".repeat(40));
  try {
    await page.getByRole("link", {name: "Aktualisieren"}).click();
    await expect(choices.locator(`option[value="${branch}"]`)).toHaveCount(1);
    await choices.selectOption(branch);
    await expect(choices).toHaveValue(branch);
    await expect(page.getByText("Für diesen Branch sind keine Jobs sichtbar.")).toBeVisible();
    fixture("update-ref", "-d", ref);
    await page.getByRole("link", {name: "Aktualisieren"}).click();
    await expect(page.getByText("Dieser GRETL-Branch ist nicht freigegeben oder nicht verfügbar.")).toBeVisible();
    await expect(choices.locator(`option[value="${branch}"]`)).toHaveCount(0);
  } finally {
    fixture("update-ref", "-d", ref);
  }
  await page.getByLabel("Branch", {exact: true}).selectOption("feature/branch-only");
  await expect(page.getByText("Für diesen Branch sind keine Jobs sichtbar.")).toBeVisible();
  await expect(page.getByText("Textdatei im Feature-Branch komprimieren")).toHaveCount(0);
  await page.getByRole("link", {name: "Ausführungen"}).click();
  await expect(page.getByText("Es sind keine Ausführungen sichtbar.")).toBeVisible();
  const response = await page.request.get(new URL("runs", app).href);
  expect(response.ok()).toBe(true);
  expect((await response.json()).data.runs).toEqual([]);
});

test("Dynamische Eingaben und Dateifehler im Startformular", async ({page}, testInfo) => {
  await signIn(page, "demo-starter");
  await page.goto(new URL("?view=start&branch=main&job=parameters", app).href, {waitUntil: "domcontentloaded"});
  await expect(page.getByLabel("Titel", {exact: true})).toHaveAttribute("required", "");
  await expect(page.getByLabel("Bemerkungen (optional)", {exact: true})).toHaveValue("Erste Zeile");
  await expect(page.getByLabel("Anzahl (optional)", {exact: true})).toHaveValue("3");
  await expect(page.getByLabel("Bestätigt", {exact: true})).toHaveValue("false");
  await expect(page.getByLabel("Kategorie", {exact: true})).toHaveValue("Fläche West");
  await page.screenshot({path: testInfo.outputPath("parameterformular.png")});

  await page.goto(new URL("?view=start&branch=main&job=file_upload", app).href, {waitUntil: "domcontentloaded"});
  const file = page.getByLabel("Textdatei", {exact: true});
  await expect(file).toHaveAttribute("accept", ".txt");
  await file.setInputFiles({name: "Zu gross.txt", mimeType: "text/plain", buffer: Buffer.alloc(4097, "a")});
  await page.getByRole("button", {name: "Job starten"}).click();
  await expect(file).toHaveAttribute("aria-invalid", "true");
  await expect(page.getByText("Die Datei ist leer oder überschreitet das Grössenlimit.")).toBeVisible();
  const name = 'Geodaten "üben" %22.txt';
  const remarks = "Erste Zeile\nZweite Zeile";
  await page.getByLabel("Bemerkungen (optional)", {exact: true}).fill(remarks);
  await file.setInputFiles({name, mimeType: "text/plain", buffer: Buffer.from("Übung\n")});
  await page.getByRole("button", {name: "Job starten"}).click();
  await expect(page).toHaveURL(/view=executions&queued=[0-9]+/);
  const url = await successfulRun(page);
  const artifact = await page.request.get(url + "artifact/file_upload/build/result.txt.gz");
  expect(artifact.ok()).toBe(true);
  expect(JSON.parse(gunzipSync(await artifact.body()).toString())).toEqual({
    name, remarks, content: "Übung\n", path: "build/in/attachment.txt",
  });
});
