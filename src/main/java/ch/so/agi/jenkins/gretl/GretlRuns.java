package ch.so.agi.jenkins.gretl;

import hudson.Functions;
import hudson.Util;
import hudson.model.Cause;
import hudson.model.Failure;
import hudson.model.Item;
import hudson.model.Queue;
import hudson.model.Result;
import hudson.model.Run;
import hudson.triggers.TimerTrigger.TimerTriggerCause;
import hudson.util.HttpResponses;
import hudson.util.RunList;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.actions.LabelAction;
import org.jenkinsci.plugins.workflow.graph.BlockEndNode;
import org.jenkinsci.plugins.workflow.graph.BlockStartNode;
import org.jenkinsci.plugins.workflow.graph.FlowGraphWalker;
import org.jenkinsci.plugins.workflow.graph.FlowNode;
import org.jenkinsci.plugins.workflow.graph.StepNode;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.jenkinsci.plugins.workflow.steps.FlowInterruptedException;
import org.jenkinsci.plugins.workflow.support.steps.ExecutorStepExecution.PlaceholderTask;
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction;
import org.jenkinsci.plugins.workflow.support.steps.input.InputStepExecution;
import org.kohsuke.stapler.HttpResponse;
import org.springframework.security.access.AccessDeniedException;

final class GretlRuns {
    private static final int DISPLAY_RUNS = 50;
    private static final Logger LOG = Logger.getLogger(GretlRuns.class.getName());
    private static final Pattern REVIEW_ID = Pattern.compile("GretlReview([1-9][0-9]?)Round[1-9][0-9]*");

    private GretlRuns() {}

    static HttpResponse list(boolean reviewOnly) {
        var jenkins = Jenkins.get();
        jenkins.checkPermission(Jenkins.READ);
        var readableJobs = jenkins.getAllItems(WorkflowJob.class).stream()
                .filter(GretlRuns::readable)
                .toList();
        Queue.Item[] queue = reviewOnly ? new Queue.Item[0] : jenkins.getQueue().getItems();
        var waitingByRun = waitingReasons(queue);
        Set<Long> startedIds = new HashSet<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (WorkflowRun run : RunList.fromJobs(readableJobs)) {
            var build = run.getAction(GretlBuild.class);
            if (build == null) {
                continue;
            }
            boolean reviewing = run.isBuilding() && pendingInput(run) != null;
            if (reviewOnly && !reviewing) {
                continue;
            }
            rows.add(runRow(run, build, waitingByRun.get(run.getExternalizableId()), reviewing));
            startedIds.add(build.initialQueueId(run));
            if (rows.size() > DISPLAY_RUNS) {
                break;
            }
        }
        for (Queue.Item entry : queue) {
            if (entry.task instanceof WorkflowJob job && !startedIds.contains(entry.getId()) && readable(job)) {
                var build = entry.getAction(GretlBuild.class);
                if (build != null) {
                    var row = row(job, build, entry.getInQueueSince(), "QUEUED", entry.getCauses());
                    row.put("queueId", entry.getId());
                    row.put("queueReason", queueReason(entry));
                    boolean canCancel = entry.hasCancelPermission();
                    row.put("canCancel", canCancel);
                    if (canCancel) {
                        row.put("cancelUrl", "queue/cancelItem?id=" + entry.getId());
                    }
                    rows.add(row);
                }
            }
        }
        rows.sort(Comparator.<Map<String, Object>>comparingLong(row -> (long) row.get("start")).reversed());
        return HttpResponses.okJSON(Map.of(
                "runs", rows.stream().limit(DISPLAY_RUNS).toList(), "limited", rows.size() > DISPLAY_RUNS));
    }

