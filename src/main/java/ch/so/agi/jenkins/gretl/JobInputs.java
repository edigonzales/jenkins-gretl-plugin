package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class JobInputs {
    private static final Set<String> STANDARD_FIELDS = Set.of(
            "id", "label", "description", "type", "property", "required");
    private static final int MAX_TEXT = 16_000;

    private JobInputs() {}

    static void checkSchema(String path, JsonNode definition) {
        Set<String> ids = new HashSet<>();
        Set<String> properties = new HashSet<>();
        for (JsonNode parameter : definition.path("parameters")) {
            String id = parameter.get("id").asText();
            String type = parameter.get("type").asText();
            Set<String> optional = switch (type) {
                case "text", "multiline" -> Set.of("minLength", "maxLength", "default");
                case "integer" -> Set.of("min", "max", "default");
                case "choice" -> Set.of("choices", "default");
                case "file" -> Set.of("extensions", "maxBytes", "originalNameProperty");
                default -> Set.of("default");
            };
            if (id.equals("token") || !ids.add(id)) {
                throw error(path, id, "Die Parameter-ID ist bereits belegt.");
            }
            addProperty(path, id, parameter.get("property").asText(), properties);
            parameter.fieldNames().forEachRemaining(field -> {
                if (!STANDARD_FIELDS.contains(field) && !optional.contains(field)) {
                    throw error(path, id, field + " ist für diesen Parametertyp nicht zulässig.");
                }
            });
            if (type.equals("file")) {
                if (!parameter.has("extensions") || !parameter.has("maxBytes")) {
                    throw error(path, id, "Für Dateien sind extensions und maxBytes erforderlich.");
                }
                if (parameter.has("originalNameProperty")) {
                    addProperty(path, id, parameter.get("originalNameProperty").asText(), properties);
                }
            }
            if (type.equals("choice") && !parameter.has("choices")) {
                throw error(path, id, "Für eine Auswahl ist choices erforderlich.");
            }
            if (parameter.path("minLength").asInt(0) > parameter.path("maxLength").asInt(MAX_TEXT)
                    || parameter.path("min").asInt(Integer.MIN_VALUE) > parameter.path("max").asInt(Integer.MAX_VALUE)) {
                throw error(path, id, "Die Untergrenze überschreitet die Obergrenze.");
            }
            JsonNode value = parameter.get("default");
            if (value != null) {
                boolean valid = switch (type) {
                    case "integer" -> value.isIntegralNumber();
                    case "boolean" -> value.isBoolean();
                    default -> value.isTextual();
                };
                if (!valid) {
                    throw error(path, id, "Der Standardwert hat den falschen Typ.");
                }
                scalar(path, parameter, value.asText());
            }
        }
    }

    static Bound bind(String path, JsonNode definition, GretlSubmission submission) throws IOException {
        var visible = new LinkedHashMap<String, String>();
        var environment = new LinkedHashMap<String, String>();
        List<String> pendingFiles = new ArrayList<>();
        Set<String> remaining = new HashSet<>(submission.values().keySet());
        remaining.addAll(submission.files().keySet());
        String uploadId = null;
        try {
            for (JsonNode parameter : definition.path("parameters")) {
                String id = parameter.get("id").asText();
                String type = parameter.get("type").asText();
                String property = "ORG_GRADLE_PROJECT_" + parameter.get("property").asText();
                remaining.remove(id);
                var file = submission.files().get(id);
                String raw = submission.values().get(id);
                if (type.equals("file")) {
                    if (raw != null) {
                        throw error(path, id, "Hier ist eine Datei erforderlich.");
                    }
                    if (file == null) {
                        if (parameter.path("required").asBoolean()) {
                            throw error(path, id, "Wähle eine Datei aus.");
                        }
                        continue;
                    }
                    if (uploadId == null) {
                        uploadId = GretlUploads.allocate();
                    }
                    String original = submission.originalNames().get(id);
                    var stored = GretlUploads.store(path, id, parameter, uploadId, original, file);
                    pendingFiles.add(stored);
                    environment.put(property, "build/in/" + stored);
                    if (parameter.has("originalNameProperty")) {
                        environment.put("ORG_GRADLE_PROJECT_" + parameter.get("originalNameProperty").asText(),
                                original);
                    }
                    visible.put(id, original);
                    continue;
                }
                if (file != null) {
                    throw error(path, id, "Dieser Parameter erwartet einen Wert.");
                }
                if (raw == null && parameter.has("default")) {
                    raw = parameter.get("default").asText();
                }
                String value = scalar(path, parameter, raw);
                if (value != null) {
                    visible.put(id, value);
                    environment.put(property, value);
                }
            }
            if (!remaining.isEmpty()) {
                throw error(path, remaining.iterator().next(), "Unbekannter Parameter.");
            }
            return new Bound(visible, environment, pendingFiles, uploadId);
        } catch (IOException | RuntimeException e) {
            GretlUploads.remove(uploadId);
            throw e;
        }
    }

    private static void addProperty(String path, String id, String name, Set<String> properties) {
        if (!properties.add(name.toLowerCase(Locale.ROOT))) {
            throw error(path, id, "Die Gradle-Property „" + name + "“ ist mehrfach gebunden.");
        }
    }

    private static String scalar(String path, JsonNode parameter, String raw) {
        String id = parameter.get("id").asText();
        String type = parameter.get("type").asText();
        if (raw == null || (raw.isEmpty() && !type.equals("text") && !type.equals("multiline"))) {
            if (parameter.path("required").asBoolean()) {
                throw error(path, id, "Gib einen Wert ein.");
            }
            return null;
        }
        if (raw.indexOf('\0') >= 0 || raw.length() > MAX_TEXT * 2) {
            throw error(path, id, "Der Eingabewert ist zu lang oder enthält ein unzulässiges Zeichen.");
        }
        return switch (type) {
            case "text", "multiline" -> {
                int length = raw.codePointCount(0, raw.length());
                if (type.equals("text") && (raw.contains("\n") || raw.contains("\r"))) {
                    throw error(path, id, "Der Wert muss einzeilig sein.");
                }
                if (parameter.path("required").asBoolean() && raw.isBlank()) {
                    throw error(path, id, "Gib einen Wert ein.");
                }
                if (length < parameter.path("minLength").asInt(0)
                        || length > parameter.path("maxLength").asInt(MAX_TEXT)) {
                    throw error(path, id, "Der Text liegt ausserhalb der erlaubten Länge.");
                }
                yield raw;
            }
            case "integer" -> {
                int number;
                try {
                    number = Integer.parseInt(raw);
                } catch (NumberFormatException e) {
                    throw error(path, id, "Gib eine Ganzzahl ein.");
                }
                if (number < parameter.path("min").asInt(Integer.MIN_VALUE)
                        || number > parameter.path("max").asInt(Integer.MAX_VALUE)) {
                    throw error(path, id, "Die Zahl liegt ausserhalb der erlaubten Grenzen.");
                }
                yield Integer.toString(number);
            }
            case "boolean" -> {
                if (!raw.equals("true") && !raw.equals("false")) {
                    throw error(path, id, "Wähle Ja oder Nein.");
                }
                yield raw;
            }
            case "choice" -> {
                boolean allowed = false;
                for (JsonNode choice : parameter.get("choices")) {
                    if (raw.equals(choice.asText())) {
                        allowed = true;
                        break;
                    }
                }
                if (!allowed) {
                    throw error(path, id, "Wähle einen angebotenen Wert.");
                }
                yield raw;
            }
            default -> throw error(path, id, "Unbekannter Parametertyp.");
        };
    }

    static IllegalArgumentException error(String path, String id, String reason) {
        return JobDefinition.error(path, "parameters." + id, reason);
    }

    record Bound(Map<String, String> values, Map<String, String> environment, List<String> files, String uploadId) {}
}
