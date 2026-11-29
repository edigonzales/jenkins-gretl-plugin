package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.model.Item;
import hudson.model.TaskListener;
import hudson.model.labels.LabelAtom;
import hudson.tasks.LogRotator;
import hudson.plugins.git.extensions.impl.CloneOption;
import hudson.security.ACL;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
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

        WorkflowJob candidate(String path) throws IOException {
            return GretlCatalog.candidate(itemName(source.getRemote(), branch, path));
        }

        GretlConfiguration.Profile profile(String path, JsonNode definition, GretlConfiguration config) {
            var profile = JobDefinition.profile(path, branch, definition, config.getProfiles());
            if (Jenkins.get().getAssignedLabels().contains(LabelAtom.get(profile.getNodeLabel()))) {
                throw JobDefinition.error(path, "nodeLabel", "Der Jenkins-Controller darf keine GRETL-Jobs ausführen.");
            }
            return profile;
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
            if (!candidate.hasPermission(Item.READ)) {
                return null;
            }
            try {
                var definition = definition(path);
                profile(path, definition, config);
                WorkflowJob nativeJob = provision(candidate.getName());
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
                return Map.of("path", path, "error", "Dieser GRETL-Job ist momentan nicht verfügbar.");
            }
        }

    }

    static String itemName(String source, String branch, String path) {
        String identity = source + '\0' + branch + '\0' + path;
        return "gretl-" + ITEM_ID.encodeAsString(identity.getBytes(StandardCharsets.UTF_8))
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
