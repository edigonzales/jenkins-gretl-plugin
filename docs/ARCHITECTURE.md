# Architektur

## Jenkins und Jobvertrag

Ein normales Maven-Plugin baut ein HPI. Java integriert Git, Jobvertrag, ACL, native Queue und Laufmetadaten. Eine Pipeline-Ressource im HPI orchestriert die GRETL-Tasks und Jenkins-Inputs. Jenkins besitzt Benutzer, Queue, Laufzustand, Logs und Artefakte. Die Oberfläche verwendet Jenkins-Views mit lokalem CSS und wenig JavaScript.

`job.yaml` liegt neben `build.gradle` und enthält den Schema-Versionswert `1`. Das Schema wird aus `schema/` ins HPI gepackt und dort serverseitig verwendet. Der Parser prüft Typen, unbekannte und doppelte Felder. Semantische Prüfungen ergänzen die administrativen Zuordnungen, Namens-/Pfadgrenzen und Beziehungen zwischen Feldern. Das Ablaufmodell umfasst geordnete Tasks, deklarierte Ergebnisse, Inputs und explizite Wiederholungs-Tasks. Gradle enthält die fachliche Logik.

Ein explizites Jenkins-Label muss ein zugelassenes einzelnes Label sein und zum ausgewählten Laufzeitprofil passen. Die Administration bestimmt Image-Digest, Agent, Zielumgebung, Netze, Credentials, Volumes und Ressourcen. JCasC gibt die Branches der Quelle und die Branchliste je Profil vor. Beide Listen müssen den Branch zulassen. Die Kombination aus Branch und Profil begrenzt den zulässigen Zielzugriff. Der Controller hat null Build-Executors. Der Remoting-Prozess verwendet Java 21. Die Original-Images verwenden ihre eigene Java-/Gradle-Version.

## Identität und Rechte

Eine konfigurierte Quelle, der Branch und der repositoryrelative Jobpfad bestimmen genau ein natives Jenkins-Item. Der Itemname enthält die drei NUL-getrennten UTF-8-Komponenten als Base32 in Kleinbuchstaben ohne Padding und mit Präfix `gretl-`. Die Kodierung berücksichtigt die Jenkins-Namenssuche ohne Beachtung der Gross-/Kleinschreibung. Ein zu langer Name wird mit Jobpfad gemeldet. Die Katalogdefinition bindet diese Identität an einen konkreten Git-Commit. Ein Startformular erhält einen vom Controller signierten, 30 Minuten gültigen Nachweis für Benutzer, Quelle, Branch, Jobpfad und Commit. Der Start prüft ihn samt aktuellen Item-Rechten und liest das Schema an dieser Revision erneut. Queue und Run tragen validierte Parameter, Definition, Revision, aufgelöstes Profil und die Plugin-Version. Der Checkout verwendet den exakten Commit. Die Pipeline verwendet beim Wiederanlauf die gespeicherte Ausführung und das fixierte Image. Credential-IDs werden im zugelassenen Kontext aufgelöst.

Der Start prüft die Berechtigungen bereits am vorgesehenen Item. Erst eine gültige und autorisierte Definition wird beim direkten Start als natives Item gespeichert. Katalog- und Direktzugriffe prüfen die Berechtigungen des zugehörigen nativen Jenkins-Items. Automatische Provisionierung übernimmt administrativ gesetzte Rechte, ohne einem Job das Recht zu geben, sie zu erweitern. An der nativen Queue-Grenze werden Starts ohne zuvor validierten Startkontext vor dem Einreihen abgewiesen. Der Katalog findet Jobdefinitionen automatisch am gewählten Git-Branch. Gültige, für den Benutzer lesbare Items entstehen bei der Erkennung oder beim ersten berechtigten Start. Branchlöschungen beeinflussen Sichtbarkeit und Startbarkeit, während Jenkins die vorhandene Historie behält. Die Aufbewahrungsregel für Läufe folgt in P8.

## Container und Freigabe

Der Agent startet einen Original-GRETL-Container mit seinem laufbezogenen Workspace. Die Demo verwendet dafür ein benanntes Workspace-Volume mit einem abgegrenzten Unterpfad für den Run. Der Ausführungspfad ruft Gradle im Image mit der mitgelieferten Init-Datei auf. Werte kommen als Gradle-Projektproperties über die Prozessumgebung in den Build. Das ist erforderlich, weil die mitgelieferten `gretl`-Skripte Argumente mittels unquotierter Shell-Erweiterung aufspalten. Der Grenztest umfasst Zeilenumbrüche und Metazeichen. Der Originaldateiname wird als Datenwert übergeben. Uploads werden vor dem Einreihen begrenzt gestreamt und an die native Queue-/Run-Lebensdauer gebunden.

Die Pipeline sichert benötigte Dateien und Checkpoints in nativen Run-Stashes und Artefakten. Ein externer, laufbezogener PostGIS-Zustand überlebt den Agent. Freigabepunkte verwenden Jenkins Input ausserhalb von Agent- und Containerblöcken. Wiederholungen erhalten eindeutige Input-IDs. Für die Abnahme bleiben HPI-Version und Controller-Speicher über den Neustart erhalten.

## Automation und Betrieb

Erfolg für einen Folgestart steht beim Jenkins-Abschluss mit `Result.SUCCESS` fest. Die nachgelagerte Einreihung prüft Branch, Commit, Ziel und Parameter unter einer administrativ begrenzten Identität. Der Vorgängerlauf protokolliert je Ziel Einreihungszustand und Queue-/Run-Verweis. Lehnt Jenkins die Einreihung ab oder fehlt das Ziel, zeigt der Vorgänger einen Folgestartfehler mit Ursache und behält sein fachliches Ergebnis. Ein mehrdeutiger Einreihungszustand bleibt sichtbar und wird anhand der nativen Queue- und Run-Identitäten abgeglichen. Jeder Vorgänger ist ein eigenständiger Auslöser.

Zeitpläne prüfen die administrative Freigabe für Branch und Zielumgebung vor dem Einreihen. Normale Konkurrenz wird pro Item kontrolliert. Jobs mit gemeinsamem externem Schreibziel verwenden bei Bedarf denselben administrativ zugeordneten Jenkins-Lock. Jenkins verwaltet Aufbewahrung, Abbruch und konfigurierte Benachrichtigungen.
