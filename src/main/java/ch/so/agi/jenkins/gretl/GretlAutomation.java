package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.Extension;
import hudson.model.Cause;
import hudson.model.CauseAction;
import hudson.model.InvisibleAction;
import hudson.model.Item;
import hudson.model.Result;
import hudson.model.listeners.ItemListener;
import hudson.model.listeners.RunListener;
import hudson.plugins.git.GitException;
import hudson.scheduler.CronTabList;
import hudson.security.ACL;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import jenkins.util.Timer;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

public final class GretlAutomation {
    private static final Logger LOG = Logger.getLogger(GretlAutomation.class.getName());
    private static final int MAX_DEPENDENCIES = 64;

    private GretlAutomation() {}

    static void validate(String path, JsonNode definition) throws IOException {
        if (definition.has("schedule")) {
            var schedule = definition.get("schedule");
            try {
                CronTabList.create(schedule.get("cron").asText());
            } catch (IllegalArgumentException e) {
                throw JobDefinition.error(path, "schedule.cron", "Ungültiger Jenkins-Zeitplan: " + e.getMessage());
            }
            bind(path, definition, literals(schedule.path("parameters")));
        }
        Set<String> targets = new HashSet<>();
        Set<String> inputIds = new HashSet<>();
        for (JsonNode parameter : definition.path("parameters")) {
            if (!parameter.get("type").asText().equals("file")) {
                inputIds.add(parameter.get("id").asText());
            }
        }
        for (JsonNode target : definition.path("onSuccess")) {
            String job = target.get("job").asText();
            if (!targets.add(job)) {
                throw JobDefinition.error(path, "onSuccess", "Der Folgejob „" + job + "“ ist mehrfach angegeben.");
            }
            for (var mapping : target.path("parameters").properties()) {
                if (mapping.getValue().has("from") && !inputIds.contains(mapping.getValue().get("from").asText())) {
                    throw JobDefinition.error(path, "onSuccess.parameters." + mapping.getKey(),
                            "from benötigt eine deklarierte Eingabe ohne Datei.");
                }
            }
        }
    }

    static Map<String, String> literals(JsonNode parameters) {
        Map<String, String> values = new LinkedHashMap<>();
        for (var parameter : parameters.properties()) {
            values.put(parameter.getKey(), parameter.getValue().asText());
        }
        return values;
    }

    static void checkAcyclic(GretlCatalog.Snapshot snapshot, String path, JsonNode definition)
            throws IOException, InterruptedException {
        try {
            checkAcyclic(snapshot, path, definition, new HashSet<>(), new HashSet<>());
        } catch (IllegalArgumentException e) {
            throw JobDefinition.error(path, "onSuccess", e.getMessage());
        }
    }

    private static void checkAcyclic(
            GretlCatalog.Snapshot snapshot, String path, JsonNode definition, Set<String> active, Set<String> visited)
            throws IOException, InterruptedException {
        if (!visited.add(path)) {
            return;
        }
        if (visited.size() > MAX_DEPENDENCIES) {
            throw new IllegalArgumentException("Zu viele abhängige Jobdefinitionen.");
        }
        active.add(path);
        for (JsonNode child : definition.path("onSuccess")) {
            String target = child.get("job").asText();
            if (active.contains(target)) {
                throw new IllegalArgumentException("Die Folgejobs bilden einen Zyklus.");
            }
            if (!visited.contains(target) && snapshot.exists(target)) {
                JsonNode targetDefinition;
                try {
                    targetDefinition = snapshot.definition(target);
                } catch (IllegalArgumentException e) {
                    // An invalid target is reported as a follow-up error after the originating run.
                    continue;
                }
                checkAcyclic(snapshot, target, targetDefinition, active, visited);
            }
        }
        active.remove(path);
    }

