"use strict";

const gretl = document.querySelector(".gretl");
const content = gretl.querySelector("[data-content]");
const feedback = gretl.querySelector("[data-feedback]");
const root = new URL(gretl.dataset.root, window.location.href);
const plugin = new URL("gretl/", root);
const pageParameters = new URLSearchParams(window.location.search);

function element(tag, text = "", className = "") {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function link(text, href, className = "") {
  const node = element("a", text, className);
  node.href = href;
  return node;
}

function announce(text, error = false) {
  feedback.textContent = text;
  feedback.classList.toggle("gretl-error", error);
}

function viewURL(view, details = {}) {
  const url = new URL(plugin);
  if (view !== "jobs") url.searchParams.set("view", view);
  Object.entries(details).forEach(([name, value]) => url.searchParams.set(name, value));
  return url;
}

async function read(url, options) {
  const response = await fetch(url, options);
  if (!response.ok) {
    if (response.status === 404 && response.headers.get("content-type")?.startsWith("application/json")) {
      const {message, data} = await response.json();
      throw Object.assign(new Error(message || "Die Anfrage an Jenkins ist fehlgeschlagen."),
        {status: response.status, data});
    }
    const body = await response.text();
    const title = new DOMParser().parseFromString(body, "text/html").querySelector("title")?.textContent;
    const plain = response.status === 400 && response.headers.get("content-type")?.startsWith("text/plain");
    const message = plain ? body.trim().slice(0, 1000) : title?.replace(/ - Jenkins$/, "").trim();
    throw Object.assign(new Error(message || "Die Anfrage an Jenkins ist fehlgeschlagen."),
      {status: response.status});
  }
  return response.json();
}

let nextFieldId = 0;

function retryable(error) {
  return error instanceof TypeError || error.status >= 500 || error.status === 429;
}

function field(title, control, className = "") {
  const row = element("div", "", `gretl-field ${className}`);
  const label = element("label", title);
  control.id ||= `gretl-field-${++nextFieldId}`;
  label.htmlFor = control.id;
  row.append(label, control);
  return row;
}

function select(options, current) {
  const control = element("select");
  for (const [value, label] of options) {
    const option = element("option", label);
    option.value = value;
    option.selected = value === current;
    control.append(option);
  }
  return control;
}

function metadata(items) {
  const list = element("dl", "", "gretl-metadata");
  for (const [name, value] of items) {
    list.append(element("dt", name), element("dd", value));
  }
  return list;
}

async function showJobs() {
  const branch = pageParameters.get("branch") || "";
  const url = new URL("catalog", plugin);
  if (branch) url.searchParams.set("branch", branch);
  const toolbar = element("div", "", "gretl-toolbar");
  const refresh = link("Aktualisieren", window.location.href, "gretl-button gretl-secondary");
  toolbar.append(refresh);
  content.replaceChildren(toolbar);

  function showBranches(branches, selected) {
    if (!branches.length || (selected && branches.length === 1)) return;
    const options = branches.map(name => [name, name]);
    if (!selected) options.unshift(["", "Branch auswählen"]);
    const choices = select(options, selected || "");
    if (!selected) choices.options[0].disabled = true;
    choices.addEventListener("change", () => window.location.assign(viewURL("jobs", {branch: choices.value})));
    toolbar.prepend(field("Branch", choices));
  }

  let data;
  try {
    ({data} = await read(url));
  } catch (error) {
    if (Array.isArray(error.data?.branches)) {
      showBranches(error.data.branches);
      refresh.href = viewURL("jobs");
    }
    throw error;
  }
  showBranches(data.branches, data.branch);

  const search = element("input");
  search.type = "search";
  toolbar.append(field("Job suchen", search, "gretl-search"));
  const tags = [...new Set(data.jobs.flatMap(job => job.tags || []))].sort();
  const filter = select([["", "Alle Bereiche"], ...tags.map(tag => [tag, tag])], "");
  if (tags.length) toolbar.append(field("Bereich", filter));

  refresh.href = viewURL("jobs", {branch: data.branch});
  toolbar.append(refresh);
  const list = element("div");
  content.append(list);

  function render() {
    const needle = search.value.trim().toLocaleLowerCase("de-CH");
    const jobs = data.jobs.filter(job => {
      const text = [job.name, job.description, job.path, ...(job.tags || [])].join(" ").toLocaleLowerCase("de-CH");
      return text.includes(needle) && (!filter.value || job.tags?.includes(filter.value));
    });
    list.replaceChildren(...jobs.map(job => jobRow(job, data.branch)));
    if (jobs.length === 0) {
      list.append(element("p", data.jobs.length ? "Keine Jobs entsprechen der Suche." : "Für diesen Branch sind keine Jobs sichtbar."));
    }
  }

  search.addEventListener("input", render);
  filter.addEventListener("change", render);
  announce("");
  render();
}

function jobRow(job, branch) {
  const row = element("article", "", "gretl-job");
  const details = element("div");
  details.append(element("h2", job.name || job.path));
  if (job.error) {
    details.append(element("p", job.error, "gretl-error"));
  } else {
    details.append(element("p", job.description));
    if (job.tags?.length) details.append(metadata([["Bereich", job.tags.join(", ")]]));
  }
  row.append(details);
  if (job.canBuild) {
    row.append(link("Job starten", viewURL("start", {branch, job: job.path}), "gretl-button"));
  }
  return row;
}

const statusNames = {
  RUNNING: "Läuft",
  QUEUED: "Wartet",
  REVIEW: "Freigabe erforderlich",
  SUCCESS: "Erfolgreich",
  FAILURE: "Fehlgeschlagen",
  ABORTED: "Abgebrochen",
  UNSTABLE: "Mit Warnungen",
  NOT_BUILT: "Übersprungen",
};

function statusLabel(status) {
  return element("span", statusNames[status] || status, `gretl-status gretl-${status.toLowerCase()}`);
}

function cancelAction(path, label) {
  const button = element("button", label, "gretl-button gretl-danger");
  button.type = "button";
  button.addEventListener("click", async () => {
    button.disabled = true;
    try {
      const crumb = await read(new URL("crumbIssuer/api/json", root));
      const response = await fetch(new URL(path, root), {
        method: "POST",
        headers: {[crumb.crumbRequestField]: crumb.crumb},
      });
      if (!response.ok) throw new Error("Jenkins hat den Abbruch abgelehnt.");
      announce("Abbruch angefordert.");
      window.setTimeout(() => window.location.reload(), 500);
    } catch (error) {
      announce(error.message, true);
      button.disabled = false;
    }
  });
  return button;
}

async function showExecutions() {
  const onlyReview = pageParameters.get("review") === "true";
  const endpoint = new URL("runs", plugin);
  if (onlyReview) endpoint.searchParams.set("review", "true");
  const {data} = await read(endpoint);
  const queued = /^[0-9]+$/.test(pageParameters.get("queued") || "");
  if (queued) {
    announce("Job wurde eingereiht.");
  } else if (data.runs.length === 0) {
    announce(onlyReview ? "Es warten keine sichtbaren Ausführungen auf eine Freigabe." : "Es sind keine Ausführungen sichtbar.");
  } else {
    announce(data.limited ? "Die neuesten 50 Ausführungen werden angezeigt." : "");
  }
  const toolbar = element("div", "", "gretl-toolbar");
  const filter = link(onlyReview ? "Alle Ausführungen" : "Freigabe erforderlich",
    viewURL("executions", onlyReview ? {} : {review: "true"}), "gretl-button gretl-secondary");
  toolbar.append(filter, link("Aktualisieren", viewURL("executions", onlyReview ? {review: "true"} : {}),
    "gretl-button gretl-secondary"));
  content.replaceChildren(toolbar);
  if (data.runs.length === 0) return;
  const scroll = element("div", "", "gretl-scroll");
  scroll.tabIndex = 0;
  scroll.setAttribute("aria-label", "Ausführungstabelle");
  const table = element("table", "", "gretl-table");
  const headings = table.createTHead().insertRow();
  for (const name of ["Job", "Lauf", "Start", "Auslöser", "Status", "Details"]) {
    const heading = element("th", name);
    heading.scope = "col";
    headings.append(heading);
  }
  const body = table.createTBody();
  const date = new Intl.DateTimeFormat("de-CH", {dateStyle: "short", timeStyle: "short"});
  for (const run of data.runs) {
    const row = body.insertRow();
    row.insertCell().append(element("strong", run.name), metadata([["Branch", run.branch]]));
    row.insertCell().textContent = run.number === undefined ? "–" : `#${run.number}`;
    const time = element("time", date.format(run.start));
    time.dateTime = new Date(run.start).toISOString();
    row.insertCell().append(time);
    row.insertCell().textContent = run.trigger;
    const state = row.insertCell();
    state.append(statusLabel(run.status));
    if (run.status === "QUEUED" && run.queueReason) {
      state.append(element("p", run.queueReason, "gretl-hint"));
    }
    const action = row.insertCell();
    if (run.number !== undefined) {
      action.append(link("Lauf öffnen", viewURL("run", {item: run.item, number: run.number})));
    } else if (run.canCancel && run.cancelUrl) {
      action.append(cancelAction(run.cancelUrl, "Abbrechen"));
    }
  }
  scroll.append(table);
  content.append(scroll);
}

function parameterField(parameter) {
  let control;
  const defaultValue = String(parameter.default ?? "");
  if (parameter.type === "choice") {
    control = select([["", "Bitte wählen"], ...parameter.choices.map(choice => [choice, choice])], defaultValue);
  } else if (parameter.type === "boolean") {
    control = select([["", "Bitte wählen"], ["true", "Ja"], ["false", "Nein"]], defaultValue);
  } else if (parameter.type === "multiline") {
    control = element("textarea");
    control.rows = 4;
    control.value = defaultValue;
  } else {
    control = element("input");
    if (parameter.type === "integer") {
      control.type = "number";
      control.step = "1";
      if (parameter.min !== undefined) control.min = parameter.min;
      if (parameter.max !== undefined) control.max = parameter.max;
    }
    if (parameter.type === "file") {
      control.type = "file";
      control.accept = parameter.extensions.map(extension => "." + extension).join(",");
    } else {
      control.value = defaultValue;
    }
  }
  control.required = parameter.required === true;
  if (parameter.minLength !== undefined) control.minLength = parameter.minLength;
  if (parameter.maxLength !== undefined) control.maxLength = parameter.maxLength;
  const row = field(parameter.label + (parameter.required ? "" : " (optional)"), control);
  const message = element("p", "", "gretl-error");
  message.id = control.id + "-error";
  message.hidden = true;
  const descriptions = [message.id];
  if (parameter.description) {
    const description = element("p", parameter.description, "gretl-hint");
    description.id = control.id + "-hint";
    row.append(description);
    descriptions.unshift(description.id);
  }
  row.append(message);
  control.setAttribute("aria-describedby", descriptions.join(" "));
  return {row, control, message};
}

async function showStart() {
  const query = new URL("form", plugin);
  for (const name of ["branch", "job"]) {
    if (pageParameters.has(name)) query.searchParams.set(name, pageParameters.get(name));
  }
  const {data} = await read(query);
  const detail = element("div", "", "gretl-start");
  detail.append(element("h2", data.definition.name), element("p", data.definition.description),
    metadata([["Branch", data.branch], ["Revision", data.revision.slice(0, 12)]]));
  const form = element("form");
  const parameters = data.definition.parameters || [];
  const fields = new Map();
  for (const parameter of parameters) {
    const entry = parameterField(parameter);
    fields.set(parameter.id, entry);
    form.append(entry.row);
  }
  const actions = element("div", "", "gretl-actions");
  const submit = element("button", "Job starten", "gretl-button");
  submit.type = "submit";
  const back = link("Zurück zu Jobs", viewURL("jobs", {branch: data.branch}), "gretl-button gretl-secondary");
  actions.append(submit, back);
  form.append(actions);
  detail.append(form);
  content.replaceChildren(detail);
  announce("");
  form.addEventListener("submit", async event => {
    event.preventDefault();
    if (submit.disabled) return;
    submit.disabled = true;
    for (const {control, message} of fields.values()) {
      control.removeAttribute("aria-invalid");
      message.hidden = true;
    }
    const values = Object.create(null);
    const originalNames = Object.create(null);
    const hasUpload = parameters.some(parameter => parameter.type === "file");
    const body = hasUpload ? new FormData() : new URLSearchParams();
    for (const [id, {control}] of fields) {
      if (control.type === "file") {
        const file = control.files[0];
        if (file) {
          originalNames[id] = file.name;
          body.append(id, file, "upload.bin");
        }
      } else {
        values[id] = control.value;
      }
    }
    body.set("token", data.token);
    if (hasUpload) {
      body.set("payload", JSON.stringify({values, originalNames}));
    } else {
      Object.entries(values).forEach(([id, value]) => body.set(id, value));
    }
    announce(hasUpload ? "Datei wird übertragen …" : "Job wird eingereiht …");
    try {
      const crumb = await read(new URL("crumbIssuer/api/json", root));
      const result = await read(new URL("start", plugin), {
        method: "POST",
        headers: {[crumb.crumbRequestField]: crumb.crumb},
        body,
      });
      window.location.assign(viewURL("executions", {queued: result.data.queueId}));
    } catch (error) {
      const id = error.message.match(/parameters\.([A-Za-z_][A-Za-z0-9_]*)/)?.[1];
      const invalid = fields.get(id);
      if (invalid) {
        invalid.message.textContent = error.message.split(" · ").at(-1);
        invalid.message.hidden = false;
        invalid.control.setAttribute("aria-invalid", "true");
        invalid.control.focus();
        announce("Prüfe die Eingabe im markierten Feld.", true);
      } else {
        announce(error.message, true);
      }
      submit.disabled = false;
    }
  });
}

function runSection(title, child) {
  const section = element("section", "", "gretl-run-section");
  section.append(element("h2", title), child);
  return section;
}

function stepList(stages) {
  if (!stages.length) return element("p", "Die Verarbeitung hat noch keinen Schritt erreicht.");
  const list = element("ol", "", "gretl-flow");
  for (const stage of stages) {
    const item = element("li");
    item.append(element("span", stage.name), statusLabel(stage.status));
    list.append(item);
  }
  return list;
}

function reviewForm(approval) {
  const box = element("div", "", "gretl-review-form");
  box.append(element("p", approval.message));
  const fields = [["Freigabeberechtigte", approval.submitters.split(",").join(", ")]];
  if (approval.timeoutSeconds) {
    const seconds = approval.timeoutSeconds;
    const minutes = seconds % 60 === 0;
    const duration = new Intl.NumberFormat("de-CH", {style: "unit", unit: minutes ? "minute" : "second", unitDisplay: "long"});
    fields.push(["Frist je Prüfrunde", duration.format(minutes ? seconds / 60 : seconds)]);
  }
  box.append(metadata(fields));
  if (!approval.canAbort && !approval.canProceed) {
    box.append(element("p", "Du kannst diesen Lauf ansehen. Die Entscheidung liegt bei den Freigabeberechtigten."));
    return box;
  }
  const actions = element("div", "", "gretl-actions");
  const comment = element("input");
  comment.type = "text";
  comment.id = `comment-${approval.id}`;
  if (approval.canProceed && approval.comment) box.append(field("Kommentar", comment));
  function action(label, decision, style = "") {
    const button = element("button", label, `gretl-button ${style}`);
    button.type = "button";
    button.addEventListener("click", async () => {
      const buttons = actions.querySelectorAll("button");
      buttons.forEach(control => { control.disabled = true; });
      try {
        const crumb = await read(new URL("crumbIssuer/api/json", root));
        const abort = decision === "abort";
        const parameters = [];
        if (!abort && approval.repeat) parameters.push({name: "gretlDecision", value: decision});
        if (!abort && approval.comment) parameters.push({name: "gretlComment", value: comment.value});
        const body = parameters.length ? new URLSearchParams({json: JSON.stringify({parameter: parameters})}) : undefined;
        const response = await fetch(new URL(abort ? approval.abortUrl : approval.proceedUrl, root), {
          method: "POST", headers: {[crumb.crumbRequestField]: crumb.crumb}, body,
        });
        if (!response.ok) throw new Error("Jenkins hat die Entscheidung abgelehnt. Prüfe den aktuellen Laufstatus.");
        announce("Jenkins hat die Entscheidung entgegengenommen.");
      } catch (error) {
        announce(error.message, true);
        buttons.forEach(control => { control.disabled = false; });
      }
    });
    actions.append(button);
  }
  if (approval.canProceed) {
    action("Freigeben", "approve");
    if (approval.repeat) action("Erneut prüfen", "repeat", "gretl-secondary");
  }
  if (approval.canAbort) action("Abbrechen", "abort", "gretl-danger");
  box.append(actions);
  return box;
}

function runOverview(data) {
  const overview = element("div", "", "gretl-run");
  const summary = element("div", "", "gretl-run-summary");
  const state = element("div");
  state.append(statusLabel(data.status),
    metadata([["Branch", data.branch], ["Auslöser", data.trigger],
      ["Start", new Intl.DateTimeFormat("de-CH", {dateStyle: "short", timeStyle: "short"}).format(data.start)]]));
  if (data.queueReason) state.append(element("p", data.queueReason));
  if (data.status === "FAILURE") state.append(element("p", "Die Ursache findest du im Log."));
  summary.append(state);
  if (data.canCancel && data.cancelUrl) summary.append(cancelAction(data.cancelUrl, "Lauf abbrechen"));
  overview.append(summary, runSection("Ablauf", stepList(data.stages)));

  const files = element("ul", "", "gretl-files");
  for (const artifact of data.artifacts) {
    const item = element("li");
    const download = link(artifact.name, new URL(artifact.url, root));
    download.download = "";
    item.append(download);
    files.append(item);
  }
  overview.append(runSection("Ergebnisse", files.children.length
    ? files : element("p", "Es sind keine Ergebnisdateien verfügbar.")));
  if (data.approval) overview.append(runSection("Freigabe", reviewForm(data.approval)));
  if (data.upstream) {
    overview.append(runSection("Vorgängerlauf",
      link(`Lauf #${data.upstream.number} öffnen`, viewURL("run", {
        item: data.upstream.item, number: data.upstream.number,
      }))));
  }
  if (data.followups?.length) {
    const list = element("ul", "", "gretl-files");
    for (const followup of data.followups) {
      const row = element("li");
      if (followup.number !== undefined) {
        row.append(link(`${followup.job} #${followup.number}`,
          viewURL("run", {item: followup.item, number: followup.number})));
      } else {
        row.append(element("strong", followup.job));
        if (followup.queueUrl) {
          row.append(" ", link("Ausführungen öffnen", viewURL("executions", {queued: followup.queueId})));
        }
      }
      row.append(element("p", followup.message, "gretl-hint"));
      list.append(row);
    }
    overview.append(runSection("Folgeläufe", list));
  }
  if (data.parameters.length) {
    const values = metadata(data.parameters.map(parameter => [parameter.label, parameter.value]));
    values.classList.add("gretl-values");
    overview.append(runSection("Parameter", values));
  }
  return overview;
}

function technicalDetails(data) {
  const technical = element("details", "", "gretl-run-section");
  const values = metadata([["Git-Commit", data.revision], ["GRETL-Image", data.image],
    ["Plugin-Version", data.pluginVersion], ["Jenkins-Item", data.item]]);
  values.classList.add("gretl-values");
  technical.append(element("summary", "Technische Details"), values,
    link("Nativer Jenkins-Lauf", new URL(data.url, root)));
  return technical;
}

function logViewer(data) {
  const maxText = 100_000;
  const toolbar = element("div", "", "gretl-toolbar");
  const search = element("input");
  search.type = "search";
  toolbar.append(field("Suche im geladenen Log", search, "gretl-search"));
  const download = link("Vollständiges Log herunterladen", new URL(data.downloadUrl, root),
    "gretl-button gretl-secondary");
  download.download = `gretl-${data.number}.log`;
  toolbar.append(download);
  const box = element("div");
  const notice = element("p", "Log wird geladen …", "gretl-hint");
  notice.setAttribute("role", "status");
  const pre = element("pre", "", "gretl-log");
  pre.tabIndex = 0;
  pre.setAttribute("aria-label", "Logausgabe");
  box.append(toolbar, notice, pre);
  let cursor = 0;
  let text = "";
  let partialLine = "";
  let clipped = false;

  function paint() {
    const needle = search.value;
    const clippedNote = clipped ? " Letzte 100 000 Zeichen geladen." : "";
    if (!needle) {
      pre.textContent = text;
      notice.textContent = (text ? "" : "Es sind keine Logzeilen sichtbar.") + clippedNote;
      return;
    }
    const fragment = document.createDocumentFragment();
    let rendered = 0;
    let matches = 0;
    for (let index = text.indexOf(needle); index >= 0 && matches < 500; index = text.indexOf(needle, rendered)) {
      fragment.append(document.createTextNode(text.slice(rendered, index)), element("mark", needle));
      matches++;
      rendered = index + needle.length;
    }
    fragment.append(document.createTextNode(text.slice(rendered)));
    pre.replaceChildren(fragment);
    notice.textContent = (matches >= 500 ? "Mindestens 500 Treffer." : `${matches} Treffer.`) + clippedNote;
    pre.querySelector("mark")?.scrollIntoView({block: "nearest"});
  }

  async function update() {
    const endpoint = new URL(data.logUrl, root);
    endpoint.searchParams.set("start", String(cursor));
    const response = await fetch(endpoint);
    if (!response.ok || !response.headers.get("Content-Type")?.startsWith("text/plain")) {
      throw Object.assign(new Error("Das Log konnte nicht geladen werden."), {status: response.status});
    }
    const more = response.headers.get("X-More-Data") === "true";
    const position = response.headers.get("X-Text-Size");
    const nextCursor = position !== null && /^\d+$/.test(position) ? Number(position) : null;
    if (nextCursor === null && more) {
      throw new Error("Jenkins hat keine Logposition geliefert.");
    }
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let received = text;
    let trailing = partialLine;
    let truncated = clipped;
    let next;
    do {
      next = await reader.read();
      const raw = trailing + decoder.decode(next.value, {stream: !next.done});
      const end = next.done && !more ? raw.length : raw.lastIndexOf("\n") + 1;
      const chunk = raw.slice(0, end)
        .replace(/\x1b\[8mha:\/\/\/\/[A-Za-z0-9+/=]+\x1b\[0m/g, "")
        .replace(/\r\n/g, "\n");
      trailing = raw.slice(end).slice(-maxText);
      if (received.length + chunk.length > maxText || raw.length - end > maxText) truncated = true;
      received = (received + chunk).slice(-maxText);
    } while (!next.done);
    cursor = nextCursor ?? cursor;
    text = received;
    partialLine = trailing;
    clipped = truncated;
    notice.classList.remove("gretl-error");
    paint();
    if (more) window.setTimeout(poll, 1000);
  }

  function poll() {
    update().catch(error => {
      notice.textContent = error.message;
      notice.classList.add("gretl-error");
      if (retryable(error)) window.setTimeout(poll, 3000);
    });
  }

  search.addEventListener("input", paint);
  poll();
  return runSection("Log", box);
}

async function showRun() {
  const endpoint = new URL("run", plugin);
  for (const key of ["item", "number"]) endpoint.searchParams.set(key, pageParameters.get(key) || "");
  const {data} = await read(endpoint);
  const overview = document.createElement("div");
  overview.append(runOverview(data));
  document.getElementById("gretl-title").textContent = `${data.name} #${data.number}`;
  content.replaceChildren(overview, logViewer(data), technicalDetails(data));
  announce("");
  const active = run => ["RUNNING", "QUEUED", "REVIEW"].includes(run.status) || run.followupsPending;
  let displayed = JSON.stringify(data);
  let refreshError = null;

  async function refresh() {
    try {
      const {data: updated} = await read(endpoint);
      if (refreshError !== null && feedback.textContent === refreshError) announce("");
      refreshError = null;
      const next = JSON.stringify(updated);
      if (next !== displayed) {
        overview.replaceChildren(runOverview(updated));
        displayed = next;
      }
      if (active(updated)) window.setTimeout(refresh, 2000);
    } catch (error) {
      refreshError = error.message;
      announce(error.message, true);
      if (retryable(error)) window.setTimeout(refresh, 3000);
    }
  }

  if (active(data)) window.setTimeout(refresh, 2000);
}

const views = {jobs: showJobs, executions: showExecutions, start: showStart, run: showRun};
views[gretl.dataset.view]().catch(error => announce(error.message, true));
