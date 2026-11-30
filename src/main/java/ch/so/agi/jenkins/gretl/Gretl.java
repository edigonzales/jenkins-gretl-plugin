package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import hudson.Extension;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.RootAction;
import hudson.plugins.git.GitException;
import hudson.util.HttpResponses;
import java.io.IOException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jenkins.model.Jenkins;
import jenkins.security.HMACConfidentialKey;
import org.kohsuke.stapler.HttpResponse;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;

@Extension
public final class Gretl implements RootAction {
    private static final HMACConfidentialKey FORM_KEY = new HMACConfidentialKey(Gretl.class, "start-form");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BRANCH_UNAVAILABLE = "Dieser GRETL-Branch ist nicht freigegeben oder nicht verfügbar.";

    @Override
    public String getIconFileName() {
        return "symbol-terminal";
    }

    @Override
    public String getDisplayName() {
        return GretlConfiguration.get().getProductName();
    }

    @Override
    public String getUrlName() {
        return "gretl";
    }

    public String getOrganizationName() {
        return GretlConfiguration.get().getOrganizationName();
    }

    public String getBrandLogo() {
        return GretlConfiguration.get().getBrandLogo();
    }

    public HttpResponse doIndex(StaplerRequest2 request, @QueryParameter String view) {
        Jenkins.get().checkPermission(Jenkins.READ);
        String page = "executions".equals(view) || "start".equals(view) || "run".equals(view)
                ? view
                : "jobs";
        request.setAttribute("gretlView", page);
        return HttpResponses.forwardToView(this, "index.jelly");
    }

    public HttpResponse doRuns(@QueryParameter boolean review) {
        return GretlRuns.list(review);
    }

    public HttpResponse doRun(@QueryParameter String item, @QueryParameter int number) {
        return GretlRuns.details(item, number);
    }

