# GRETL-Jobs erstellen

Lege für jeden Job im konfigurierten Job-Repository ein Verzeichnis mit `job.yaml`, `build.gradle` und den benötigten Fachdateien an. In `job.yaml` legst du fest, was Jenkins beim Start abfragt, welche Gradle-Tasks laufen und welche Dateien als Ergebnisse erscheinen. Die fachliche Verarbeitung steht in `build.gradle` und den zugehörigen Dateien. [Jobvertrag V2](../schema/README.md)

## Ersten Job auf einem Testbranch ausführen

Du brauchst Schreibzugriff auf das Job-Repository und Startrechte in Jenkins. Die Git-Quelle und das Profil müssen deinen Testbranch zulassen. Das Beispiel verwendet `gretl3`. Frage bei der Administration nach dem zugelassenen Profilnamen, falls deine Instanz einen anderen verwendet. [Branches und Laufzeitprofile](OPERATIONS.md#jenkins-konfigurieren)

1. Wechsle an die Wurzel des Job-Repositorys und lege einen Testbranch an. Kopiere das vollständige Beispielverzeichnis mit `job.yaml`, `build.gradle` und `input.txt` in ein neues Jobverzeichnis. Ersetze den Quellpfad im Beispiel durch den Pfad zu deinem Checkout des Plugin-Repositorys. [Ausführbarer Beispieljob](../demo/gretljobs/simple_gretl3)

   ```sh
   git switch -c test/gretl-kompression
   cp -R /pfad/zum/jenkins-gretl-plugin/demo/gretljobs/simple_gretl3 ./beispiel_kompression
   ```

2. Ändere `name` in der kopierten `job.yaml` zu `Beispieljob für Textkompression`. `steps` ruft den Task `pack` auf und `artifacts` veröffentlicht `build/result.txt.gz`. Passe bei Bedarf `profile` an.

   ```sh
   git add beispiel_kompression
   git commit -m 'GRETL-Beispieljob hinzufügen'
   git push -u origin HEAD
   ```

3. Öffne in Jenkins **Jobs**, klicke auf **Aktualisieren** und wähle `test/gretl-kompression`. Starte **Beispieljob für Textkompression**. Öffne den Lauf unter **Ausführungen**. Bei **Erfolgreich** kannst du unter **Ergebnisse** `result.txt.gz` herunterladen und den entpackten Inhalt mit `input.txt` vergleichen. [Anleitung für Start und Laufdetails](RUN_JOBS.md#job-starten)

In der lokalen Compose-Demo enthält `feature/branch-only` bereits einen entsprechenden Job. Wähle dort **Textdatei im Feature-Branch komprimieren**, um den Startablauf mit der mitgelieferten Git-Quelle durchzuspielen. [Branch-Beispiel](../demo/branch-only/branch_only)

## Job erweitern

| Aufgabe | Umsetzung im Job | Ausführbares Beispiel |
| --- | --- | --- |
| Eingaben abfragen | Definiere für jede Eingabe Typ, Beschriftung und `property`. Lies die Property im Gradle-Build. | [Typisierte Parameter](../demo/gretljobs/parameters) |
| Datei entgegennehmen | Deklariere ein Feld vom Typ `file` mit den erlaubten Endungen und der Maximalgrösse. Gradle erhält den relativen Dateipfad über `property` und optional den Originalnamen über `originalNameProperty`. | [Datei-Upload](../demo/gretljobs/file_upload) |
| Ergebnisse bereitstellen | Nenne unter `artifacts` die konkreten relativen Pfade der erzeugten Dateien. | [Kompression mit Ergebnisdatei](../demo/gretljobs/simple_gretl3) |
| Vor der Publikation prüfen | Setze einen `review` zwischen Vorbereitung und Publikation. Deklariere die Prüfdateien unter `artifacts` der Prüfrunde und die später benötigten Arbeitsdateien unter `checkpoint`. | [Dateiprüfung](../demo/gretljobs/review) · [Erneute Prüfung](../demo/gretljobs/review_repeat) |
| Räumliche Zwischendaten verarbeiten | Fordere mit `processingDatabase: true` eine Datenbank für den Lauf an. Der Job erstellt seine Schemas selbst. Die Administration schaltet die Ressource für den Branch frei. | [Freigabe mit Processing-DB](../demo/gretljobs/review_processing_db) |
| Automatisch starten | Verwende `schedule` für einen Zeitplan oder `onSuccess` für Folgestarts nach einem erfolgreichen Lauf. Kläre die Berechtigungen und die Freigaben für Zeitpläne mit der Administration. | [Zeitplan](../demo/gretljobs/scheduled) · [Folgestart](../demo/gretljobs/upstream) |
| Fachgruppe berechtigen | Trage die Jenkins-Gruppen unter `authorization.startGroups` ein. Gruppenmitglieder können das Job-Item und seine Läufe lesen und den Job manuell starten, auch bei einem vorhandenen Zeitplan. | [Startgruppe und Cron](../demo/gretljobs/scheduled/job.yaml) |
| Fachkontakt bei Fehler benachrichtigen | Wähle in `execution.failureNotifications` die von der Administration für den Branch freigegebenen Aliase. | [Fehlermails](OPERATIONS.md#fehlermails-und-abschlussmeldungen-konfigurieren) |

Die Feldregeln und Gradle-Bindungen stehen im Jobvertrag. Wenn du einen bestehenden Job umstellst, prüfe zuerst seine Parameter, Dateipfade und Abhängigkeiten vor und nach einer Freigabe. [Jobvertrag V2](../schema/README.md) · [Job umstellen](MIGRATION.md#job-umstellen)
