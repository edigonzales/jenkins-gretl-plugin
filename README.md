# Jenkins GRETL Plugin

Das Plugin bringt GRETL-Jobdefinitionen, Startformulare, Freigaben und Ergebnisse in Jenkins zusammen. Ein Jobverzeichnis enthält `job.yaml`, `build.gradle` und die benötigten Fachdateien. Die gemeinsame Pipeline wird im Jenkins-Plugin ausgeliefert.

## Lokaler Einstieg

Voraussetzung ist Docker Engine mit Compose und Unterstützung für Docker-Volume-Unterpfade. Geprüft ist Engine 29. Der Build benötigt Zugriff auf die Jenkins-, Maven- und Container-Registries. Der Demo-Build unterstützt Linux-Container auf amd64 und arm64. Der erste Start baut das HPI und initialisiert Jenkins und das lokale Job-Git automatisch.

```sh
docker compose up --build
```

Jenkins öffnet unter [localhost:18080/jenkins/](http://localhost:18080/jenkins/). Die synthetischen Benutzer `demo-admin`, `demo-starter`, `demo-review` und `demo-reader` verwenden ihren Namen als Passwort. Port und Test-URL lassen sich mit `GRETL_DEMO_PORT` und `GRETL_TEST_URL` gemeinsam umstellen.

Der Controller hat keine Build-Executors. Die Agents verbinden sich automatisch, verwenden den lokalen Docker-Socket und teilen mit GRETL jeweils nur den Unterpfad des laufbezogenen Workspace. Der Socket berechtigt den Agent zur Verwaltung des lokalen Docker-Daemons. Verwende die Demo-Agents ausschliesslich für die lokale synthetische Umgebung. GRETL und der Controller erhalten keinen Socket.

Bis P2 dient ein temporärer Smoke-Job dem Laufzeitnachweis. Er kopiert Testdaten in den Agent-Workspace, prüft zwei echte GRETL-Tasks und bricht einen weiteren Lauf ab. Der Fachjobkatalog folgt ab P3.

```sh
# JDK 21 und unzip für den lokalen HPI-Build
./mvnw -B -ntp clean verify

# Gegen die nach dem Compose-Start laufende Umgebung, mit Python 3
python3 integration-tests/smoke.py
```

Die Demo lässt sich einschliesslich ihrer Jenkins-Historie und PostGIS-Daten zurücksetzen. Dieser Befehl entfernt die Volumes des aktuellen Compose-Projekts.

```sh
docker compose down --volumes
```

Den aktuellen Nachweis pro Phase führt der [Implementierungsstand](docs/IMPLEMENTATION_STATUS.md).

## Projektunterlagen

- [Spezifikation und Abnahme](SPEC.md)
- [Implementierungsplan](IMPLEMENTATION_PLAN.md)
- [Architektur](docs/ARCHITECTURE.md)
- [Laufzeiten und Kompatibilität](docs/COMPATIBILITY.md)
- [Bestandsanalyse und Migration](docs/MIGRATION.md)
- [Designsystem](docs/DESIGN_SYSTEM.md)
- [Arbeitsregeln und Skills](AGENTS.md)