    static HttpResponse details(String item, int number) {
        var jenkins = Jenkins.get();
        jenkins.checkPermission(Jenkins.READ);
        if (item == null || item.isBlank() || number < 1) {
            return unavailable();
        }
        WorkflowJob job;
        try {
            job = jenkins.getItemByFullName(item, WorkflowJob.class);
        } catch (AccessDeniedException e) {
            return unavailable();
        }
        if (job == null || !readable(job)) {
            return unavailable();
        }
        WorkflowRun run = job.getBuildByNumber(number);
        if (run == null) {
            return unavailable();
        }
        GretlBuild build = run.getAction(GretlBuild.class);
        if (build == null) {
            return unavailable();
        }

        String waiting = waitingReasons(jenkins.getQueue().getItems()).get(run.getExternalizableId());
        var input = run.isBuilding() ? pendingInput(run) : null;
        var data = runRow(run, build, waiting, input != null);
        if (input != null) {
            data.put("approval", approval(run, build, input));
        }
        data.put("revision", build.getRevision());
        data.put("image", build.getImage());
        data.put("pluginVersion", build.getPluginVersion());
        data.put("stages", stages(run));
        data.put("artifacts", artifacts(run));
        data.put("parameters", parameters(build));
        var followups = GretlAutomation.relatedRuns(run);
        data.put("followups", followups);
        if (run.getResult() == Result.SUCCESS && build.getDefinition() != null
                && build.getDefinition().get("onSuccess") instanceof List<?> targets) {
            data.put("followupsPending", followups.size() < targets.size()
                    || followups.stream().anyMatch(link -> "PENDING".equals(link.get("state"))
                            || link.containsKey("queueUrl")));
        }
        var previous = upstream(run);
        if (previous != null) {
            data.put("upstream", Map.of("item", previous.getParent().getFullName(),
                    "number", previous.getNumber(), "url", previous.getUrl()));
        }
        data.put("logUrl", run.getUrl() + "logText/progressiveText");
        data.put("downloadUrl", run.getUrl() + "consoleText");
        return HttpResponses.okJSON(data);
    }

    private static boolean readable(WorkflowJob job) {
        return job.getDefinition() instanceof GretlFlow && job.hasPermission(Item.READ);
    }

    private static HttpResponse unavailable() {
        return HttpResponses.errorWithoutStack(404, "Diese GRETL-Ausführung ist nicht verfügbar.");
    }

    private static Map<String, Object> row(
            WorkflowJob job, GretlBuild build, long start, String status, List<Cause> causes) {
        String trigger = causes.stream().findFirst().map(cause -> {
            if (cause instanceof Cause.UserIdCause user) {
                return "Manuell – " + user.getUserName();
            }
            if (cause instanceof TimerTriggerCause) {
                return "Zeitplan";
            }
            if (cause instanceof Cause.UpstreamCause) {
                return "Folgestart";
            }
            return cause.getShortDescription();
        }).orElse("Unbekannt");
        return new LinkedHashMap<>(Map.of(
                "item", job.getFullName(), "name", build.getJobName(), "branch", build.getBranch(),
                "start", start, "status", status, "trigger", trigger));
    }

    private static WorkflowRun upstream(WorkflowRun run) {
        var cause = run.getCause(Cause.UpstreamCause.class);
        if (cause != null) {
            try {
                if (cause.getUpstreamRun() instanceof WorkflowRun origin && readable(origin.getParent())) {
                    return origin;
                }
            } catch (AccessDeniedException e) {
                // The origin link follows native item read permission.
            }
        }
        return null;
    }

    private static Map<String, Object> runRow(WorkflowRun run, GretlBuild build, String waiting, boolean reviewing) {
        Result result = run.getResult();
        boolean building = run.isBuilding();
        String status = building && reviewing ? "REVIEW"
                : building && waiting != null ? "QUEUED"
                : building || result == null ? "RUNNING" : result.toString();
        var job = run.getParent();
        var row = row(job, build, run.getStartTimeInMillis(), status, run.getCauses());
        row.put("number", run.getNumber());
        row.put("url", run.getUrl());
        if (status.equals("QUEUED")) {
            row.put("queueReason", waiting);
        }
        boolean canCancel = building && job.hasPermission(Item.CANCEL);
        row.put("canCancel", canCancel);
        if (canCancel) {
            row.put("cancelUrl", run.getUrl() + "stop");
        }
        return row;
    }

