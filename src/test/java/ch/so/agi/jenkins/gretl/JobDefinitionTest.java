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
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

class JobDefinitionTest {
    private static final String VALID = """
            version: 2
            name: Test
            description: Kleine Testdefinition.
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
    void rejectsLegacyJobsAndLabelsInTheJobFile() {
        reject(VALID.replace("version: 2", "version: 1"), "version");
        reject(VALID + "nodeLabel: ''\n", "nodeLabel");
        reject(VALID + "nodeLabel: demo-gretl3\n", "nodeLabel");
    }

    @Test
    void readsOnlyExplicitWellFormedResourceRequests() throws IOException {
        var ordinary = read(VALID);
        assertFalse(ordinary.path("processingDatabase").asBoolean());
        assertFalse(ordinary.has("volumes"));
        var job = read(VALID + """
                processingDatabase: true
                volumes: [reference, publication]
                execution: {cpus: 2, memoryMiB: 1024, notification: local, lockResource: external}
                """);
        assertTrue(job.path("processingDatabase").asBoolean());
        assertEquals("publication", job.at("/volumes/1").asText());
        assertEquals(1024, job.at("/execution/memoryMiB").asInt());
        reject(VALID + "processingDatabase: 'true'\n", "processingDatabase");
        reject(VALID + "volumes: [reference, reference]\n", "volumes");
        reject(VALID + "volumes: [../secret]\n", "volumes");
        reject(VALID + "execution: {cpus: 0}\n", "cpus");
        reject(VALID + "execution: {memoryMiB: 5}\n", "memoryMiB");
        reject(VALID + "execution: {notification: unsafe@example.invalid}\n", "notification");
        reject(VALID + "execution: {lockResource: '../secret'}\n", "lockResource");
    }

    @Test
    void rejectsUnknownFieldsAndUnsafeTaskOrArtifactNames() {
        reject(VALID + "dockerArgs: --privileged\n", "dockerArgs");
        reject(VALID.replace(":prepare:copy", "--init-script"), "task");
        reject(VALID + "artifacts: [../credentials.xml]\n", "artifacts");
        reject(VALID + "---\n" + VALID, "job.yaml");
    }

    @Test
    void validatesStartGroupsAndFailureAliasesAlongsideSchedules() throws IOException {
        var job = read(VALID + """
                authorization: {startGroups: [GA_Gretl_vlwaa]}
                execution: {failureNotifications: [alw-fachkontakt]}
                schedule: {cron: 'H 3 * * *'}
                """);
        assertEquals("GA_Gretl_vlwaa", job.at("/authorization/startGroups/0").asText());
        assertEquals("alw-fachkontakt", job.at("/execution/failureNotifications/0").asText());
        assertEquals("H 3 * * *", job.at("/schedule/cron").asText());
        assertEquals(0, read(VALID + "authorization: {startGroups: []}\n").at("/authorization/startGroups").size());
        reject(VALID + "authorization: {permissions: {GA_Gretl_vlwaa: read}}\n", "permissions");
        reject(VALID + "authorization: {startGroups: [GA_Gretl_vlwaa, GA_Gretl_vlwaa]}\n", "startGroups");
        reject(VALID + "execution: {failureNotifications: [mail@example.invalid]}\n", "failureNotifications");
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
    void onlyAnAdministrativeProfileCanSetTheExactLabel() {
        String image = "sogis/gretl:3@sha256:" + "0".repeat(64);
        var profile = new GretlConfiguration.Profile("demo", "demo-gretl3", image, List.of("main"));
        assertEquals("demo-gretl3", profile.getNodeLabel());
        assertEquals(image, profile.getImage());
        assertTrue(GretlConfiguration.allowsBranch(profile.getBranches(), "main"));
        assertFalse(GretlConfiguration.allowsBranch(profile.getBranches(), "feature"));
        assertThrows(IllegalArgumentException.class,
                () -> new GretlConfiguration.Profile("demo", null, image, List.of("main")));
        assertThrows(IllegalArgumentException.class,
                () -> new GretlConfiguration.Profile("demo", "", image, List.of("main")));
        assertThrows(IllegalArgumentException.class,
                () -> new GretlConfiguration.Profile("demo", "demo-gretl3 || demo-gretl2", image, List.of("main")));
    }

    @Test
    @WithJenkins
    void appliesCentralCapsWithoutOtherResourceValues(JenkinsRule jenkins) throws IOException {
        var config = jenkins.jenkins.getExtensionList(GretlConfiguration.class).get(0);
        config.setProfiles(List.of(new GretlConfiguration.Profile("demo", "demo-gretl3",
                "sogis/gretl:3@sha256:" + "0".repeat(64), List.of("main"))));
        config.setLimits(new GretlConfiguration.ResourceLimits(4, 2048));

        var execution = GretlExecution.resolve("sample", "main", read(VALID), config);

        assertTrue(execution.environment().contains("GRETL_CPUS=4"));
        assertTrue(execution.environment().contains("GRETL_MEMORY_MIB=2048"));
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
