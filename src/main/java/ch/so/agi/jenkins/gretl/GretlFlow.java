package ch.so.agi.jenkins.gretl;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.Action;
import hudson.model.Queue;
import hudson.model.TaskListener;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.cps.CpsFlowExecution;
import org.jenkinsci.plugins.workflow.flow.FlowDefinition;
import org.jenkinsci.plugins.workflow.flow.FlowDurabilityHint;
import org.jenkinsci.plugins.workflow.flow.FlowExecution;
import org.jenkinsci.plugins.workflow.flow.FlowExecutionOwner;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.kohsuke.stapler.DataBoundConstructor;

public final class GretlFlow extends FlowDefinition {
    @DataBoundConstructor
    public GretlFlow() {}

    @Override
    public FlowExecution create(FlowExecutionOwner owner, TaskListener listener, List<? extends Action> actions)
            throws IOException {
        GretlBuild build = actions.stream()
                .filter(GretlBuild.class::isInstance)
                .map(GretlBuild.class::cast)
                .findFirst()
                .orElseThrow(() -> new IOException("GRETL benötigt einen validierten Startkontext."));
        if (!build.getPluginVersion().equals(pluginVersion())) {
            throw new IOException("Seit dem Einreihen wurde das GRETL-Plugin aktualisiert. Starte den Job mit der aktuellen Version erneut.");
        }
        if (owner.getExecutable() instanceof WorkflowRun run) {
            build.recordQueueId(run.getQueueId());
        }
        return new CpsFlowExecution(
                resource("pipeline.groovy"), false, owner, FlowDurabilityHint.MAX_SURVIVABILITY);
    }

    static String pluginVersion() {
        return Objects.requireNonNull(Jenkins.get().getPluginManager().whichPlugin(GretlFlow.class)).getVersion();
    }

    public static String launcher() throws IOException {
        return resource("run-gretl.sh");
    }

    public static String processingDatabaseLauncher() throws IOException {
        return resource("processing-db.sh");
    }

    private static String resource(String name) throws IOException {
        try (InputStream stream = GretlFlow.class.getResourceAsStream(name)) {
            if (stream == null) {
                throw new IOException(name + " fehlt im GRETL-Plugin.");
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Extension
    public static final class StartGate extends Queue.QueueDecisionHandler {
        @Override
        public boolean shouldSchedule(Queue.Task task, List<Action> actions) {
            if (task instanceof WorkflowJob job && job.getDefinition() instanceof GretlFlow) {
                return actions.stream().anyMatch(GretlBuild.class::isInstance);
            }
            return true;
        }
    }

    @Extension
    public static final class DescriptorImpl extends org.jenkinsci.plugins.workflow.flow.FlowDefinitionDescriptor {
        @Override
        @NonNull
        public String getDisplayName() {
            return "GRETL aus job.yaml";
        }
    }
}