    static Authentication authentication(GretlConfiguration config) throws IOException {
        if (config.getAutomationUser() == null) {
            throw new IOException("Für automatische Starts ist kein Jenkins-Benutzer freigegeben.");
        }
        Jenkins jenkins = Jenkins.get();
        try {
            var user = jenkins.getSecurityRealm().loadUserByUsername2(config.getAutomationUser());
            var auth = UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities());
            if (!user.isEnabled() || !user.isAccountNonLocked() || !user.isAccountNonExpired()
                    || jenkins.getACL().hasPermission2(auth, Jenkins.ADMINISTER)
                    || !jenkins.getACL().hasPermission2(auth, Jenkins.READ)) {
                throw new IOException("Das Automationskonto benötigt einen aktiven Jenkins-Zugang ohne Administrationsrechte.");
            }
            return auth;
        } catch (UsernameNotFoundException e) {
            throw new IOException("Das Automationskonto ist im Jenkins Security Realm nicht verfügbar.");
        }
    }

    static long enqueue(
            GretlCatalog.Snapshot snapshot, String job, JsonNode definition, GretlExecution execution,
            Map<String, String> values, String startId, Cause cause) throws IOException, InterruptedException {
        var candidate = snapshot.candidate(job);
        requireBuild(candidate);
        checkAcyclic(snapshot, job, definition);
        var inputs = bind(job, definition, values);
        WorkflowJob item = snapshot.provision(job, definition, GretlConfiguration.get());
        requireBuild(item);
        var build = new GretlBuild(snapshot.source(), snapshot.branch(), snapshot.revision(), job, definition,
                execution, GretlFlow.pluginVersion(), startId, inputs);
        synchronized (item) {
            long existing = GretlBuild.findQueueId(item, startId, 0);
            if (existing > 0) {
                return existing;
            }
            var queued = Jenkins.get().getQueue().schedule2(item, 0, build, new CauseAction(cause)).getItem();
            if (queued == null) {
                throw new IOException("Jenkins hat die Einreihung abgelehnt.");
            }
            return queued.getId();
        }
    }

    private static void requireBuild(WorkflowJob job) throws IOException {
        if (!job.hasPermission(Item.READ) || !job.hasPermission(Item.BUILD)) {
            throw new IOException("Das Automationskonto hat kein Lese- und Startrecht für den Zieljob.");
        }
    }

    private static JobInputs.Bound bind(String path, JsonNode definition, Map<String, String> values)
            throws IOException {
        return JobInputs.bind(path, definition, new GretlSubmission(null, values, Map.of(), Map.of(), null));
    }

    static String startId(String identity) {
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public static void dispatch(WorkflowRun run) throws IOException, InterruptedException {
        var build = run.getAction(GretlBuild.class);
        var definition = build == null ? null : build.getDefinition();
        if (definition == null || run.isBuilding() || run.getResult() != Result.SUCCESS
                || !(definition.get("onSuccess") instanceof List<?> targets)) {
            return;
        }
        synchronized (run) {
            var actions = run.getAction(Followups.class);
            if (actions == null) {
                actions = new Followups();
                run.addAction(actions);
            }
            for (Object item : targets) {
                if (item instanceof Map<?, ?> target && target.get("job") instanceof String path) {
                    dispatchTarget(run, build, actions, path, target);
                }
            }
        }
    }

    private static void dispatchTarget(
            WorkflowRun run, GretlBuild build, Followups actions, String path, Map<?, ?> target)
            throws IOException, InterruptedException {
        var entry = actions.entries.get(path);
        if (entry != null) {
            if ("PENDING".equals(entry.state) || "UNCONFIRMED".equals(entry.state)) {
                reconcile(run, actions, path, entry);
            }
            return;
        }
        var config = GretlConfiguration.get();
        String key = startId("followup\0" + run.getExternalizableId() + "\0" + path);
        String targetItem = GretlCatalog.itemName(build.getSourceUrl(), build.getBranch(), path);
        long queued = -1;
        try {
            if (!build.getSourceUrl().equals(config.getSourceUrl()) || !config.allowsBranch(build.getBranch())) {
                throw new IOException("Die Quelle oder der Branch ist für Folgestarts nicht mehr freigegeben.");
            }
            try (var ignored = ACL.as2(authentication(config));
                    var snapshot = GretlCatalog.open(config, build.getBranch(), build.getRevision())) {
                if (snapshot == null || !build.getSourceUrl().equals(snapshot.source().getRemote())) {
                    throw new IOException("Der Zieljob fehlt in der Revision des Vorgängers.");
                }
                requireBuild(snapshot.candidate(path));
                if (!snapshot.exists(path)) {
                    throw new IOException("Der Zieljob fehlt in der Revision des Vorgängers.");
                }
                var definition = snapshot.definition(path);
                var execution = snapshot.execution(path, definition, config);
                var values = mappings(build, target.get("parameters"));
                actions.save(run, path, new Followup("PENDING", "Der Folgestart wird eingereiht.", targetItem, key, -1));
                queued = enqueue(snapshot, path, definition, execution, values, key, new Cause.UpstreamCause(run));
            }
        } catch (IllegalArgumentException | AccessDeniedException | GitException | IOException e) {
            if (queued <= 0) {
                String message = e instanceof AccessDeniedException ? "Das Automationskonto darf den Zieljob nicht starten."
                        : e.getMessage();
                actions.save(run, path, new Followup("REJECTED", message, targetItem, key, -1));
                return;
            }
        }
        actions.save(run, path, new Followup("QUEUED", "Jenkins hat den Folgestart eingereiht.", targetItem, key, queued));
    }

    private static Map<String, String> mappings(GretlBuild build, Object configured) {
        Map<String, String> values = new LinkedHashMap<>();
        if (configured instanceof Map<?, ?> parameters) {
            parameters.forEach((id, value) -> {
                if (id instanceof String name && value instanceof Map<?, ?> binding) {
                    if (binding.get("from") instanceof String source) {
                        String input = build.getValues().get(source);
                        if (input != null) {
                            values.put(name, input);
                        }
                    } else if (binding.containsKey("value")) {
                        values.put(name, String.valueOf(binding.get("value")));
                    }
                }
            });
        }
        return values;
    }

    private static void reconcile(WorkflowRun run, Followups actions, String path, Followup previous)
            throws IOException {
        long existing = -1;
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            var job = Jenkins.get().getItemByFullName(previous.item, WorkflowJob.class);
            if (job != null && job.getDefinition() instanceof GretlFlow) {
                existing = GretlBuild.findQueueId(job, previous.startId, run.getStartTimeInMillis());
            }
        }
        if (existing > 0) {
            actions.save(run, path, new Followup("QUEUED", "Jenkins hat den Folgestart eingereiht.",
                    previous.item, previous.startId, existing));
        } else if (!"UNCONFIRMED".equals(previous.state)) {
            actions.save(run, path, new Followup("UNCONFIRMED",
                    "Die Einreihung ist unbestätigt. Der Folgestart wird nicht erneut ausgelöst.",
                    previous.item, previous.startId, -1));
        }
    }

    static List<Map<String, Object>> relatedRuns(WorkflowRun run) {
        var action = run.getAction(Followups.class);
        if (action == null) {
            return List.of();
        }
        List<Map<String, Object>> entries = new ArrayList<>();
        for (var target : action.entries.entrySet()) {
            var link = target.getValue();
            WorkflowJob job;
            try {
                job = GretlCatalog.managedItem(link.item);
            } catch (IOException | AccessDeniedException e) {
                job = null;
            }
            boolean readable = job != null && job.hasPermission(Item.READ);
            String message = link.message;
            if (!readable && !Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                message = job == null ? "Der Zieljob fehlt oder steht nicht zur Verfügung."
                        : "Details zum Zieljob sind hier nicht verfügbar.";
            }
            Map<String, Object> row = new LinkedHashMap<>(Map.of(
                    "job", target.getKey(), "state", link.state, "message", message));
            if (job != null && readable && job.getDefinition() instanceof GretlFlow && link.queueId > 0) {
                row.put("item", job.getFullName());
                row.put("queueId", link.queueId);
                for (WorkflowRun downstream : job.getBuilds()) {
                    if (GretlBuild.matches(downstream.getAction(GretlBuild.class), link.startId)) {
                        row.put("number", downstream.getNumber());
                        row.put("url", downstream.getUrl());
                        break;
                    }
                }
                if (!row.containsKey("number") && Jenkins.get().getQueue().getItems(job).stream()
                        .anyMatch(entry -> entry.getId() == link.queueId)) {
                    row.put("queueUrl", "queue/item/" + link.queueId + "/");
                }
            }
            entries.add(row);
        }
        return entries;
    }

    private static void safelyDispatch(WorkflowRun run) {
        try {
            dispatch(run);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "Folgestarts konnten nicht protokolliert werden für " + run.getExternalizableId(), e);
        }
    }

    @Extension
    public static final class Completed extends RunListener<WorkflowRun> {
        @Override
        public void onFinalized(WorkflowRun run) {
            var build = run.getAction(GretlBuild.class);
            if (build != null && build.getDefinition() != null
                    && run.getResult() == Result.SUCCESS && build.getDefinition().containsKey("onSuccess")) {
                Timer.get().execute(() -> safelyDispatch(run));
            }
        }
    }

    @Extension
    public static final class Restore extends ItemListener {
        @Override
        public void onLoaded() {
            Timer.get().execute(() -> {
                for (WorkflowJob job : Jenkins.get().getAllItems(WorkflowJob.class)) {
                    if (job.getDefinition() instanceof GretlFlow) {
                        for (WorkflowRun run : job.getBuilds()) {
                            safelyDispatch(run);
                        }
                    }
                }
            });
        }
    }

    public static final class Followups extends InvisibleAction {
        private volatile Map<String, Followup> entries = new LinkedHashMap<>();

        void save(WorkflowRun run, String path, Followup state) throws IOException {
            var updated = new LinkedHashMap<>(entries);
            updated.put(path, state);
            entries = updated;
            run.save();
        }
    }

    private static final class Followup {
        private final String state;
        private final String message;
        private final String item;
        private final String startId;
        private final long queueId;

        Followup(String state, String message, String item, String startId, long queueId) {
            this.state = state;
            this.message = message == null ? "Der Folgestart konnte nicht eingereiht werden." : message;
            this.item = item;
            this.startId = startId;
            this.queueId = queueId;
        }
    }
}
