# Jobvertrag V2

Lege eine UTF-8-Datei `job.yaml` neben `build.gradle`. Das [Schema](job-v2.schema.json) wird in das HPI gepackt und bei jedem Start angewendet. Feldfehler werden mit dem Jobpfad angezeigt. Das Format verwendet einfache YAML-Felder und Listen. Explizite YAML-Tags an Werten und Aliasreferenzen werden abgelehnt. Die Reihenfolge in `steps` bestimmt die Ausführung.

```yaml
version: 2
name: GRETL-3-Kompression
description: Komprimiert eine kleine Textdatei.
tags: [Datei]
profile: gretl3
timeoutMinutes: 15
steps:
  - name: Textdatei komprimieren
    task: pack
artifacts: [build/result.txt.gz]
```

`profile` wählt das administrativ konfigurierte Agent-Label und das per Digest fixierte GRETL-Image. Das Profil muss den Branch zulassen. Ohne passenden freien Agent wartet der Lauf auf das gewählte Label. Ohne `timeoutMinutes` gilt das im Schema hinterlegte Limit. Ein Schritt enthält einen statischen Gradle-Tasknamen. Gradle-Projektpfade wie `:import:prepare` sind erlaubt. Artefakte nennen konkrete relative Dateipfade im Jobverzeichnis. Jenkins archiviert sie nach den Tasks.

