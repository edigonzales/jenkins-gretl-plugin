package ch.so.agi.jenkins.gretl;

import hudson.Extension;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.Item;
import hudson.model.RootAction;
import hudson.model.TaskListener;
import hudson.model.labels.LabelAtom;
import hudson.security.ACL;
import hudson.util.HttpResponses;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.plugins.git.AbstractGitSCMSource.SCMRevisionImpl;
import jenkins.plugins.git.GitBranchSCMHead;
import jenkins.plugins.git.GitSCMSource;
import jenkins.plugins.git.traits.BranchDiscoveryTrait;
import jenkins.scm.api.SCMFile;
import jenkins.scm.api.SCMFileSystem;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.interceptor.RequirePOST;

@Extension
public final class Gretl implements RootAction {
    private static final Pattern JOB_PATH = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*(?:/[A-Za-z0-9][A-Za-z0-9_-]*)*");

    @Override
    public String getIconFileName() {
        return null;
    }

    @Override
    public String getDisplayName() {
        return "GRETL";
    }

    @Override
    public String getUrlName() {
        return "gretl";
    }

    @RequirePOST
    public HttpResponse doStart(@QueryParameter String job) throws InterruptedException {
        Jenkins jenkins = Jenkins.get();
        jenkins.checkPermission(Jenkins.READ);
        if (job == null || job.length() > 100 || !JOB_PATH.matcher(job).matches()) {
            return HttpResponses.errorWithoutStack(400, "job benötigt einen gültigen Pfad aus dem Jobkatalog.");
        }

        GretlConfiguration config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return HttpResponses.errorWithoutStack(503, "Die Administration muss zuerst eine Git-Quelle konfigurieren.");
        }

        String branch = config.getBranch();
        GitSCMSource source = source(config);
        GitBranchSCMHead head = new GitBranchSCMHead(branch);
        try {
            String itemName = itemName(source.getRemote(), branch, job);
            WorkflowJob candidate = lookup(itemName);
            if (candidate == null) {
                candidate = new WorkflowJob(jenkins, itemName);
            }
            if (!candidate.hasPermission(Item.READ)) {
                return unavailable();
            }
            if (!(source.fetch(head, TaskListener.NULL) instanceof SCMRevisionImpl revision)) {
                return HttpResponses.errorWithoutStack(404, "Dieser GRETL-Branch ist nicht verfügbar.");
            }

            try (SCMFileSystem snapshot = SCMFileSystem.of(source, head, revision)) {
                if (snapshot == null) {
                    throw new IOException("Für die Git-Quelle ist kein SCM-Dateisystem verfügbar.");
                }
                SCMFile dir = snapshot.child(job);
                SCMFile yaml = dir.child("job.yaml");
                if (!yaml.isFile() || !dir.child("build.gradle").isFile()) {
                    return unavailable();
                }

                candidate.checkPermission(Item.BUILD);
                try (InputStream content = yaml.content()) {
                    var definition = JobDefinition.read(job, content);
                    GretlConfiguration.Profile profile = JobDefinition.profile(job, definition, config.getProfiles());
                    if (jenkins.getAssignedLabels().contains(LabelAtom.get(profile.getNodeLabel()))) {
                        throw JobDefinition.error(job, "nodeLabel", "Der Jenkins-Controller darf keine GRETL-Jobs ausführen.");
                    }
                    String version = GretlFlow.pluginVersion();
                    var build = new GretlBuild(source, branch, revision.getHash(), job, definition, profile, version);
                    WorkflowJob nativeJob = nativeJob(itemName);
                    if (!nativeJob.hasPermission(Item.READ)) {
                        return unavailable();
                    }
                    nativeJob.checkPermission(Item.BUILD);
                    var queued = jenkins.getQueue().schedule2(
                            nativeJob, 0, List.of(build, new CauseAction(new Cause.UserIdCause())));
                    var item = queued.getItem();
                    if (item == null) {
                        return HttpResponses.errorWithoutStack(409, "Jenkins hat den Start abgelehnt.");
                    }
                    return HttpResponses.okJSON(Map.of(
                            "queueId", item.getId(), "item", nativeJob.getName(), "revision", build.getRevision()));
                }
            }
        } catch (IllegalArgumentException e) {
            return HttpResponses.errorWithoutStack(400, e.getMessage());
        } catch (IOException e) {
            return HttpResponses.errorWithoutStack(503, "Die Git-Definition oder der Jenkins-Job ist momentan nicht verfügbar.");
        }
    }

    private static HttpResponse unavailable() {
        return HttpResponses.errorWithoutStack(404, "Dieser GRETL-Job ist nicht verfügbar.");
    }

    static GitSCMSource source(GretlConfiguration config) {
        GitSCMSource source = new GitSCMSource(config.getSourceUrl());
        source.setCredentialsId(config.getSourceCredentialsId());
        source.setTraits(List.of(new BranchDiscoveryTrait()));
        return source;
    }

    static String itemName(String source, String branch, String path) {
        String identity = source + '\0' + branch + '\0' + path;
        String item = "gretl-" + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(identity.getBytes(StandardCharsets.UTF_8));
        if (item.length() > 220) {
            throw JobDefinition.error(path, "Jobpfad", "Quelle, Branch und Jobpfad sind zusammen zu lang.");
        }
        return item;
    }

    private WorkflowJob lookup(String name) throws IOException {
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            var existing = Jenkins.get().getItem(name);
            if (existing instanceof WorkflowJob job && job.getDefinition() instanceof GretlFlow) {
                return job;
            }
            if (existing != null) {
                throw new IOException("Der interne Jenkins-Itemname ist bereits belegt.");
            }
            return null;
        }
    }

    private synchronized WorkflowJob nativeJob(String name) throws IOException {
        WorkflowJob existing = lookup(name);
        if (existing != null) {
            return existing;
        }
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            WorkflowJob job = Jenkins.get().createProject(WorkflowJob.class, name);
            job.setDefinition(new GretlFlow());
            return job;
        }
    }
}
