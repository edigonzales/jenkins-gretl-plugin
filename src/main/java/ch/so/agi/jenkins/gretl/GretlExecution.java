package ch.so.agi.jenkins.gretl;

import static ch.so.agi.jenkins.gretl.GretlConfiguration.allowsBranch;
import static ch.so.agi.jenkins.gretl.JobDefinition.error;

import ch.so.agi.jenkins.gretl.GretlConfiguration.ExecutionDefaults;
import ch.so.agi.jenkins.gretl.GretlConfiguration.ProcessingDatabase;
import ch.so.agi.jenkins.gretl.GretlConfiguration.Profile;
import ch.so.agi.jenkins.gretl.GretlConfiguration.ResourceLimits;
import com.fasterxml.jackson.databind.JsonNode;
import hudson.model.labels.LabelAtom;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import jenkins.model.Jenkins;
import org.jenkins.plugins.lockableresources.LockableResourcesManager;

/** The approved runtime settings for one start. GretlBuild persists the values needed by the pipeline. */
record GretlExecution(Profile profile, ProcessingDatabase database, String notificationTo, List<String> lockResources,
                      List<String> environment) {
    private static final ExecutionDefaults NO_DEFAULTS = new ExecutionDefaults(null, null, null, null);
    private static final ResourceLimits NO_LIMITS = new ResourceLimits(null, null);

    static GretlExecution resolve(String path, String branch, JsonNode definition, GretlConfiguration config) {
        String profileName = definition.path("profile").asText();
        Profile profile = config.getProfiles().stream()
                .filter(candidate -> candidate.getName().equals(profileName))
                .findFirst().orElseThrow(() -> error(path, "profile", "Das Profil „" + profileName + "“ ist nicht zugelassen."));
        if (!allowsBranch(profile.getBranches(), branch)) {
            throw error(path, "profile", "Das Profil „" + profileName + "“ ist für diesen Branch nicht zugelassen.");
        }
        if (Jenkins.get().getAssignedLabels().contains(LabelAtom.get(profile.getNodeLabel()))) {
            throw error(path, "profile.nodeLabel", "Der Jenkins-Controller darf keine GRETL-Jobs ausführen.");
        }

        ProcessingDatabase database = null;
        if (definition.path("processingDatabase").asBoolean()) {
            database = config.getProcessingDatabase();
            if (database == null || !allowsBranch(database.getBranches(), branch)) {
                throw error(path, "processingDatabase", "Für diesen Branch ist keine Processing-DB freigegeben.");
            }
        }

        var locks = new TreeSet<String>();
        var mounts = new ArrayList<String>();
        var volumes = config.getVolumes();
        for (JsonNode requested : definition.path("volumes")) {
            String alias = requested.asText();
            var volume = volumes.stream()
                    .filter(candidate -> candidate.getAlias().equals(alias) && allowsBranch(candidate.getBranches(), branch))
                    .findFirst().orElseThrow(() -> error(path, "volumes", "Das Volume „" + alias + "“ ist nicht freigegeben."));
            mounts.add("type=volume,source=" + volume.getName() + ",target=/gretl-volumes/" + alias
                    + ",volume-nocopy" + (volume.getReadOnly() ? ",readonly" : ""));
            if (volume.getLockResource() != null) {
                locks.add(volume.getLockResource());
            }
        }

        var defaults = Objects.requireNonNullElse(config.getDefaults(), NO_DEFAULTS);
        var overrides = Objects.requireNonNullElse(profile.getDefaults(), NO_DEFAULTS);
        var limits = Objects.requireNonNullElse(config.getLimits(), NO_LIMITS);
        JsonNode requested = definition.path("execution");
        Integer cpus = size(path, requested, "cpus", overrides.getCpus(), defaults.getCpus(), limits.getCpus());
        Integer memory = size(path, requested, "memoryMiB", overrides.getMemoryMiB(), defaults.getMemoryMiB(), limits.getMemoryMiB());

        String notification = requested.path("notification").asText(
                overrides.getNotification() != null ? overrides.getNotification() : defaults.getNotification());
        String notificationTo = null;
        if (notification != null) {
            notificationTo = config.getNotifications().stream()
                    .filter(candidate -> candidate.getAlias().equals(notification) && allowsBranch(candidate.getBranches(), branch))
                    .findFirst().orElseThrow(() -> error(path, "execution.notification", "Diese Benachrichtigung ist nicht freigegeben."))
                    .getTo();
        }

        // A job can add a lock. It cannot override the locks required by administration or a volume.
        var approvedLocks = config.getLocks();
        for (String lock : new String[] {defaults.getLockResource(), overrides.getLockResource(),
                requested.path("lockResource").asText(null)}) {
            if (lock != null) {
                if (approvedLocks.stream().noneMatch(candidate -> candidate.getName().equals(lock)
                        && allowsBranch(candidate.getBranches(), branch))) {
                    throw error(path, "execution.lockResource", "Die Sperre „" + lock + "“ ist nicht freigegeben.");
                }
                locks.add(lock);
            }
        }
        if (!locks.isEmpty()) {
            var declared = new ArrayList<>(LockableResourcesManager.get().getResources());
            for (String lock : locks) {
                if (declared.stream().noneMatch(candidate -> candidate.getName().equals(lock)
                        && !candidate.isEphemeral() && !candidate.isNodeResource())) {
                    throw error(path, "lockResource", "Die Jenkins-Sperre „" + lock + "“ ist nicht eingerichtet.");
                }
            }
        }

        return new GretlExecution(profile, database, notificationTo, List.copyOf(locks), List.of(
                "GRETL_CPUS=" + Objects.toString(cpus, ""),
                "GRETL_MEMORY_MIB=" + Objects.toString(memory, ""),
                "GRETL_VOLUME_MOUNTS=" + String.join(" ", mounts)));
    }

    private static Integer size(String path, JsonNode requested, String field, Integer override, Integer defaultValue,
            Integer limit) {
        Integer value = override == null ? defaultValue : override;
        if (requested.has(field)) {
            if (limit == null) {
                throw error(path, "execution." + field, "Der Job benötigt eine administrativ konfigurierte Obergrenze.");
            }
            value = requested.get(field).intValue();
        }
        if (limit != null && value != null && value > limit) {
            throw error(path, "execution." + field, "Der Wert überschreitet die Obergrenze von " + limit + ".");
        }
        return value == null ? limit : value;
    }
}