Das [Migrationsdokument](../docs/MIGRATION.md#jobvertrag-v1-auf-v2-umstellen) beschreibt den Wechsel zu V2. Die [Compose-Beispiele](../demo/gretljobs) enthalten ausführbare Jobs.

## Ressourcen anfordern

Die optionalen Felder für Ressourcen und Betriebswerte stehen auf derselben Ebene wie `profile`.

```yaml
processingDatabase: true
volumes: [reference-data]
execution:
  cpus: 2
  memoryMiB: 1024
  notification: demo
  failureNotifications: [alw-fachkontakt]
```

- `processingDatabase: true` fordert eine eigene temporäre PostGIS-Instanz für den Lauf an. Ohne Angabe gilt `false`. Die Pipeline startet die Instanz vor dem ersten GRETL-Task. Der Job greift über die Gradle-Properties `dbUriProcessing`, `dbUserProcessing` und `dbPwdProcessing` darauf zu und legt die benötigten Schemas und Daten selbst an.
- `volumes` enthält eindeutige Aliase der administrativ freigegebenen Volumes. Der Container sieht sie unter `/gretl-volumes/<alias>`. Jenkins prüft die Branch-Freigabe jedes Alias vor dem Einreihen.
- In `execution` überschreiben `cpus` und `memoryMiB` die Jenkins- und Profildefaults innerhalb der zentralen Obergrenzen. `notification` wählt einen Alias für Abschlussmeldungen. `failureNotifications` ergänzt die zentralen Fehlerempfänger um freigegebene Aliase. `lockResource` kann eine freigegebene native Sperre für ein externes Schreibziel anfordern. Verbindliche administrative Sperren und Sperren von Schreibvolumes bleiben wirksam.

Der [Betriebsvertrag](../docs/OPERATIONS.md#ressourcen-und-lebensdauer) zeigt die dazu passende Jenkins-Konfiguration.

## Eingaben und Bindung

Jede Eingabe hat eine technische `id`, eine verständliche `label` und eine explizite Gradle-`property`. Der Anzeigedialog zeichnet optionale Felder aus. `required: true` verlangt einen Wert. Ein ausgelassener Wert verwendet den deklarierten `default`, sofern vorhanden. Absichtlich leerer optionaler Text wird leer weitergegeben.

| Typ | Gültige zusätzliche Angaben |
| --- | --- |
| `text`, `multiline` | `minLength`, `maxLength`, Zeichenfolge als `default`. Einzeiliger Text kann keine Zeilenumbrüche enthalten. |
| `integer` | `min`, `max`, Ganzzahl als `default`. |
| `boolean` | `true` oder `false` als `default`. |
| `choice` | `choices` mit den zugelassenen Werten. Ein `default` muss in der Liste stehen. |
| `file` | `extensions` ohne Punkt und `maxBytes`. Die erste Property erhält den relativen Dateipfad. Eine `originalNameProperty` kann den Originaldateinamen erhalten. |

Der Server prüft Dateiendung, Grösse und Inhalt. `txt`, `csv` und `itf` benötigen UTF-8-Text. `xtf` und `xml` benötigen einen XML-Anfang und `json` und `geojson` einen JSON-Anfang. `zip` und `xlsx` benötigen eine ZIP-Signatur. `gpkg` benötigt einen SQLite-Dateikopf. Die fachliche Inhaltsvalidierung bleibt Aufgabe des Jobs.

Das Plugin legt eine Datei unter `build/in/<id>.<endung>` im Jobverzeichnis ab und übergibt den Namen getrennt als Datenwert. Die Dateigrenze ist höchstens 16 MiB pro Feld und 64 MiB pro Anfrage. Das Multipart-Formular überträgt Text und Originalnamen als JSON-Metadaten und die Dateien als Binärteile. Damit bleiben Zeilenumbrüche und Anführungszeichen erhalten. Die Werte kommen als `ORG_GRADLE_PROJECT_*` unverändert in die Containerumgebung. Secrets gehören in Jenkins Credentials.

Ein Upload entsteht beim Absenden und wird während des Wartens des Laufs auf dem Controller aufbewahrt. Der native Queue-Abbruch und der Laufabschluss entfernen die zugehörigen Dateien. Eine periodische Prüfung entfernt verwaiste Verzeichnisse nach 24 Stunden. Neu geöffnete Formulare erlauben neue Starts. Wiederholungen derselben angenommenen Formularanfrage bekommen dieselbe Queue-ID.

## Freigabe zwischen Phasen

Ein Schritt kann anstelle von `task` eine `review` enthalten. `message`, `submitters` und `timeoutSeconds` bestimmen Auftrag, Jenkins-Benutzer oder Gruppen und Frist jeder Runde. `artifacts` veröffentlicht konkrete Prüfdateien, `checkpoint` sichert die für die nächste Phase benötigten regulären Dateien unter `build/`. Pfade zum Sichern und Rückspielen dürfen keine symbolischen Links enthalten. Deklariere alle später verwendeten Arbeitsdateien. Jenkins stellt die ursprünglichen Uploads unter `build/in/` separat wieder bereit. Mit `comment: true` kann die freigebende Person einen Kommentar erfassen. `repeat` aktiviert «Erneut prüfen» mit den darin definierten Gradle-Tasks. Die neue Prüfrunde verlangt einen eigenen Entscheid.

Während der Freigabe bleibt die PostGIS-Instanz des Laufs bestehen. Ein SQL-Fehler beim Zugriff auf den benötigten Zustand beendet den Lauf vor den nachfolgenden Publikationsschritten und dem Erfolgs-Folgestart. Prüfe im Job ausdrücklich fachliche Bedingungen wie eine erforderliche Mindestzahl an Datensätzen, weil eine leere Abfrage erfolgreich sein kann. Ein Beispiel mit zwei vom Job angelegten Schemas steht in [review_processing_db](../demo/gretljobs/review_processing_db/job.yaml).

## Automatische Starts

```yaml
authorization:
  startGroups: [GA_Gretl_vlwaa]
schedule:
  cron: 'H 3 * * *'
  parameters:
    sourceValue: Morgendliche Verarbeitung
onSuccess:
  - job: downstream
    parameters:
      message: {from: sourceValue}
      count: {value: 2}
```

`authorization.startGroups` erlaubt Mitgliedern der angegebenen Jenkins-Gruppen, dieses Item auf dem jeweiligen Branch zu lesen und manuell zu starten. Sie benötigen zusätzlich `Overall/Read`. Bei leerer oder fehlender Liste gelten die bestehenden Jenkins-Rechte. Ein Zeitplan kann daneben aktiv sein.

`schedule` verwendet Jenkins-Cron samt `H`. Der Zeitplan startet nur bei administrativer Freigabe von Branch und Profil. `parameters` enthält Werte für Eingabe-IDs. `onSuccess` nennt den repositoryrelativen Zielpfad und übergibt entweder eine benannte Eingabe des Vorgängers mit `from` oder einen konstanten Wert mit `value`. Die IDs gehören zum Zielschema. Dessen Defaults und Pflichtwerte gelten auch für automatische Starts. Verwende für automatisch gestartete Jobs fachlich geeignete skalare Werte. Secrets und Uploads verbleiben im jeweiligen Startkontext. [Betrieb und Automation](../docs/OPERATIONS.md)
