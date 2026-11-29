# Jenkins GRETL Plugin

Das Plugin bringt GRETL-Jobdefinitionen, Startformulare, Freigaben und Ergebnisse in Jenkins zusammen. Ein Jobverzeichnis enthält `job.yaml`, `build.gradle` und die benötigten Fachdateien. Die gemeinsame Pipeline wird im Jenkins-Plugin ausgeliefert. Der [Jobvertrag V2](schema/README.md) beschreibt explizite Processing- und Volume-Anforderungen. Die [Migrationsanleitung](docs/MIGRATION.md#jobvertrag-v1-auf-v2-umstellen) zeigt die gemeinsame Umstellung von Jobdateien und Jenkins-Konfiguration.

## Lokaler Einstieg

Voraussetzung ist Docker Engine mit Compose und Unterstützung für Docker-Volume-Unterpfade. Geprüft ist Engine 29. Der Build benötigt Zugriff auf die Jenkins-, Maven- und Container-Registries. Der Demo-Build unterstützt Linux-Container auf amd64 und arm64. Der erste Start baut das HPI und initialisiert Jenkins und das lokale Job-Git automatisch.

```sh
docker compose up --build
```

Jenkins öffnet unter [localhost:18080/jenkins/](http://localhost:18080/jenkins/). Die synthetischen Benutzer `demo-admin`, `demo-starter`, `demo-review`, `demo-reader` und `demo-limited` verwenden ihren Namen als Passwort. Port und Test-URL lassen sich mit `GRETL_DEMO_PORT` und `GRETL_TEST_URL` gemeinsam umstellen.

Der Controller hat keine Build-Executors. Die Agents verbinden sich automatisch, verwenden den lokalen Docker-Socket und teilen mit GRETL jeweils nur den Unterpfad des laufbezogenen Workspace. Der Socket berechtigt den Agent zur Verwaltung des lokalen Docker-Daemons. Verwende die Demo-Agents ausschliesslich für die lokale synthetische Umgebung. GRETL und der Controller erhalten keinen Socket.

Ein Job mit `processingDatabase: true` erhält vor seinem ersten GRETL-Task einen eigenen PostGIS-Container. Während einer Freigabe bleibt dieser Container bestehen und der Agent gibt den Executor frei. Die [Betriebsanleitung](docs/OPERATIONS.md#processing-datenbank-pro-lauf) beschreibt Konfiguration, Wiederanlauf und Bereinigung.

Die beiden einfachen Jobs laufen über die im HPI enthaltene Pipeline und ihre [YAML-Definitionen](schema/README.md). Der Test des Jobvertrags startet sie über den serverseitigen Einstieg und prüft ungültige Definitionen, Rechte und das Warten auf einen Agent. Jobs, Start und Ausführungen sind unter [Jenkins GRETL](http://localhost:18080/jenkins/gretl/) erreichbar.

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
- [Betrieb und Automation](docs/OPERATIONS.md)
- [Laufzeiten und Kompatibilität](docs/COMPATIBILITY.md)
- [Bestandsanalyse und Migration](docs/MIGRATION.md)
- [Designsystem](docs/DESIGN_SYSTEM.md)
- [Arbeitsregeln und Skills](AGENTS.md)
