package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.model.Action;
import hudson.model.InvisibleAction;
import hudson.model.Queue;
import hudson.scm.SCM;
import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import jenkins.plugins.git.GitSCMSource;

public final class GretlBuild extends InvisibleAction implements Queue.QueueAction, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String sourceUrl;
    private final String sourceCredentialsId;
    private final String branch;
    private final String revision;
    private final String jobPath;
    private final String image;
    private final String nodeLabel;
    private final String pluginVersion;
    private final int timeoutMinutes;
    private final Map<String, Object> definition;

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
        this.image = profile.getImage();
        this.nodeLabel = profile.getNodeLabel();
        this.pluginVersion = pluginVersion;
        this.timeoutMinutes = JobDefinition.timeout(definition);
        this.definition = JobDefinition.snapshot(definition);
    }

    @Override
    public boolean shouldSchedule(List<Action> actions) {
        return true;
    }

    public SCM checkout() {
        return GretlCatalog.checkout(sourceUrl, sourceCredentialsId, branch, revision);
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
        return definition == null ? jobPath : (String) definition.get("name");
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

    public Map<String, Object> getDefinition() {
        return definition;
    }
}
