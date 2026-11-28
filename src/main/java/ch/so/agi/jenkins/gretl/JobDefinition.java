package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.util.JsonParserDelegate;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLParser;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class JobDefinition {
    private static final int MAX_BYTES = 131_072;
    private static final ObjectMapper YAML = new ObjectMapper(YAMLFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(16)
                            .maxStringLength(MAX_BYTES)
                            .build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Schema SCHEMA = loadSchema();
    private static final int DEFAULT_TIMEOUT = loadTimeout();
    private static final Set<String> DATABASE_PROPERTIES =
            Set.of("dburiprocessing", "dbuserprocessing", "dbpwdprocessing");

    private JobDefinition() {}

    static JsonNode read(String path, InputStream input) throws IOException {
        byte[] content = input.readNBytes(MAX_BYTES + 1);
        if (content.length > MAX_BYTES) {
            throw error(path, "job.yaml", "Die Datei ist grösser als 128 KiB.");
        }
        JsonNode definition;
        try (var inputParser = YAML.getFactory().createParser(content)) {
            YAMLParser yamlParser = (YAMLParser) inputParser;
            definition = YAML.readTree(new JsonParserDelegate(yamlParser) {
                @Override
                public JsonToken nextToken() throws IOException {
                    JsonToken token = super.nextToken();
                    if (yamlParser.isCurrentAlias() || yamlParser.getTypeId() != null) {
                        String field = yamlParser.currentName();
                        throw new JsonParseException(
                                yamlParser, "YAML-Tags und Aliasreferenzen sind nicht erlaubt"
                                        + (field == null ? "." : " (Feld „" + field + "“)."));
                    }
                    return token;
                }
            });
        } catch (JacksonException e) {
            var location = e.getLocation();
            String field = location == null ? "job.yaml" : "job.yaml, Zeile " + location.getLineNr();
            throw error(path, field, e.getOriginalMessage());
        }
        if (definition == null || definition.isMissingNode()) {
            throw error(path, "job.yaml", "Die Datei enthält keine Definition.");
        }
        var errors = SCHEMA.validate(definition);
        if (!errors.isEmpty()) {
            var first = errors.get(0);
            throw error(path, first.getInstanceLocation().toString(), first.getMessage());
        }
        checkStepNames(path, "steps", definition.get("steps"));
        for (JsonNode step : definition.get("steps")) {
            checkStepNames(path, "steps.review.repeat", step.path("review").path("repeat"));
        }
        JobInputs.checkSchema(path, definition);
        GretlAutomation.validate(path, definition);
        return definition;
    }

    static Map<String, Object> snapshot(JsonNode definition) {
        return YAML.convertValue(definition, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    static GretlConfiguration.Profile profile(
            String path, String branch, JsonNode definition, List<GretlConfiguration.Profile> profiles) {
        String name = definition.get("profile").asText();
        String label = definition.get("nodeLabel").asText();
        for (GretlConfiguration.Profile profile : profiles) {
            if (profile.getName().equals(name)) {
                if (!profile.getBranches().contains(branch)) {
                    throw error(path, "profile", "Das Profil „" + name + "“ ist für diesen Branch nicht zugelassen.");
                }
                if (profile.getNodeLabel().equals(label)) {
                    if (profile.getDatabaseUrl() != null) {
                        for (JsonNode parameter : definition.path("parameters")) {
                            for (String field : List.of("property", "originalNameProperty")) {
                                String property = parameter.path(field).asText().toLowerCase(Locale.ROOT);
                                if (DATABASE_PROPERTIES.contains(property)) {
                                    throw error(path, "parameters." + field, "Die Property ist für die Datenbank reserviert.");
                                }
                            }
                        }
                    }
                    return profile;
                }
                throw error(path, "nodeLabel", "Das Label „" + label + "“ ist für das Profil „" + name + "“ nicht zugelassen.");
            }
        }
        throw error(path, "profile", "Das Profil „" + name + "“ ist nicht zugelassen.");
    }

    static int timeout(JsonNode definition) {
        return definition.path("timeoutMinutes").asInt(DEFAULT_TIMEOUT);
    }

    private static void checkStepNames(String path, String field, JsonNode steps) {
        Set<String> names = new HashSet<>();
        for (JsonNode step : steps) {
            String name = step.get("name").asText();
            if (!names.add(name)) {
                throw error(path, field, "Der Schrittname „" + name + "“ kommt mehrfach vor.");
            }
        }
    }

    static IllegalArgumentException error(String path, String field, String reason) {
        return new IllegalArgumentException(path + " · " + field + " · " + reason);
    }

    private static Schema loadSchema() {
        try (InputStream input = JobDefinition.class.getResourceAsStream("job-v1.schema.json")) {
            if (input == null) {
                throw new IOException("job-v1.schema.json fehlt im Plugin.");
            }
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(input);
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static int loadTimeout() {
        var value = SCHEMA.getSchemaNode().path("properties").path("timeoutMinutes").path("default");
        if (!value.isInt()) {
            throw new IllegalStateException("timeoutMinutes default fehlt im Schema.");
        }
        return value.asInt();
    }
}
