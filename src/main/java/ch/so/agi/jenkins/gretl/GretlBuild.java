package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.model.Action;
import hudson.model.InvisibleAction;
import hudson.model.Queue;
import hudson.scm.SCM;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jenkins.plugins.git.GitBranchSCMHead;
import jenkins.plugins.git.GitBranchSCMRevision;
import jenkins.plugins.git.GitSCMSource;

public final class GretlBuild extends InvisibleAction implements Queue.QueueAction, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String sourceUrl;
    private final String sourceCredentialsId;
    private final String branch;
    private final String revision;
    private final String jobPath;
    private final String jobName;
    private final String image;
    private final String nodeLabel;
    private final String pluginVersion;
    private final int timeoutMinutes;
    private final List<Map<String, String>> steps;
    private final List<String> artifacts;

    GretlBuild(
            GitSCMSource source,
            String branch,
            String revision,
            String jobPath,
            JsonNode definition,
            GretlConfiguration.Profile profile,
            String pluginVersion) {
        this.sourceUrl = source.getRemote();
        this.sourceCredentialsId = source.getCredentialsId();
        this.branch = branch;
        this.revision = revision;
        this.jobPath = jobPath;
        this.jobName = definition.get("name").asText();
        this.image = profile.getImage();
        this.nodeLabel = profile.getNodeLabel();
        this.pluginVersion = pluginVersion;
        this.timeoutMinutes = JobDefinition.timeout(definition);
        this.artifacts = new ArrayList<>();
        definition.path("artifacts").forEach(path -> artifacts.add(path.asText()));
        this.steps = new ArrayList<>();
        for (JsonNode step : definition.get("steps")) {
            Map<String, String> task = new LinkedHashMap<>();
            task.put("name", step.get("name").asText());
            task.put("task", step.get("task").asText());
            steps.add(task);
        }
    }

    @Override
    public boolean shouldSchedule(List<Action> actions) {
        return true;
    }

    public SCM checkout() {
        GitSCMSource source = new GitSCMSource(sourceUrl);
        source.setCredentialsId(sourceCredentialsId);
        var head = new GitBranchSCMHead(branch);
        return source.build(head, new GitBranchSCMRevision(head, revision));
    }

    public String getBranch() {
        return branch;
    }

    public String getRevision() {
        return revision;
    }

    public String getJobPath() {
        return jobPath;
    }

    public String getJobName() {
        return jobName;
    }

    public String getImage() {
        return image;
    }

    public String getNodeLabel() {
        return nodeLabel;
    }

    public String getPluginVersion() {
        return pluginVersion;
    }

    public int getTimeoutMinutes() {
        return timeoutMinutes;
    }

    public List<String> getArtifacts() {
        return artifacts;
    }

    public List<Map<String, String>> getSteps() {
        return steps;
    }
}
