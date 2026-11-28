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
    const body = await response.text();
    const title = new DOMParser().parseFromString(body, "text/html").querySelector("title")?.textContent;
    const plain = response.status === 400 && response.headers.get("content-type")?.startsWith("text/plain");
    const message = plain ? body.trim().slice(0, 1000) : title?.replace(/ - Jenkins$/, "").trim();
    throw new Error(message || "Die Anfrage an Jenkins ist fehlgeschlagen.");
  }
  return response.json();
}

let nextFieldId = 0;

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
  const picker = gretl.querySelector("[data-branch-picker]");
  const choices = picker?.querySelector("[data-branch]");
  if (choices) {
    if (branch && [...choices.options].some(option => option.value === branch)) choices.value = branch;
    choices.addEventListener("change", () => window.location.assign(viewURL("jobs", {branch: choices.value})));
  }
  const {data} = await read(url);
  const toolbar = element("div", "", "gretl-toolbar");
  if (picker) {
    toolbar.append(picker.firstElementChild);
    picker.remove();
  }

  const search = element("input");
  search.type = "search";
  toolbar.append(field("Job suchen", search, "gretl-search"));
  const tags = [...new Set(data.jobs.flatMap(job => job.tags || []))].sort();
  const filter = select([["", "Alle Bereiche"], ...tags.map(tag => [tag, tag])], "");
  if (tags.length) toolbar.append(field("Bereich", filter));

  const refresh = link("Aktualisieren", viewURL("jobs", data.branches.length > 1 ? {branch: data.branch} : {}),
    "gretl-button gretl-secondary");
  toolbar.append(refresh);
  const list = element("div");
  content.replaceChildren(toolbar, list);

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
  SUCCESS: "Erfolgreich",
  FAILURE: "Fehlgeschlagen",
  ABORTED: "Abgebrochen",
  UNSTABLE: "Mit Warnungen",
  NOT_BUILT: "Übersprungen",
};

async function showExecutions() {
  const {data} = await read(new URL("runs", plugin));
  const queued = /^[0-9]+$/.test(pageParameters.get("queued") || "");
  if (queued) {
    announce("Job wurde eingereiht.");
  } else if (data.runs.length === 0) {
    announce("Es sind keine Ausführungen sichtbar.");
  } else {
    announce(data.limited ? "Die neuesten 50 Ausführungen werden angezeigt." : "");
  }
  const toolbar = element("div", "", "gretl-toolbar");
  toolbar.append(link("Aktualisieren", viewURL("executions"), "gretl-button gretl-secondary"));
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
    row.insertCell().textContent = `#${run.number}`;
    const time = element("time", date.format(run.start));
    time.dateTime = new Date(run.start).toISOString();
    row.insertCell().append(time);
    row.insertCell().textContent = run.trigger;
    row.insertCell().append(element("span", statusNames[run.status] || run.status,
      `gretl-status gretl-${run.status.toLowerCase()}`));
    row.insertCell().append(link("Lauf öffnen", new URL(run.url, root)));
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

const views = {jobs: showJobs, executions: showExecutions, start: showStart};
views[gretl.dataset.view]().catch(error => announce(error.message, true));
