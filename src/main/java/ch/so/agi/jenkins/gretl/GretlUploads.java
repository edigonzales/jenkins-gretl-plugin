package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.Extension;
import hudson.FilePath;
import hudson.Util;
import hudson.model.PeriodicWork;
import hudson.model.Queue;
import hudson.model.listeners.RunListener;
import hudson.model.queue.QueueListener;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;
import org.apache.commons.fileupload2.core.DiskFileItem;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;

final class GretlUploads {
    private static final Logger LOG = Logger.getLogger(GretlUploads.class.getName());

    private GretlUploads() {}

    static String allocate() throws IOException {
        String id = UUID.randomUUID().toString();
        createPrivate(directory(id));
        return id;
    }

    static Path allocateRequest() throws IOException {
        return createPrivate(root().resolve("request-" + UUID.randomUUID()));
    }

    private static Path createPrivate(Path path) throws IOException {
        Files.createDirectories(root());
        if (Files.getFileStore(root()).supportsFileAttributeView(PosixFileAttributeView.class)) {
            return Files.createDirectory(path, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        }
        return Files.createDirectory(path);
    }

    static String store(String job, String id, JsonNode parameter, String uploadId, String original, DiskFileItem item)
            throws IOException {
        if (original.length() > 255 || original.indexOf('/') >= 0 || original.indexOf('\\') >= 0
                || original.chars().anyMatch(Character::isISOControl)) {
            throw JobInputs.error(job, id, "Der Originaldateiname ist unzulässig.");
        }
        int dot = original.lastIndexOf('.');
        String extension = dot > 0 ? original.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        boolean allowed = false;
        for (JsonNode configured : parameter.get("extensions")) {
            if (extension.equals(configured.asText())) {
                allowed = true;
                break;
            }
        }
        if (!allowed) {
            throw JobInputs.error(job, id, "Dieser Dateityp ist nicht zugelassen.");
        }
        if (item.getSize() == 0 || item.getSize() > parameter.get("maxBytes").asLong()) {
            throw JobInputs.error(job, id, "Die Datei ist leer oder überschreitet das Grössenlimit.");
        }

        validateContent(job, id, extension, item);
        String name = id + "." + extension;
        try (var stream = item.getInputStream()) {
            Files.copy(stream, directory(uploadId).resolve(name));
        }
        return name;
    }

    private static void validateContent(String job, String id, String extension, DiskFileItem item)
            throws IOException {
        boolean valid;
        if (extension.equals("gpkg") || extension.equals("zip") || extension.equals("xlsx")) {
            try (var stream = item.getInputStream()) {
                byte[] header = stream.readNBytes(16);
                if (extension.equals("gpkg")) {
                    valid = new String(header, StandardCharsets.US_ASCII).equals("SQLite format 3\0");
                } else {
                    valid = header.length >= 4 && header[0] == 'P' && header[1] == 'K'
                            && ((header[2] == 3 && header[3] == 4) || (header[2] == 5 && header[3] == 6));
                }
            }
        } else {
            valid = true;
            int first = -1;
            var utf8 = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            try (var reader = new InputStreamReader(item.getInputStream(), utf8)) {
                var buffer = new char[4096];
                for (int count = reader.read(buffer); count != -1 && valid; count = reader.read(buffer)) {
                    for (int i = 0; i < count; i++) {
                        char value = buffer[i];
                        if (first == -1 && value != '\ufeff' && !Character.isWhitespace(value)) {
                            first = value;
                        }
                        if (Character.isISOControl(value) && value != '\n' && value != '\r' && value != '\t') {
                            valid = false;
                            break;
                        }
                    }
                }
            } catch (CharacterCodingException e) {
                valid = false;
            }
            valid &= switch (extension) {
                case "xtf", "xml" -> first == '<';
                case "json", "geojson" -> first == '{' || first == '[';
                default -> true;
            };
        }
        if (!valid) {
            throw JobInputs.error(job, id, "Der Dateiinhalt passt nicht zum deklarierten Dateityp.");
        }
    }

    static void stage(FilePath workspace, GretlBuild build) throws IOException, InterruptedException {
        if (build.getUploadId() == null) {
            return;
        }
        String relative = build.getJobPath() + "/build/in";
        FilePath target = workspace.child(relative);
        if (!workspace.isDescendant(relative)
                || target.readLink() != null
                || workspace.child(build.getJobPath() + "/build").readLink() != null) {
            throw new IOException("Das Uploadverzeichnis liegt ausserhalb des laufbezogenen Arbeitsbereichs.");
        }
        target.mkdirs();
        for (String name : build.getUploadFiles()) {
            FilePath destination = target.child(name);
            if (destination.exists() || destination.readLink() != null) {
                throw new IOException("Eine Jobdatei belegt den vorgesehenen Uploadpfad.");
            }
            try (var data = Files.newInputStream(directory(build.getUploadId()).resolve(name))) {
                destination.copyFrom(data);
            }
        }
    }

    static void remove(String id) {
        if (id != null) {
            removeTemporary(directory(id));
        }
    }

    static void removeTemporary(Path path) {
        if (path != null) {
            try {
                Util.deleteRecursive(path.toFile());
            } catch (IOException e) {
                LOG.log(Level.WARNING, "Der laufbezogene GRETL-Upload konnte nicht entfernt werden.", e);
            }
        }
    }

    private static Path root() {
        return Jenkins.get().getRootDir().toPath().resolve("gretl-uploads");
    }

    private static Path directory(String id) {
        return root().resolve(UUID.fromString(id).toString());
    }

    @Extension
    public static final class CancelledUpload extends QueueListener {
        @Override
        public void onLeft(Queue.LeftItem item) {
            var build = item.getAction(GretlBuild.class);
            if (item.isCancelled() && build != null) {
                remove(build.getUploadId());
            }
        }
    }

    @Extension
    public static final class CompletedUpload extends RunListener<WorkflowRun> {
        @Override
        public void onCompleted(WorkflowRun run, hudson.model.TaskListener listener) {
            var build = run.getAction(GretlBuild.class);
            if (build != null) {
                remove(build.getUploadId());
            }
        }
    }

    @Extension
    public static final class OrphanedUploads extends PeriodicWork {
        @Override
        public long getRecurrencePeriod() {
            return Duration.ofHours(1).toMillis();
        }

        @Override
        protected void doRun() throws IOException {
            if (!Files.isDirectory(root())) {
                return;
            }
            Instant cutoff = Instant.now().minus(Duration.ofHours(24));
            List<String> agedUploads = new ArrayList<>();
            try (var entries = Files.newDirectoryStream(root())) {
                for (Path entry : entries) {
                    Path name = entry.getFileName();
                    if (name == null || !Files.getLastModifiedTime(entry).toInstant().isBefore(cutoff)) {
                        continue;
                    }
                    String id = name.toString();
                    if (id.matches("(?:request-)?[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
                        if (id.startsWith("request-")) {
                            removeTemporary(entry);
                        } else {
                            agedUploads.add(id);
                        }
                    }
                }
            }
            if (agedUploads.isEmpty()) {
                return;
            }
            var jenkins = Jenkins.get();
            Set<String> active = new HashSet<>();
            for (Queue.Item item : jenkins.getQueue().getItems()) {
                var build = item.getAction(GretlBuild.class);
                if (build != null) {
                    active.add(build.getUploadId());
                }
            }
            for (WorkflowJob job : jenkins.getAllItems(WorkflowJob.class)) {
                for (WorkflowRun run : job.getBuilds()) {
                    if (run.isBuilding()) {
                        var build = run.getAction(GretlBuild.class);
                        if (build != null) {
                            active.add(build.getUploadId());
                        }
                    }
                }
            }
            agedUploads.stream().filter(id -> !active.contains(id)).forEach(GretlUploads::remove);
        }
    }
}