    public HttpResponse doCatalog(@QueryParameter String branch) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.READ);
        var config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return unconfigured();
        }
        try {
            var heads = GretlCatalog.branchHeads(config);
            var branches = heads.available(config);
            String requestedBranch = branch == null ? defaultBranch(config, branches) : branch;
            if (requestedBranch == null || !branches.contains(requestedBranch)) {
                return catalogBranchUnavailable(branches);
            }
            try (var snapshot = heads.open(requestedBranch, null)) {
                return HttpResponses.okJSON(Map.of(
                        "branch", requestedBranch, "branches", branches,
                        "revision", snapshot.revision(), "jobs", snapshot.catalog(config)));
            }
        } catch (IOException | GitException e) {
            return gitUnavailable();
        }
    }

    public HttpResponse doForm(@QueryParameter String branch, @QueryParameter String job) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.READ);
        var config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return unconfigured();
        }
        if (branch != null && !config.allowsBranch(branch)) {
            return branchUnavailable();
        }
        if (!GretlCatalog.validJobPath(job)) {
            return jobUnavailable();
        }
        try (var snapshot = formSnapshot(config, branch)) {
            if (snapshot == null) {
                return branchUnavailable();
            }
            if (!snapshot.exists(job)) {
                return jobUnavailable();
            }
            var access = snapshot.access(job, snapshot.candidate(job), config);
            if (!access.acl().hasPermission(Item.READ)) {
                return jobUnavailable();
            }
            access.acl().checkPermission(Item.BUILD);
            var definition = access.checkedDefinition();
            snapshot.execution(job, definition, config);
            String token = new Form(
                    snapshot.source().getRemote(), snapshot.branch(), job, snapshot.revision(),
                    Jenkins.getAuthentication2().getName(), Instant.now().plusSeconds(1800).getEpochSecond(),
                    UUID.randomUUID().toString()).sign();
            return HttpResponses.okJSON(Map.of(
                    "branch", snapshot.branch(),
                    "job", job,
                    "revision", snapshot.revision(),
                    "definition", JobDefinition.snapshot(definition),
                    "token", token));
        } catch (IllegalArgumentException e) {
            return badInput(e.getMessage());
        } catch (IOException | GitException e) {
            return gitUnavailable();
        }
    }

    private static GretlCatalog.Snapshot formSnapshot(GretlConfiguration config, String branch)
            throws IOException, InterruptedException {
        var heads = GretlCatalog.branchHeads(config);
        String requestedBranch = branch == null ? defaultBranch(config, heads.available(config)) : branch;
        return requestedBranch == null ? null : heads.open(requestedBranch, null);
    }

    private static String defaultBranch(GretlConfiguration config, List<String> available) {
        if (!config.discoversBranches()) {
            return config.getBranches().getFirst();
        }
        return available.contains("main") ? "main" : available.stream().findFirst().orElse(null);
    }

    @RequirePOST
    public HttpResponse doStart(StaplerRequest2 request) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.READ);
        try (var submission = GretlSubmission.read(request)) {
            return start(submission);
        } catch (IllegalArgumentException e) {
            return badInput(e.getMessage());
        } catch (IOException e) {
            return HttpResponses.errorWithoutStack(409, "Das Startformular oder eine Datei konnte nicht verarbeitet werden.");
        }
    }

    private HttpResponse start(GretlSubmission submission) throws IOException, InterruptedException {
        Form form;
        try {
            form = Form.verify(submission.token());
        } catch (IllegalArgumentException | IOException e) {
            return badInput("Das Startformular ist abgelaufen oder ungültig. Öffne den Job erneut.");
        }
        var config = GretlConfiguration.get();
        if (!form.source().equals(config.getSourceUrl()) || !config.allowsBranch(form.branch())) {
            return branchUnavailable();
        }
        GretlCatalog.BranchHeads heads;
        GretlCatalog.Snapshot head;
        try {
            heads = GretlCatalog.branchHeads(config);
            head = heads.open(form.branch(), null);
        } catch (IOException | GitException e) {
            return revisionUnavailable();
        }
        try (head) {
            if (head == null || !form.source().equals(head.source().getRemote())) {
                return branchUnavailable();
            }
            if (!head.exists(form.job())) {
                return jobUnavailable();
            }
            var access = head.access(form.job(), head.candidate(form.job()), config);
            if (!access.acl().hasPermission(Item.READ)) {
                return jobUnavailable();
            }
            access.acl().checkPermission(Item.BUILD);
            if (form.revision().equals(head.revision())) {
                return enqueue(submission, form, config, head, head, access.checkedDefinition(), access.definition());
            }
            GretlCatalog.Snapshot snapshot;
            try {
                snapshot = heads.open(form.branch(), form.revision());
            } catch (IOException e) {
                return revisionUnavailable();
            }
            try (snapshot) {
                JsonNode definition;
                try {
                    if (snapshot == null || !snapshot.exists(form.job())) {
                        return revisionUnavailable();
                    }
                    definition = snapshot.definition(form.job());
                } catch (IOException e) {
                    return revisionUnavailable();
                }
                return enqueue(submission, form, config, head, snapshot, definition, access.definition());
            }
        } catch (GitException e) {
            return revisionUnavailable();
        }
    }

    private static HttpResponse enqueue(GretlSubmission submission, Form form, GretlConfiguration config,
            GretlCatalog.Snapshot head, GretlCatalog.Snapshot snapshot, JsonNode definition, JsonNode headDefinition)
            throws IOException, InterruptedException {
        var execution = snapshot.execution(form.job(), definition, config);
        GretlAutomation.checkAcyclic(snapshot, form.job(), definition);
        var inputs = JobInputs.bind(form.job(), definition, submission);
        boolean retained = false;
        try {
            var nativeJob = head.provision(form.job(), headDefinition, config);
            var build = new GretlBuild(
                    snapshot.source(), form.branch(), form.revision(), form.job(), definition, execution,
                    GretlFlow.pluginVersion(), form.id(), inputs);
            synchronized (nativeJob) {
                if (!nativeJob.hasPermission(Item.READ)) {
                    return jobUnavailable();
                }
                nativeJob.checkPermission(Item.BUILD);
                var queue = Jenkins.get().getQueue();
                long previous = GretlBuild.findQueueId(nativeJob, form.id(), (form.expires() - 1800) * 1000L);
                if (previous != -1) {
                    return accepted(previous, nativeJob, form.revision());
                }
                var queued = queue.schedule2(nativeJob, 0, List.of(build, new CauseAction(new Cause.UserIdCause())));
                var item = queued.getItem();
                if (item == null) {
                    return HttpResponses.errorWithoutStack(409, "Jenkins hat den Start abgelehnt.");
                }
                retained = queued.isCreated();
                return accepted(item.getId(), nativeJob, form.revision());
            }
        } finally {
            if (!retained) {
                GretlUploads.remove(inputs.uploadId());
            }
        }
    }

    private static HttpResponse badInput(String message) {
        return new HttpResponse() {
            @Override
            public void generateResponse(StaplerRequest2 request, StaplerResponse2 response, Object node)
                    throws IOException {
                response.setStatus(400);
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().println(message);
            }
        };
    }

    private static HttpResponse revisionUnavailable() {
        return HttpResponses.errorWithoutStack(409, "Die Git-Revision des Startformulars ist nicht mehr verfügbar.");
    }

    private static HttpResponse accepted(long queueId, WorkflowJob job, String revision) {
        return HttpResponses.okJSON(Map.of("queueId", queueId, "item", job.getName(), "revision", revision));
    }

    private static HttpResponse unconfigured() {
        return HttpResponses.errorWithoutStack(503, "Die Administration muss zuerst eine Git-Quelle konfigurieren.");
    }

    private static HttpResponse branchUnavailable() {
        return HttpResponses.errorWithoutStack(404, BRANCH_UNAVAILABLE);
    }

    private static HttpResponse catalogBranchUnavailable(List<String> branches) {
        return new HttpResponse() {
            @Override
            public void generateResponse(StaplerRequest2 request, StaplerResponse2 response, Object node)
                    throws IOException {
                response.setStatus(404);
                response.setContentType("application/json;charset=UTF-8");
                JSON.writeValue(response.getWriter(), Map.of(
                        "message", BRANCH_UNAVAILABLE, "data", Map.of("branches", branches)));
            }
        };
    }

    private static HttpResponse jobUnavailable() {
        return HttpResponses.errorWithoutStack(404, "Dieser GRETL-Job ist nicht verfügbar.");
    }

    private static HttpResponse gitUnavailable() {
        return HttpResponses.errorWithoutStack(503, "Die Git-Definition oder der Jenkins-Job ist momentan nicht verfügbar.");
    }

    private record Form(String source, String branch, String job, String revision, String user, long expires, String id) {
        String sign() throws IOException {
            String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(this));
            return payload + "." + FORM_KEY.mac(payload);
        }

        static Form verify(String token) throws IOException {
            if (token == null || token.length() > 1600) {
                throw new IllegalArgumentException("Invalid form");
            }
            int separator = token.lastIndexOf('.');
            if (separator < 1) {
                throw new IllegalArgumentException("Invalid form");
            }
            String payload = token.substring(0, separator);
            if (!FORM_KEY.checkMac(payload, token.substring(separator + 1))) {
                throw new IllegalArgumentException("Invalid form");
            }
            Form form = JSON.readValue(Base64.getUrlDecoder().decode(payload), Form.class);
            if (form.id() == null || form.expires() < Instant.now().getEpochSecond()
                    || !form.user().equals(Jenkins.getAuthentication2().getName())) {
                throw new IllegalArgumentException("Invalid form");
            }
            return form;
        }
    }
}
