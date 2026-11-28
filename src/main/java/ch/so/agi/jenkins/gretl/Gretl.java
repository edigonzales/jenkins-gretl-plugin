package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.ObjectMapper;
import hudson.Extension;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.RootAction;
import hudson.model.Result;
import hudson.util.HttpResponses;
import hudson.util.RunList;
import java.io.IOException;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import jenkins.security.HMACConfidentialKey;
import org.kohsuke.stapler.HttpResponse;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.interceptor.RequirePOST;

@Extension
public final class Gretl implements RootAction {
    private static final HMACConfidentialKey FORM_KEY = new HMACConfidentialKey(Gretl.class, "start-form");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int DISPLAY_RUNS = 50;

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

    public List<String> getCatalogBranches() {
        return GretlConfiguration.get().getBranches();
    }

    public HttpResponse doIndex(StaplerRequest2 request, @QueryParameter String view) {
        Jenkins.get().checkPermission(Jenkins.READ);
        String page = "executions".equals(view) || "start".equals(view) ? view : "jobs";
        request.setAttribute("gretlView", page);
        return HttpResponses.forwardToView(this, "index.jelly");
    }

    public HttpResponse doRuns() {
        var jenkins = Jenkins.get();
        jenkins.checkPermission(Jenkins.READ);
        var readableJobs = jenkins.getAllItems(WorkflowJob.class).stream()
                .filter(job -> job.getDefinition() instanceof GretlFlow && job.hasPermission(Item.READ))
                .toList();
        var visible = RunList.fromJobs(readableJobs).stream()
                .filter(run -> run.getAction(GretlBuild.class) != null)
                .limit(DISPLAY_RUNS + 1L)
                .toList();
        var runs = visible.stream().limit(DISPLAY_RUNS).map(Gretl::runData).toList();
        return HttpResponses.okJSON(Map.of("runs", runs, "limited", visible.size() > DISPLAY_RUNS));
    }

    private static Map<String, Object> runData(WorkflowRun run) {
        var build = run.getAction(GretlBuild.class);
        Result result = run.getResult();
        String status = run.isBuilding() || result == null ? "RUNNING" : result.toString();
        String trigger = run.getCauses().stream().findFirst().map(cause -> {
            if (cause instanceof Cause.UserIdCause user) {
                return "Manuell – " + user.getUserName();
            }
            return cause.getShortDescription();
        }).orElse("Unbekannt");
        return Map.of(
                "name", build.getJobName(), "branch", build.getBranch(), "number", run.getNumber(),
                "start", run.getStartTimeInMillis(), "status", status, "trigger", trigger,
                "url", run.getUrl());
    }

