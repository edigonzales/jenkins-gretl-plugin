package ch.so.agi.jenkins.gretl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class JobDefinitionTest {
    private static final String VALID = """
            version: 1
            name: Test
            description: Kleine Testdefinition.
            nodeLabel: demo-gretl3
            profile: demo
            steps:
              - name: Kopieren
                task: :prepare:copy
            """;

    @Test
    void readsSchemaFromThePluginResources() throws IOException {
        var job = read(VALID);
        assertEquals(":prepare:copy", job.get("steps").get(0).get("task").asText());
        assertEquals(360, JobDefinition.timeout(job));
    }

    @Test
    void rejectsMissingEmptyAndDuplicateLabels() {
        reject(VALID.replace("nodeLabel: demo-gretl3\n", ""), "nodeLabel");
        reject(VALID.replace("nodeLabel: demo-gretl3", "nodeLabel: ''"), "nodeLabel");
        reject(VALID + "nodeLabel: demo-gretl3\n", "nodeLabel");
    }

    @Test
    void rejectsUnknownFieldsAndUnsafeTaskOrArtifactNames() {
        reject(VALID + "dockerArgs: --privileged\n", "dockerArgs");
        reject(VALID.replace(":prepare:copy", "--init-script"), "task");
        reject(VALID + "artifacts: [../credentials.xml]\n", "artifacts");
        reject(VALID + "---\n" + VALID, "job.yaml");
    }

    @Test
    void rejectsExplicitTagsAndAliasReferences() {
        reject(VALID.replace("name: Test", "name: !unknown Test"), "name");
        reject(VALID.replace("name: Test", "name: *title"), "name");
    }

    @Test
    void rejectsDuplicateStepNames() {
        reject(VALID + "  - name: Kopieren\n    task: another\n", "steps");
    }

    @Test
    void restrictsReviewCheckpointsAndRepeatSteps() throws IOException {
        var review = """
                  - name: Prüfen
                    review:
                      message: Daten prüfen
                      submitters: [demo-review]
                      timeoutSeconds: 30
                      checkpoint: [build/state.txt]
                      repeat:
                        - name: Nochmals kopieren
                          task: ':prepare:copy'
                """;
        var job = read(VALID + review);
        assertEquals("build/state.txt", job.get("steps").get(1).at("/review/checkpoint/0").asText());
        reject(VALID + review.replace("build/state.txt", "build/in/upload.txt"), "checkpoint");
        reject(VALID + review.replace("demo-review", "'demo-review,demo-reader'"), "submitters");
        reject(VALID + review.replace("timeoutSeconds: 30", "timeoutSeconds: 1"), "timeoutSeconds");
        reject(VALID + review.replace("task: ':prepare:copy'", "review: {}"), "repeat");
    }

    @Test
    void requiresAnAdministrativeProfileForTheExactLabel() throws IOException {
        String image = "sogis/gretl:3@sha256:" + "0".repeat(64);
        var profiles = List.of(new GretlConfiguration.Profile("demo", "demo-gretl3", image, List.of("main")));
        assertEquals(image, JobDefinition.profile("sample", "main", read(VALID), profiles).getImage());
        var forbidden = assertThrows(IllegalArgumentException.class,
                () -> JobDefinition.profile("sample", "feature", read(VALID), profiles));
        assertTrue(forbidden.getMessage().contains("profile"), forbidden.getMessage());
        var changed = read(VALID.replace("demo-gretl3", "controller"));
        var invalid = assertThrows(IllegalArgumentException.class, () -> JobDefinition.profile("sample", "main", changed, profiles));
        assertTrue(invalid.getMessage().contains("nodeLabel"), invalid.getMessage());
    }

    @Test
    void itemNamesAreDistinctInJenkinsCaseInsensitiveLookup() {
        String source = "git://git-fixture/gretljobs.git";
        assertFalse(GretlCatalog.itemName(source, "main", "aa")
                .equalsIgnoreCase(GretlCatalog.itemName(source, "main", "aG")));
    }

    @Test
    void validatesParameterDefaultsAndBindingBeforeUse() throws IOException {
        var config = """
                parameters:
                  - id: amount
                    label: Anzahl
                    type: integer
                    property: numericAmount
                    min: 5
                    max: 10
                    default: 8
                """;
        assertEquals(8, read(VALID + config).get("parameters").get(0).get("default").asInt());
        reject(VALID + config.replace("default: 8", "default: 99"), "parameters.amount");
        reject(VALID + config.replace("default: 8", "default: '8'"), "parameters.amount");
        reject(VALID + config.replace("min: 5", "minLength: 5"), "parameters.amount");
        reject(VALID + config + """
                  - id: other
                    label: Weitere Eingabe
                    type: text
                    property: NumericAmount
                """, "parameters.other");
    }

    @Test
    void validatesCronValuesAndNamedInputMappings() throws IOException {
        var automation = """
                parameters:
                  - id: sourceValue
                    label: Meldung
                    type: text
                    property: sourceValue
                    required: true
                schedule:
                  cron: 'H 3 * * *'
                  parameters: {sourceValue: Beispiel}
                onSuccess:
                  - job: downstream
                    parameters:
                      message: {from: sourceValue}
                      count: {value: 2}
                """;
        assertEquals("downstream", read(VALID + automation).at("/onSuccess/0/job").asText());
        reject(VALID + automation.replace("H 3 * * *", "81 3 * * *"), "schedule.cron");
        reject(VALID + automation.replace("{sourceValue: Beispiel}", "{unknown: Beispiel}"), "parameters.sourceValue");
        reject(VALID + automation.replace("from: sourceValue", "from: unknown"), "onSuccess.parameters.message");
        reject(VALID + automation + "  - job: downstream\n", "onSuccess");
    }

    private static void reject(String document, String field) {
        var invalid = assertThrows(IllegalArgumentException.class, () -> read(document));
        assertTrue(invalid.getMessage().contains("sample") && invalid.getMessage().contains(field), invalid.getMessage());
    }

    private static JsonNode read(String document) throws IOException {
        return JobDefinition.read("sample", new ByteArrayInputStream(document.getBytes(StandardCharsets.UTF_8)));
    }
}
