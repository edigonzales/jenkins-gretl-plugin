# Jobvertrag V1

Lege eine UTF-8-Datei `job.yaml` neben `build.gradle`. Das [Schema](job-v1.schema.json) wird in das HPI gepackt und bei jedem Start angewendet. Feldfehler werden mit dem Jobpfad angezeigt. Das Format verwendet einfache YAML-Felder und Listen. Explizite YAML-Tags an Werten und Aliasreferenzen werden abgelehnt. Die Reihenfolge in `steps` bestimmt die Ausführung.

```yaml
version: 1
name: GRETL-3-Kompression
description: Komprimiert eine kleine Textdatei.
tags: [Datei]
nodeLabel: demo-gretl3
profile: gretl3
timeoutMinutes: 15
steps:
  - name: Textdatei komprimieren
    task: pack
artifacts: [build/result.txt.gz]
```

`nodeLabel` ist ein explizites einzelnes Jenkins-Label. Das gewählte Profil muss das Label und den gewählten Branch administrativ zulassen. Der Profileintrag liefert das auf einen Digest aufgelöste GRETL-Image. Die Definition darf weder das Image noch Docker-Optionen angeben. Ohne `timeoutMinutes` gilt das im Schema hinterlegte Limit. Ein Schritt enthält einen statischen Gradle-Tasknamen. Gradle-Projektpfade wie `:import:prepare` sind erlaubt. Artefakte nennen konkrete relative Dateipfade im Jobverzeichnis. Jenkins archiviert sie nach den Tasks.

Das [Migrationsdokument](../docs/MIGRATION.md) ordnet die bisherigen Einstellungen zu. Die [Compose-Beispiele](../demo/gretljobs) enthalten ausführbare Jobs.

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

Optionale Processing-Profile kommen aus der administrativen Jenkins-Konfiguration. Der Job greift über die Gradle-Properties `dbUriProcessing`, `dbUserProcessing` und `dbPwdProcessing` auf sein laufbezogenes Verarbeitungsschema zu. Die fachliche Prüfung liest den benötigten Zwischenstand in diesem Schema vor der Publikation. Ein Beispiel steht in [review_processing_db](../demo/gretljobs/review_processing_db/job.yaml).

## Automatische Starts

```yaml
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

`schedule` verwendet Jenkins-Cron samt `H`. Der Zeitplan startet nur bei administrativer Freigabe von Branch und Profil. `parameters` enthält Werte für Eingabe-IDs. `onSuccess` nennt den repositoryrelativen Zielpfad und übergibt entweder eine benannte Eingabe des Vorgängers mit `from` oder einen konstanten Wert mit `value`. Die IDs gehören zum Zielschema. Dessen Defaults und Pflichtwerte gelten auch für automatische Starts. Verwende für automatisch gestartete Jobs fachlich geeignete skalare Werte. Secrets und Uploads verbleiben im jeweiligen Startkontext. [Betrieb und Automation](../docs/OPERATIONS.md)
