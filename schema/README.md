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
