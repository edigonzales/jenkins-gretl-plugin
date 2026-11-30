package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.BulkChange;
import hudson.model.Item;
import hudson.model.TaskListener;
import hudson.plugins.git.GitException;
import hudson.plugins.git.extensions.impl.CloneOption;
import hudson.security.ACL;
import hudson.tasks.LogRotator;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import jenkins.model.Jenkins;
import jenkins.plugins.git.AbstractGitSCMSource.SCMRevisionImpl;
import jenkins.plugins.git.GitBranchSCMHead;
import jenkins.plugins.git.GitBranchSCMRevision;
import jenkins.plugins.git.GitSCMSource;
import jenkins.plugins.git.traits.BranchDiscoveryTrait;
import jenkins.plugins.git.traits.CloneOptionTrait;
import jenkins.plugins.git.traits.RefSpecsSCMSourceTrait;
import jenkins.scm.api.SCMFile;
import jenkins.scm.api.SCMFileSystem;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMHeadObserver;
import jenkins.scm.api.SCMRevision;
import org.apache.commons.codec.binary.Base32;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.properties.DisableConcurrentBuildsJobProperty;

final class GretlCatalog {
    private static final Base32 ITEM_ID = new Base32();
    private static final String ITEM_PREFIX = "gretl-";
    private static final Pattern JOB_PATH = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*(?:/[A-Za-z0-9][A-Za-z0-9_-]*)*");

    private GretlCatalog() {}

    static boolean validJobPath(String path) {
        return path != null && path.length() <= 100 && JOB_PATH.matcher(path).matches();
    }

    private static GitSCMSource source(String url, String credentialsId) {
        var source = new GitSCMSource(url);
        source.setCredentialsId(credentialsId);
        return source;
    }

    static hudson.scm.SCM checkout(String url, String credentialsId, String branch, String revision) {
        var source = source(url, credentialsId);
        var cloneOptions = new CloneOption(false, true, null, 10);
        cloneOptions.setHonorRefspec(true);
        // Jenkins expands variables in refspecs. Fetch heads without interpolating a literal dollar sign.
        String refBranch = branch.contains("$") ? "*" : branch;
        source.setTraits(List.of(
                new RefSpecsSCMSourceTrait("+refs/heads/" + refBranch + ":refs/remotes/@{remote}/" + refBranch),
                new CloneOptionTrait(cloneOptions)));
        var head = new GitBranchSCMHead(branch);
        return source.build(head, new GitBranchSCMRevision(head, revision));
    }

    static Snapshot open(GretlConfiguration config, String branch, String pinnedRevision)
            throws IOException, InterruptedException {
        return branchHeads(config).open(branch, pinnedRevision);
    }

    static BranchHeads branchHeads(GretlConfiguration config) throws IOException, InterruptedException {
        var source = source(config.getSourceUrl(), config.getSourceCredentialsId());
        source.setTraits(List.of(new BranchDiscoveryTrait()));
        return new BranchHeads(source, source.fetch(SCMHeadObserver.collect(), TaskListener.NULL).result());
    }

    record BranchHeads(GitSCMSource source, Map<SCMHead, SCMRevision> revisions) {
        List<String> available(GretlConfiguration config) {
            if (!config.discoversBranches()) {
                return config.getBranches().stream()
                        .filter(branch -> revisions.get(new GitBranchSCMHead(branch)) instanceof SCMRevisionImpl)
                        .toList();
            }
            return revisions.entrySet().stream()
                    .filter(entry -> entry.getKey() instanceof GitBranchSCMHead
                            && entry.getValue() instanceof SCMRevisionImpl)
                    .map(entry -> entry.getKey().getName()).sorted().toList();
        }

        Snapshot open(String branch, String pinnedRevision) throws IOException, InterruptedException {
            var head = new GitBranchSCMHead(branch);
            if (!(revisions.get(head) instanceof SCMRevisionImpl tip)) {
                return null;
            }
            var revision = pinnedRevision == null ? tip : new GitBranchSCMRevision(head, pinnedRevision);
            SCMFileSystem files = SCMFileSystem.of(source, head, revision);
            if (files == null) {
                throw new IOException("Die Git-Revision ist nicht verfügbar.");
            }
            return new Snapshot(source, branch, revision.getHash(), files);
        }
    }

