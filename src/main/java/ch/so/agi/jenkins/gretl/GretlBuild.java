package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.AbortException;
import hudson.FilePath;
import hudson.model.Action;
import hudson.model.InvisibleAction;
import hudson.model.Queue;
import hudson.remoting.VirtualChannel;
import hudson.scm.SCM;
import java.io.File;
import java.io.IOException;
import java.io.Serial;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import jenkins.agents.ControllerToAgentFileCallable;
import jenkins.plugins.git.GitSCMSource;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;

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
    private final String databaseUrl;
    private final String databaseCredentialsId;
    private final String lockResource;
    private final String notificationTo;
    private final List<String> resourceEnvironment;
    private final String pluginVersion;
    private final int timeoutMinutes;
    private final Map<String, Object> definition;
    private final String formId;
    private final Map<String, String> values;
    private final Map<String, String> environment;
    private final String uploadId;
    private final List<String> uploadFiles;
    private volatile long initialQueueId;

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
        this.databaseUrl = profile.getDatabaseUrl();
        this.databaseCredentialsId = profile.getDatabaseCredentialsId();
        this.lockResource = profile.getLockResource();
        this.notificationTo = profile.getNotificationTo();
        var mounts = profile.getVolumes().stream().map(volume ->
                "type=volume,source=" + volume.getName() + ",target=/gretl-volumes/" + volume.getTarget()
                        + ",volume-nocopy" + (volume.getReadOnly() ? ",readonly" : "")).toList();
        this.resourceEnvironment = new ArrayList<>(List.of(
                "GRETL_CPUS=" + Objects.toString(profile.getCpus(), ""),
                "GRETL_MEMORY_MIB=" + Objects.toString(profile.getMemoryMiB(), ""),
                "GRETL_VOLUME_MOUNTS=" + String.join(" ", mounts)));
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

    void recordQueueId(long queueId) {
        initialQueueId = queueId;
    }

    long initialQueueId(WorkflowRun run) {
        // A resumed WorkflowRun can receive a new native queue ID after a controller restart.
        return initialQueueId > 0 ? initialQueueId : run.getQueueId();
    }

    static long findQueueId(WorkflowJob job, String startId, long earliest) {
        var queue = Queue.getInstance();
        for (Queue.Item item : queue.getItems(job)) {
            if (matches(item.getAction(GretlBuild.class), startId)) {
                return item.getId();
            }
        }
        for (Queue.LeftItem item : queue.getLeftItems()) {
            if (item.task == job && matches(item.getAction(GretlBuild.class), startId)) {
                return item.getId();
            }
        }
        for (WorkflowRun run : job.getBuilds()) {
            if (run.getTimeInMillis() < earliest) {
                break;
            }
            var build = run.getAction(GretlBuild.class);
            if (matches(build, startId)) {
                return build.initialQueueId(run);
            }
        }
        return -1;
    }

    static boolean matches(GretlBuild build, String startId) {
        return build != null && startId.equals(build.formId);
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

    public static void validateCheckpoint(FilePath directory, List<String> files)
            throws IOException, InterruptedException {
        directory.act(new CheckpointFiles(files, false));
    }

    public static void validateCheckpointDestination(FilePath directory, List<String> files)
            throws IOException, InterruptedException {
        directory.act(new CheckpointFiles(files, true));
    }

    private static final class CheckpointFiles implements ControllerToAgentFileCallable<Void> {
        @Serial
        private static final long serialVersionUID = 1L;
        private final List<String> files;
        private final boolean destination;

        CheckpointFiles(List<String> files, boolean destination) {
            this.files = new ArrayList<>(files);
            this.destination = destination;
        }

        @Override
        public Void invoke(File directory, VirtualChannel channel) throws IOException {
            Path root = directory.toPath().toAbsolutePath().normalize();
            for (String file : files) {
                Path path = root.resolve(file).normalize();
                if (destination) {
                    if (!path.startsWith(root) || !safeDestination(root, path)) {
                        throw new AbortException("Für die Fortsetzung ist ein Pfad ohne symbolische Links erforderlich: "
                                + file);
                    }
                } else if (!path.startsWith(root) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                           || !path.toRealPath().equals(path)) {
                    throw new AbortException("Für die Fortsetzung ist eine reguläre Datei ohne symbolische Links erforderlich: "
                            + file);
                }
            }
            return null;
        }

        private static boolean safeDestination(Path root, Path path) throws IOException {
            if (!root.toRealPath().equals(root)) {
                return false;
            }
            Path cursor = root;
            for (Path part : root.relativize(path)) {
                cursor = cursor.resolve(part);
                if (Files.isSymbolicLink(cursor)) {
                    return false;
                }
            }
            return true;
        }
    }

    public List<String> parameterEnvironment() {
        if ((environment == null || environment.isEmpty()) && databaseCredentialsId == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> emptyNames = new ArrayList<>();
        Map<String, String> bindings = environment == null ? Map.of() : environment;
        bindings.forEach((name, value) -> {
            if (value.isEmpty()) {
                emptyNames.add(name);
            } else {
                names.add(name);
                result.add(name + "=" + value);
            }
        });
        if (databaseCredentialsId != null) {
            names.addAll(List.of("ORG_GRADLE_PROJECT_dbUriProcessing", "ORG_GRADLE_PROJECT_dbUserProcessing",
                    "ORG_GRADLE_PROJECT_dbPwdProcessing"));
        }
        result.add("GRETL_PROPERTY_NAMES=" + String.join(" ", names));
        result.add("GRETL_EMPTY_PROPERTY_NAMES=" + String.join(" ", emptyNames));
        return result;
    }

    public SCM checkout() {
        return GretlCatalog.checkout(sourceUrl, sourceCredentialsId, branch, revision);
    }

    String getSourceUrl() {
        return sourceUrl;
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

    public String getDatabaseUrl() {
        return databaseUrl;
    }

    public String getDatabaseCredentialsId() {
        return databaseCredentialsId;
    }

    public String getLockResource() {
        return lockResource;
    }

    public String getNotificationTo() {
        return notificationTo;
    }

    public List<String> resourceEnvironment() {
        return resourceEnvironment == null ? List.of() : List.copyOf(resourceEnvironment);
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
