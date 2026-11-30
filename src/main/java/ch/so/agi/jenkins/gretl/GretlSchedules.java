package ch.so.agi.jenkins.gretl;

import hudson.Extension;
import hudson.init.InitMilestone;
import hudson.model.AsyncPeriodicWork;
import hudson.model.Item;
import hudson.model.TaskListener;
import hudson.plugins.git.GitException;
import hudson.scheduler.CronTabList;
import hudson.scheduler.Hash;
import hudson.security.ACL;
import hudson.triggers.TimerTrigger.TimerTriggerCause;
import java.io.IOException;
import java.util.Calendar;
import jenkins.model.Jenkins;

@Extension
public final class GretlSchedules extends AsyncPeriodicWork {
    public GretlSchedules() {
        super("GRETL-Zeitpläne");
    }

    @Override
    public long getRecurrencePeriod() {
        return MIN;
    }

    @Override
    public long getInitialDelay() {
        return MIN - Math.floorMod(System.currentTimeMillis(), MIN);
    }

    @Override
    protected void execute(TaskListener listener) throws IOException, InterruptedException {
        if (Jenkins.get().getInitLevel() != InitMilestone.COMPLETED) {
            return;
        }
        Calendar slot = Calendar.getInstance();
        var config = GretlConfiguration.get();
        if (config.getSourceUrl() == null) {
            return;
        }
        try {
            schedule(config, slot, listener);
        } finally {
            try {
                GretlCatalog.reconcileStartGroups(config, listener);
            } catch (IOException | GitException unavailable) {
                listener.error("Die GRETL-Startgruppen konnten nicht mit der Git-Quelle abgeglichen werden.");
            }
        }
    }

    private static void schedule(GretlConfiguration config, Calendar slot, TaskListener listener)
            throws IOException, InterruptedException {
        var scheduleBranches = config.getScheduleBranches();
        if (config.getAutomationUser() == null || scheduleBranches.isEmpty() || config.getScheduleProfiles().isEmpty()) {
            return;
        }
        try (var ignored = ACL.as2(GretlAutomation.authentication(config))) {
            GretlCatalog.BranchHeads heads;
            try {
                heads = GretlCatalog.branchHeads(config);
            } catch (IOException | GitException unavailable) {
                listener.error("Die Git-Quelle für die GRETL-Zeitpläne konnte nicht gelesen werden.");
                return;
            }
            for (String branch : scheduleBranches) {
                if (!config.allowsBranch(branch)) {
                    continue;
                }
                try (var snapshot = heads.open(branch, null)) {
                    if (snapshot != null) {
                        for (String job : snapshot.paths()) {
                            schedule(snapshot, job, config, slot, listener);
                        }
                    }
                } catch (IOException | GitException unavailable) {
                    listener.error("Die GRETL-Zeitpläne für den Branch %s konnten nicht gelesen werden.", branch);
                }
            }
        }
    }

    private static void schedule(GretlCatalog.Snapshot snapshot, String job, GretlConfiguration config,
            Calendar slot, TaskListener listener) throws InterruptedException {
        try {
            var candidate = snapshot.candidate(job);
            if (!candidate.hasPermission(Item.READ) || !candidate.hasPermission(Item.BUILD)) {
                return;
            }
            var definition = snapshot.definition(job);
            var schedule = definition.get("schedule");
            if (schedule == null || !config.getScheduleProfiles().contains(definition.path("profile").asText())) {
                return;
            }
            var cron = CronTabList.create(schedule.path("cron").asText(), Hash.from(candidate.getFullName()));
            if (!cron.check(slot)) {
                return;
            }
            var execution = snapshot.execution(job, definition, config);
            var values = GretlAutomation.literals(schedule.path("parameters"));
            long minute = Math.floorDiv(slot.getTimeInMillis(), MIN);
            String key = "schedule\0" + snapshot.source().getRemote() + '\0'
                    + snapshot.branch() + '\0' + job + '\0' + minute;
            String startId = GretlAutomation.startId(key);
            long queueId = GretlAutomation.enqueue(snapshot, job, definition, execution, values, startId,
                    new TimerTriggerCause());
            listener.getLogger().printf("GRETL-Zeitplan %s · %s · Queue #%d%n", snapshot.branch(), job, queueId);
        } catch (IOException | IllegalArgumentException | GitException invalid) {
            listener.error("GRETL-Zeitplan %s · %s konnte nicht starten. %s", snapshot.branch(), job, invalid.getMessage());
        }
    }
}