    record Snapshot(GitSCMSource source, String branch, String revision, SCMFileSystem files)
            implements AutoCloseable {
        @Override
        public void close() throws IOException {
            files.close();
        }

        boolean exists(String path) throws IOException, InterruptedException {
            return files.child(path).child("job.yaml").isFile();
        }

        JsonNode definition(String path) throws IOException, InterruptedException {
            if (itemName(source.getRemote(), branch, path).length() > 245) {
                throw JobDefinition.error(path, "Jobpfad", "Quelle, Branch und Jobpfad sind zusammen zu lang.");
            }
            var directory = files.child(path);
            if (!directory.child("build.gradle").isFile()) {
                throw JobDefinition.error(path, "build.gradle", "Die Gradle-Datei fehlt.");
            }
            try (InputStream content = directory.child("job.yaml").content()) {
                return JobDefinition.read(path, content);
            }
        }

        private List<String> readStartGroups(String path) throws IOException, InterruptedException {
            try {
                return startGroups(definition(path));
            } catch (IllegalArgumentException invalid) {
                return List.of();
            }
        }

        WorkflowJob candidate(String path) throws IOException {
            return GretlCatalog.candidate(itemName(source.getRemote(), branch, path));
        }

        JobAccess access(String path, WorkflowJob candidate, GretlConfiguration config)
                throws IOException, InterruptedException {
            JsonNode definition = null;
            IllegalArgumentException invalid = null;
            try {
                definition = definition(path);
            } catch (IllegalArgumentException e) {
                invalid = e;
            }
            var groups = startGroups(definition);
            if (candidate.getDefinition() instanceof GretlFlow) {
                refreshStartGroups(candidate, config, branch, path, groups);
                return new JobAccess(candidate.getACL(), definition, invalid);
            }
            return new JobAccess(GretlStartGroups.addGroups(candidate.getACL(), groups), definition, invalid);
        }

        WorkflowJob provision(String path, JsonNode definition, GretlConfiguration config)
                throws IOException, InterruptedException {
            var item = GretlCatalog.provision(itemName(source.getRemote(), branch, path));
            refreshStartGroups(item, config, branch, path, startGroups(definition));
            return item;
        }

        GretlExecution execution(String path, JsonNode definition, GretlConfiguration config) {
            return GretlExecution.resolve(path, branch, definition, config);
        }

        List<Map<String, Object>> catalog(GretlConfiguration config) throws IOException, InterruptedException {
            var entries = new ArrayList<Map<String, Object>>();
            for (String path : paths()) {
                var entry = entry(path, config);
                if (entry != null) {
                    entries.add(entry);
                }
            }
            entries.sort(Comparator.comparing(entry -> (String) entry.get("path")));
            return entries;
        }

        List<String> paths() throws IOException, InterruptedException {
            var paths = new ArrayList<String>();
            collectPaths(files.getRoot(), paths);
            return paths;
        }

        private void collectPaths(SCMFile directory, List<String> paths)
                throws IOException, InterruptedException {
            for (SCMFile child : directory.children()) {
                String path = child.getPath();
                if (!validJobPath(path) || !child.isDirectory()) {
                    continue;
                }
                if (child.child("job.yaml").isFile()) {
                    paths.add(path);
                }
                collectPaths(child, paths);
            }
        }

        private Map<String, Object> entry(String path, GretlConfiguration config)
                throws InterruptedException {
            WorkflowJob candidate;
            try {
                candidate = candidate(path);
            } catch (IOException collision) {
                // A foreign item with the reserved name determines visibility by its own native ACL.
                Item occupyingItem;
                try (var ignored = ACL.as2(ACL.SYSTEM2)) {
                    occupyingItem = Jenkins.get().getItem(itemName(source.getRemote(), branch, path));
                }
                return occupyingItem == null || !occupyingItem.hasPermission(Item.READ) ? null : Map.of(
                        "path", path, "error", "Der interne Jenkins-Itemname ist bereits belegt.");
            }
            try {
                var access = access(path, candidate, config);
                if (!access.acl().hasPermission(Item.READ)) {
                    return null;
                }
                var definition = access.checkedDefinition();
                execution(path, definition, config);
                WorkflowJob nativeJob = provision(path, definition, config);
                if (!nativeJob.hasPermission(Item.READ)) {
                    return null;
                }
                return Map.of(
                        "path", path,
                        "name", definition.get("name").asText(),
                        "description", definition.get("description").asText(),
                        "tags", JobDefinition.snapshot(definition).getOrDefault("tags", List.of()),
                        "canBuild", nativeJob.hasPermission(Item.BUILD));
            } catch (IllegalArgumentException invalid) {
                return Map.of("path", path, "error", invalid.getMessage());
            } catch (IOException unavailable) {
                return !candidate.hasPermission(Item.READ) ? null
                        : Map.of("path", path, "error", "Dieser GRETL-Job ist momentan nicht verfügbar.");
            }
        }

    }

    record JobAccess(ACL acl, JsonNode definition, IllegalArgumentException invalid) {
        JsonNode checkedDefinition() {
            if (invalid != null) {
                throw invalid;
            }
            return definition;
        }
    }

    private static List<String> startGroups(JsonNode definition) {
        var groups = new ArrayList<String>();
        if (definition != null) {
            definition.path("authorization").path("startGroups").forEach(group -> groups.add(group.asText()));
        }
        return groups;
    }

