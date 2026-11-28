package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.FilePath;
import hudson.model.Action;
import hudson.model.InvisibleAction;
import hudson.model.Queue;
import hudson.scm.SCM;
import java.io.IOException;
import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final String formId;
    private final Map<String, String> values;
    private final Map<String, String> environment;
    private final String uploadId;
    private final List<String> uploadFiles;

    GretlBuild(
            GitSCMSource source,
            String branch,
            String revision,
            String jobPath,
            JsonNode definition,
            GretlConfiguration.Profile profile,
            String pluginVersion,
            String formId,
            JobInputs.Bound inputs) {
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
        this.formId = formId;
        this.values = new LinkedHashMap<>(inputs.values());
        this.environment = new LinkedHashMap<>(inputs.environment());
        this.uploadId = inputs.uploadId();
        this.uploadFiles = new ArrayList<>(inputs.files());
    }

    @Override
    public boolean shouldSchedule(List<Action> actions) {
        return formId == null || actions.stream()
                .filter(GretlBuild.class::isInstance)
                .map(GretlBuild.class::cast)
                .noneMatch(build -> formId.equals(build.formId));
    }

    public String getFormId() {
        return formId;
    }

    public Map<String, String> getValues() {
        return values == null ? Map.of() : values;
    }

    public String getUploadId() {
        return uploadId;
    }

    public List<String> getUploadFiles() {
        return uploadFiles == null ? List.of() : uploadFiles;
    }

    public void stageUploads(FilePath workspace) throws IOException, InterruptedException {
        GretlUploads.stage(workspace, this);
    }

    public List<String> parameterEnvironment() {
        if (environment == null || environment.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> emptyNames = new ArrayList<>();
        environment.forEach((name, value) -> {
            if (value.isEmpty()) {
                emptyNames.add(name);
            } else {
                names.add(name);
                result.add(name + "=" + value);
            }
        });
        result.add("GRETL_PROPERTY_NAMES=" + String.join(" ", names));
        result.add("GRETL_EMPTY_PROPERTY_NAMES=" + String.join(" ", emptyNames));
        return result;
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
