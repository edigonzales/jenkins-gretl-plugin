# Jenkins GRETL Plugin

Das Plugin bringt GRETL-Jobs, Startformulare, Freigaben und Ergebnisse in Jenkins zusammen. GRETL führt die fachlichen Gradle-Tasks in seinen Original-Images aus.

- [GRETL-Jobs starten und freigeben](docs/RUN_JOBS.md) für Personen, die Jobs ausführen, Ergebnisse herunterladen oder Prüfentscheide treffen.
- [GRETL-Jobs erstellen](docs/AUTHOR_JOBS.md) für Personen, die `job.yaml` und `build.gradle` im Job-Repository pflegen.
- [Jenkins einrichten und betreiben](docs/OPERATIONS.md) für die Installation, Konfiguration und den Betrieb.
- [Technische Erläuterungen zum Wechsel](docs/TECHNICAL_CHANGES.md) zu Branches, Freigaben, Processing-Daten und der Migration vom Jobgenerator.

## Lokale Compose-Demo

Voraussetzung ist Docker Engine mit Compose und Unterstützung für Docker-Volume-Unterpfade. Geprüft ist Engine 29. Der Build benötigt Zugriff auf die Jenkins-, Maven- und Container-Registries. Der Demo-Build unterstützt Linux-Container auf amd64 und arm64. Der erste Start baut das HPI und initialisiert Jenkins und das lokale Job-Git automatisch.

```sh
docker compose up --build -d
```

Die [GRETL-Demo in Jenkins](http://localhost:18080/jenkins/gretl/) ist nach dem Start erreichbar. Der lokale Mock Security Realm verwendet synthetische Konten mit ihrem Namen als Passwort. `demo-alw` erhält über `GA_Gretl_vlwaa` Zugriff auf den geplanten Demo-Job. `demo-agi` darf über die zentrale Testgruppe alle Demo-Jobs starten. `demo-limited` hat nur Zugriff auf Jenkins. Die bisherigen Konten `demo-admin`, `demo-starter`, `demo-review` und `demo-reader` behalten ihre Rechte. Port und Test-URL lassen sich mit `GRETL_DEMO_PORT` und `GRETL_TEST_URL` gemeinsam umstellen. [Lokale Benutzer und Gruppen](docker/jenkins.yaml)

Der Controller hat keine Build-Executors. Die Agents verbinden sich automatisch, verwenden den lokalen Docker-Socket und teilen mit GRETL jeweils nur den Unterpfad des laufbezogenen Workspace. Der Socket berechtigt den Agent zur Verwaltung des lokalen Docker-Daemons. Verwende die Demo-Agents ausschliesslich für die lokale synthetische Umgebung. GRETL und der Controller erhalten keinen Socket.

## Plugin bauen und prüfen

### Kurze PR-Prüfung

GitHub baut das HPI einmal mit Maven und startet für jeden PR-Stand einen GRETL-3-Job aus `job.yaml`. Die Prüfung vergleicht den Inhalt des archivierten Gzip-Ergebnisses und belegt, dass das Lesekonto das Ergebnis abrufen kann und beim Start abgewiesen wird. PRs mit ausschliesslich Markdown-Änderungen überspringen die Prüfung.

```sh
docker compose up --build -d controller git-fixture gretl3
python3 integration-tests/job_contract.py --smoke
```

### Vollständige Abnahme

Der Workflow **Verify plugin** prüft den Standardbranch täglich um 03:17 Uhr Schweizer Zeit. Über **Actions → Verify plugin → Run workflow** lässt sich die vollständige Abnahme manuell starten. Sie enthält alle Python- und Chromium-Prüfungen und lädt das geprüfte HPI als Workflow-Artefakt hoch.

```sh
# JDK 21 und unzip für den lokalen HPI-Build
./mvnw -B -ntp clean verify

# Gegen die nach dem Compose-Start laufende Umgebung, mit Python 3
python3 integration-tests/smoke.py
python3 integration-tests/job_contract.py
python3 integration-tests/branch_catalog.py
python3 integration-tests/parameters.py
python3 integration-tests/run_details.py
python3 integration-tests/automation.py
python3 integration-tests/resources.py
python3 integration-tests/notifications.py

# Browserprüfung mit Node.js 22 und Chromium
npm --prefix integration-tests ci
npm --prefix integration-tests exec -- playwright install chromium
npm --prefix integration-tests run test:ui
```

Die Browserprüfungen der Freigaben verwenden die lokale Compose-Umgebung exklusiv. Sie starten den Controller neu, ersetzen Agent und Workspace und setzen den Lauf auf dem temporären Dienst `gretl3-alt` am selben Docker-Daemon fort. Der Processing-Test arbeitet nach der Freigabe mit derselben PostGIS-Instanz weiter. Separate Läufe prüfen den gezielten Verlust synthetischer Processing-Ressourcen. Lass während dieser Prüfungen keine anderen Demo-Jobs laufen. Die Teilprüfung lässt sich mit `npm --prefix integration-tests run test:ui -- reviews.spec.cjs` starten.

Die Integrationsprüfungen laufen seriell gegen dieselbe Demo-Fixture. Exportiere nach der Abnahme das tatsächlich installierte HPI.

```sh
mkdir -p target
docker compose cp controller:/var/jenkins_home/plugins/jenkins-gretl.jpi target/jenkins-gretl.hpi
```

Lass vor einem Demo-Reset aktive, eingereihte und wartende Läufe abschliessen. So kann die Pipeline ihre laufbezogenen PostGIS-Ressourcen bereinigen. Der Reset entfernt die Jenkins-Historie und die Volumes des aktuellen Compose-Projekts. Falls eine Pipeline eine unvollständige Bereinigung gemeldet hat, prüfe deren laufbezogene Ressourcen gemäss [Betriebsanleitung](docs/OPERATIONS.md#processing-datenbank-pro-lauf).

```sh
docker compose --profile replacement down --volumes
```

Den aktuellen Nachweis pro Phase führt der [Implementierungsstand](docs/IMPLEMENTATION_STATUS.md).

## Projektunterlagen

- [Spezifikation und Abnahme](SPEC.md)
- [Implementierungsplan](IMPLEMENTATION_PLAN.md)
- [Architektur](docs/ARCHITECTURE.md)
- [Jobvertrag V2](schema/README.md)
- [Laufzeiten und Kompatibilität](docs/COMPATIBILITY.md)
- [Bestandsanalyse und Migration](docs/MIGRATION.md)
- [Designsystem](docs/DESIGN_SYSTEM.md)
- [Arbeitsregeln und Skills](AGENTS.md)
