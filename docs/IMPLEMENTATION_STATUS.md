# Implementierungsstand

## P0 – Verbindliche Grundlage

Ausgangspunkt `1afe4c6d5d829892e4c808f1841c21ecdfeb4d27`, sauberer Checkout auf `main`. Zielbranch `codex/jenkins-gretl-plugin-v1` neu angelegt. Die externe Auftragsdatei wurde vollständig gelesen. Die Projektunterlagen halten den Umfang, die Abnahme, native Jenkins-Grenzen und den beschränkten Jobvertrag fest. AGENTS.md und fünf Skills liegen im Repository.

Ausgeführt:

- Git-Bestandsaufnahme, Sichtung der fünf gepinnten Git-Referenzen und der lokal verfügbaren Infrastrukturangaben. [Zuordnung und Quellen](MIGRATION.md)
- Abgleich von Jenkins LTS und Java-Policy, Prüfung des Core-POM sowie der Maven-Metadaten. Docker-OCI-Indizes für Controller, Agent und beide GRETL-Images eingesehen.
- Docker Engine 29.8.2 auf Linux arm64 und Compose 5.5.1 verfügbar. `gradle --version` in beiden gepinnten Original-GRETL-Images erfolgreich. UID, Arbeitsverzeichnis und Launcher aus den Images eingesehen.
- Controller-WAR meldete 2.580.3. Controller und Agent meldeten Java 21.0.13.1, die Agent-JAR meldete Remoting 3396.ve02b_5cde31b_2.
- `git diff --cached --check` und relative Markdown-Links geprüft. Der Skill-Creator-Validator meldete mit PyYAML aus `uv run --with pyyaml` alle fünf Skills gültig. Der erste Lauf mit System-Python endete wegen fehlendem PyYAML.
- Bestandscontroller: Registry lieferte HTTP 401. Tatsächliche Core-, Java-, Remoting- und HPI-Kompatibilität für den Bestand bleiben offen. [Laufzeiten und Kompatibilität](COMPATIBILITY.md)

Der unabhängige P0-Review mit `review-change` und `simplify-change` prüfte Baum `7c537dc487bf6e824fc25b81af45aca3dd79d08a` gegen die Ausgangsbasis. Er prüfte die Dokumentationsverträge, fünf Referenzstände, Git-Whitespace und 16 lokale Markdown-Dokumente. Als Folge sind die Ablehnung vor der nativen Queue, sichere Review-Verweise, direkte Input-Rechte und ein einziger Gradle-Wertetransport ausdrücklich festgehalten.

P1–P9 und die Funktionsnachweise AT-01–AT-18 sind offen. Die Runtime-Versionsprüfung belegt noch keinen fachlichen GRETL-Ausführungstest.