    private static List<String> configuredGroups(WorkflowJob item) {
        var property = item.getProperty(GretlStartGroups.class);
        return property == null ? List.of() : property.groups;
    }

    private static void refreshStartGroups(WorkflowJob item, GretlConfiguration config, String branch, String path,
            List<String> observed) throws IOException, InterruptedException {
        synchronized (item) {
            if (configuredGroups(item).equals(observed)) {
                return;
            }
            // A catalog or follow-up may hold an older snapshot. Confirm a changed ACL at the current branch head.
            try (var head = open(config, branch, null)) {
                if (head == null || !head.exists(path) || !item.getName().equals(itemName(head.source().getRemote(), branch, path))) {
                    return;
                }
                var groups = head.readStartGroups(path);
                if (configuredGroups(item).equals(groups)) {
                    return;
                }
                var previous = item.getProperty(GretlStartGroups.class);
                try (var write = new BulkChange(item)) {
                    item.removeProperty(GretlStartGroups.class);
                    if (!groups.isEmpty()) {
                        item.addProperty(new GretlStartGroups(groups));
                    }
                    write.commit();
                } catch (IOException failure) {
                    try (var rollback = new BulkChange(item)) {
                        item.removeProperty(GretlStartGroups.class);
                        if (previous != null) {
                            item.addProperty(previous);
                        }
                    }
                    throw failure;
                }
            }
        }
    }

    static void reconcileStartGroups(GretlConfiguration config, TaskListener listener)
            throws IOException, InterruptedException {
        var branches = new LinkedHashMap<String, Map<String, WorkflowJob>>();
        for (var item : Jenkins.get().getItems(WorkflowJob.class)) {
            var name = item.getName();
            if (!(item.getDefinition() instanceof GretlFlow) || !name.startsWith(ITEM_PREFIX)) {
                continue;
            }
            // The existing item name already encodes its identity, including for items created before startGroups.
            var identity = new String(ITEM_ID.decode(name.substring(ITEM_PREFIX.length())), StandardCharsets.UTF_8)
                    .split("\\x00", -1);
            if (identity.length == 3 && config.getSourceUrl().equals(identity[0]) && config.allowsBranch(identity[1])
                    && validJobPath(identity[2]) && name.equals(itemName(identity[0], identity[1], identity[2]))) {
                branches.computeIfAbsent(identity[1], ignored -> new LinkedHashMap<>()).put(identity[2], item);
            }
        }
        if (branches.isEmpty()) {
            return;
        }
        var heads = branchHeads(config);
        for (var branch : branches.entrySet()) {
            try (var head = heads.open(branch.getKey(), null)) {
                if (head != null) {
                    for (var job : branch.getValue().entrySet()) {
                        if (head.exists(job.getKey())) {
                            refreshStartGroups(job.getValue(), config, branch.getKey(), job.getKey(),
                                    head.readStartGroups(job.getKey()));
                        }
                    }
                }
            } catch (IOException | GitException unavailable) {
                listener.error("Die GRETL-Startgruppen für den Branch %s konnten nicht abgeglichen werden.", branch.getKey());
            }
        }
    }

    static String itemName(String source, String branch, String path) {
        String identity = source + '\0' + branch + '\0' + path;
        return ITEM_PREFIX + ITEM_ID.encodeAsString(identity.getBytes(StandardCharsets.UTF_8))
                .replace("=", "")
                .toLowerCase(Locale.ROOT);

    }

    static WorkflowJob managedItem(String name) throws IOException {
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            var existing = Jenkins.get().getItem(name);
            if (existing instanceof WorkflowJob managed && managed.getDefinition() instanceof GretlFlow) {
                return managed;
            }
            if (existing != null) {
                throw new IOException("Der interne Jenkins-Itemname ist bereits belegt.");
            }
            return null;
        }
    }

    static WorkflowJob candidate(String name) throws IOException {
        WorkflowJob existing = managedItem(name);
        return existing == null ? new WorkflowJob(Jenkins.get(), name) : existing;
    }

    static synchronized WorkflowJob provision(String name) throws IOException {
        WorkflowJob existing = managedItem(name);
        try (var ignored = ACL.as2(ACL.SYSTEM2)) {
            WorkflowJob item = existing;
            if (item == null) {
                item = Jenkins.get().createProject(WorkflowJob.class, name);
                item.setDefinition(new GretlFlow());
            }
            if (item.getBuildDiscarder() == null) {
                item.setBuildDiscarder(new LogRotator(-1, GretlConfiguration.get().getRetainedBuilds(), -1, -1));
            }
            if (item.getProperty(DisableConcurrentBuildsJobProperty.class) == null) {
                item.addProperty(new DisableConcurrentBuildsJobProperty());
            }
            return item;
        }
    }
}