    private static InputStepExecution pendingInput(WorkflowRun run) {
        var action = run.getAction(InputAction.class);
        if (action != null) {
            try {
                return action.getExecutions().stream()
                        .filter(input -> REVIEW_ID.matcher(input.getId()).matches())
                        .findFirst().orElse(null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (TimeoutException e) {
                LOG.fine(() -> "Jenkins lädt die Freigabe für " + run.getExternalizableId());
            }
        }
        return null;
    }

    private static Map<String, Object> approval(WorkflowRun run, GretlBuild build, InputStepExecution execution) {
        var input = execution.getInput();
        var path = run.getUrl() + "input/" + Util.rawEncode(execution.getId()) + "/";
        var parameters = input.getParameters();
        boolean canProceed = false;
        try {
            execution.preSubmissionCheck();
            canProceed = true;
        } catch (Failure | IOException e) {
            // The native input endpoint verifies the submitter again when handling a decision.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Map<String, Object> approval = new LinkedHashMap<>(Map.of(
                "id", execution.getId(),
                "message", input.getMessage(),
                "submitters", input.getSubmitter(),
                "repeat", parameters.stream().anyMatch(parameter -> parameter.getName().equals("gretlDecision")),
                "comment", parameters.stream().anyMatch(parameter -> parameter.getName().equals("gretlComment")),
                "proceedUrl", path + (parameters.isEmpty() ? "proceedEmpty" : "proceed"),
                "abortUrl", path + "abort",
                "canProceed", canProceed,
                "canAbort", canProceed || !Jenkins.get().isUseSecurity() || run.getParent().hasPermission(Item.CANCEL)));
        var id = REVIEW_ID.matcher(execution.getId());
        if (id.matches() && build.getDefinition().get("steps") instanceof List<?> steps) {
            int stepIndex = Integer.parseInt(id.group(1)) - 1;
            if (stepIndex < steps.size() && steps.get(stepIndex) instanceof Map<?, ?> step
                    && step.get("review") instanceof Map<?, ?> review
                    && review.get("timeoutSeconds") instanceof Integer seconds) {
                approval.put("timeoutSeconds", seconds);
            }
        }
        return approval;
    }

    private static Map<String, String> waitingReasons(Queue.Item[] queue) {
        Map<String, String> reasons = new HashMap<>();
        for (Queue.Item entry : queue) {
            if (entry.task instanceof PlaceholderTask task
                    && task.getOwnerTask() instanceof WorkflowJob job
                    && readable(job)
                    && task.getOwnerExecutable() instanceof WorkflowRun run) {
                reasons.putIfAbsent(run.getExternalizableId(), queueReason(entry));
            }
        }
        return reasons;
    }

    private static String queueReason(Queue.Item item) {
        String reason = item.getWhy();
        return reason == null || reason.isBlank() ? "Wartet in der Jenkins-Queue." : reason;
    }

    private static List<Map<String, String>> parameters(GretlBuild build) {
        Map<String, String> labels = new HashMap<>();
        var definition = build.getDefinition();
        if (definition != null && definition.get("parameters") instanceof List<?> parameters) {
            for (Object entry : parameters) {
                if (entry instanceof Map<?, ?> parameter
                        && parameter.get("id") instanceof String id
                        && parameter.get("label") instanceof String label) {
                    labels.put(id, label);
                }
            }
        }
        return build.getValues().entrySet().stream()
                .map(value -> Map.of("label", labels.getOrDefault(value.getKey(), value.getKey()),
                        "value", value.getValue()))
                .toList();
    }

    private static List<Map<String, String>> artifacts(WorkflowRun run) {
        if (Functions.isArtifactsPermissionEnabled() && !run.hasPermission(Run.ARTIFACTS)) {
            return List.of();
        }
        return run.getArtifacts().stream()
                .map(artifact -> Map.of(
                        "name", artifact.getDisplayPath(),
                        "url", run.getUrl() + "artifact/" + artifact.getHref()))
                .toList();
    }

    private static List<Map<String, String>> stages(WorkflowRun run) {
        var execution = run.getExecution();
        if (execution == null) {
            return List.of();
        }
        List<FlowNode> starts = new ArrayList<>();
        Map<String, Result> failures = new HashMap<>();
        for (FlowNode node : new FlowGraphWalker(execution)) {
            if (isStage(node)) {
                starts.add(node);
            }
            var error = node.getError();
            if (error != null) {
                FlowNode stage = stageFor(node);
                if (stage != null) {
                    Result result = error.getError() instanceof FlowInterruptedException interrupted
                            ? interrupted.getResult() : Result.FAILURE;
                    failures.merge(stage.getId(), result, (first, second) -> first.combine(second));
                }
            }
        }
        // This pipeline runs stages sequentially. The graph walker starts at the current heads.
        Collections.reverse(starts);
        return starts.stream().map(stage -> {
            Result failure = failures.get(stage.getId());
            String status = failure != null ? failure.toString() : stage.isActive() ? "RUNNING" : "SUCCESS";
            return Map.of("name", stage.getDisplayName(), "status", status);
        }).toList();
    }

    private static boolean isStage(FlowNode node) {
        if (!(node instanceof BlockStartNode) || !(node instanceof StepNode step)
                || node.getAction(LabelAction.class) == null) {
            return false;
        }
        var descriptor = step.getDescriptor();
        return descriptor != null && "stage".equals(descriptor.getFunctionName());
    }

    private static FlowNode stageFor(FlowNode node) {
        if (isStage(node)) {
            return node;
        }
        if (node instanceof BlockEndNode<?> end && isStage(end.getStartNode())) {
            return end.getStartNode();
        }
        for (FlowNode enclosing : node.iterateEnclosingBlocks()) {
            if (isStage(enclosing)) {
                return enclosing;
            }
        }
        return null;
    }
}