    public HttpResponse doCatalog(@QueryParameter String branch) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.READ);
        var config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return unconfigured();
        }
        String requestedBranch = branch == null ? config.getBranches().getFirst() : branch;
        if (!config.getBranches().contains(requestedBranch)) {
            return branchUnavailable();
        }
        try (var snapshot = GretlCatalog.open(config, requestedBranch, null)) {
            if (snapshot == null) {
                return branchUnavailable();
            }
            return HttpResponses.okJSON(Map.of(
                    "branch", requestedBranch, "branches", config.getBranches(),
                    "revision", snapshot.revision(), "jobs", snapshot.catalog(config)));
        } catch (IOException e) {
            return gitUnavailable();
        }
    }

    public HttpResponse doForm(@QueryParameter String branch, @QueryParameter String job) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.READ);
        var config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return unconfigured();
        }
        String requestedBranch = branch == null ? config.getBranches().getFirst() : branch;
        if (!config.getBranches().contains(requestedBranch)) {
            return branchUnavailable();
        }
        if (!GretlCatalog.validJobPath(job)) {
            return jobUnavailable();
        }
        try (var snapshot = GretlCatalog.open(config, requestedBranch, null)) {
            if (snapshot == null) {
                return branchUnavailable();
            }
            var candidate = snapshot.candidate(job);
            if (!candidate.hasPermission(Item.READ) || !snapshot.exists(job)) {
                return jobUnavailable();
            }
            candidate.checkPermission(Item.BUILD);
            var definition = snapshot.definition(job);
            snapshot.profile(job, definition, config);
            String token = new Form(
                    snapshot.source().getRemote(), requestedBranch, job, snapshot.revision(),
                    Jenkins.getAuthentication2().getName(), Instant.now().plusSeconds(1800).getEpochSecond()).sign();
            return HttpResponses.okJSON(Map.of(
                    "branch", requestedBranch,
                    "job", job,
                    "revision", snapshot.revision(),
                    "definition", JobDefinition.snapshot(definition),
                    "token", token));
        } catch (IllegalArgumentException e) {
            return HttpResponses.errorWithoutStack(400, e.getMessage());
        } catch (IOException e) {
            return gitUnavailable();
        }
    }

    @RequirePOST
    public HttpResponse doStart(@QueryParameter String token) throws InterruptedException {
        Jenkins jenkins = Jenkins.get();
        jenkins.checkPermission(Jenkins.READ);
        Form form;
        try {
            form = Form.verify(token);
        } catch (IllegalArgumentException | IOException e) {
            return HttpResponses.errorWithoutStack(400, "Das Startformular ist abgelaufen oder ungültig. Öffne den Job erneut.");
        }
        var config = GretlConfiguration.get();
        if (!form.source().equals(config.getSourceUrl()) || !config.getBranches().contains(form.branch())) {
            return branchUnavailable();
        }
        try (var snapshot = GretlCatalog.open(config, form.branch(), form.revision())) {
            if (snapshot == null || !form.source().equals(snapshot.source().getRemote())) {
                return branchUnavailable();
            }
            var candidate = snapshot.candidate(form.job());
            if (!candidate.hasPermission(Item.READ)) {
                return jobUnavailable();
            }
            candidate.checkPermission(Item.BUILD);
            if (!snapshot.exists(form.job())) {
                return HttpResponses.errorWithoutStack(409, "Der Job ist an der Formularrevision nicht mehr verfügbar.");
            }
            var definition = snapshot.definition(form.job());
            var profile = snapshot.profile(form.job(), definition, config);
            var nativeJob = GretlCatalog.provision(candidate.getName());
            if (!nativeJob.hasPermission(Item.READ)) {
                return jobUnavailable();
            }
            nativeJob.checkPermission(Item.BUILD);
            var build = new GretlBuild(
                    snapshot.source(), form.branch(), form.revision(), form.job(), definition, profile, GretlFlow.pluginVersion());
            var queued = jenkins.getQueue().schedule2(nativeJob, 0, List.of(build, new CauseAction(new Cause.UserIdCause())));
            var item = queued.getItem();
            if (item == null) {
                return HttpResponses.errorWithoutStack(409, "Jenkins hat den Start abgelehnt.");
            }
            return HttpResponses.okJSON(Map.of(
                    "queueId", item.getId(), "item", nativeJob.getName(), "revision", build.getRevision()));
        } catch (IllegalArgumentException e) {
            return HttpResponses.errorWithoutStack(400, e.getMessage());
        } catch (IOException e) {
            return HttpResponses.errorWithoutStack(409, "Die Git-Revision des Startformulars oder der Jenkins-Job ist nicht verfügbar.");
        }
    }

    private static HttpResponse unconfigured() {
        return HttpResponses.errorWithoutStack(503, "Die Administration muss zuerst eine Git-Quelle konfigurieren.");
    }

    private static HttpResponse branchUnavailable() {
        return HttpResponses.errorWithoutStack(404, "Dieser GRETL-Branch ist nicht freigegeben oder nicht verfügbar.");
    }

    private static HttpResponse jobUnavailable() {
        return HttpResponses.errorWithoutStack(404, "Dieser GRETL-Job ist nicht verfügbar.");
    }

    private static HttpResponse gitUnavailable() {
        return HttpResponses.errorWithoutStack(503, "Die Git-Definition oder der Jenkins-Job ist momentan nicht verfügbar.");
    }

    private record Form(String source, String branch, String job, String revision, String user, long expires) {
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
            if (form.expires() < Instant.now().getEpochSecond()
                    || !form.user().equals(Jenkins.getAuthentication2().getName())) {
                throw new IllegalArgumentException("Invalid form");
            }
            return form;
        }
    }
}
