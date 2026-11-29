# Spezifikation Jenkins GRETL Plugin V1

## Anforderungen

| ID | Vertrag |
| --- | --- |
| REQ-01 | Ein Jenkins-HPI enthält die zentrale Pipeline und die Oberfläche. Ein administrativ zugelassenes Git-Repository liefert Jobdateien. Jenkins stellt Queue, Jobs, Runs, Pipeline, Input, ACLs, Log und Artefaktverwaltung bereit. |
| REQ-02 | `job.yaml` liegt neben `build.gradle`. Ein versioniertes Schema und semantische Prüfungen erkennen unbekannte, doppelte, fehlerhafte und widersprüchliche Angaben. Ein Fehler nennt Job, Feld und Ursache und lässt andere Katalogeinträge benutzbar. |
| REQ-03 | Die Definition enthält Name, Kurzbeschreibung, Suchmetadaten, ein explizites `nodeLabel`, ein passendes administratives Profil und geordnete benannte GRETL-Tasks sowie gegebenenfalls Inputs und Wiederholungsprüfungen. Ein erlaubtes Label ohne Agent bleibt in der Jenkins-Queue. |
| REQ-04 | Text, Mehrzeilentext, Ganzzahl, Boolean, feste Auswahl und Datei unterstützen passende Defaults, Pflicht/optional und Grenzen. Parameter binden explizit an Gradle-Properties oder Uploadpfade. Unbekannte Eingaben und ungültige Werte werden serverseitig abgewiesen. Sonderzeichen bleiben unverändert. |
| REQ-05 | Uploads haben serverseitige Grössen- und Dateitypgrenzen. Der Originalname bleibt als fachlicher Wert verfügbar. Ein sicherer laufbezogener Pfad und temporäre Aufbewahrung schützen gegen Manipulation, Kollision und verwaiste Dateien. |
| REQ-06 | Katalogidentität ist Quelle, Branch und Jobpfad. Definitionen sind an einen Commit gebunden. Mit `branches: ['*']` erkennt der Katalog neue Branches der konfigurierten Git-Quelle automatisch. Ein Job mit zugelassenem Profil ist nach Katalogerkennung ohne Einzel-Freigabe des Branches startbar. Branch- oder Joblöschung entfernt weder wartende Läufe noch Historie. |
| REQ-07 | Das authentisierte Formular bindet Benutzer, Item und Revision. Geprüfte Definition, Parameter, Pipeline, Plugin-Version, konkretes Image und Checkout gehen in die native Ausführung ein. Fehlende Revisionen sind erklärbare Fehler. Admin-Profiländerungen ändern den aktiven Lauf nicht. Berechtigungen werden aktuell geprüft. |
| REQ-08 | GRETL 2 und 3 laufen unverändert in gepinnten Original-Images auf separaten Agents. Profile bestimmen Images, Ressourcen, Volumes, Netze und Credential-Referenzen. Externe Schreibziele können mit einem gemeinsamen nativen Lock branchübergreifend serialisiert werden. |
| REQ-09 | Native Jenkins-Inputs nennen Prüfauftrag, Ergebnisse, Frist und zugelassene Freigebende. Benutzer können denselben Lauf freigeben oder abbrechen. Abgelaufene Fristen beenden das Warten. Deklarierte Wiederholungsprüfung erhält einen neuen Input und eine neue Runde. Review-Verweise zeigen nur auf sichere, zugelassene Ziele. Person, Zeit, Entscheidung und Kommentar bleiben nachvollziehbar. Die native Jenkins-Semantik für Administratoren und Abbruchberechtigte gilt auch an direkten Input-Endpunkten. Alte oder wiederholte Entscheidungen setzen den Lauf höchstens einmal fort. |
| REQ-10 | Derselbe Lauf übersteht einen Controller-Neustart mit demselben HPI, sofern benötigte externe Ressourcen verfügbar bleiben. Deklarierte Dateien bleiben auch beim Ersatz von Agent und Workspace erhalten. Bei agentunabhängigem Zustand wartet die Freigabe ohne Executor. Optionale temporäre Processing-Datenbanken bleiben so lange verfügbar, wie derselbe Lauf sie benötigt. Eine daran gebundene Ausführungsumgebung und gegebenenfalls ihr Executor dürfen mit dokumentierter Frist bestehen bleiben. Geht benötigter Processing-Zustand verloren, scheitert der Lauf verständlich vor Publikation und Erfolgs-Folgestarts. Automatische Wiederherstellung gehört nicht zu V1. Dauerhaft betriebene externe Datenbanken behalten ihre eigene Lebensdauerverwaltung. |
| REQ-11 | Nur administrative Freigaben aktivieren Zeitpläne in bestimmten Branches und Umgebungen. Sie fixieren die Revision beim Einreihen und validieren die Eingaben. |
| REQ-12 | Ausschliesslich ein erfolgreicher abgeschlossener Jenkins-Lauf löst asynchrone Folgejobs an demselben Branch und Commit aus. Die Parameterzuordnung ist explizit. Zielrechte, fehlende Ziele, Zyklen und wiederholtes Einreihen werden geprüft. Queue- oder Folgefehler bleiben sichtbar und beeinflussen das Resultat des Vorgängers nicht. |
| REQ-13 | Jenkins-Aufbewahrung, Laufzeitlimit, Konkurrenzkontrolle und vorhandene Benachrichtigungsmechanismen sind konfigurierbar. Arbeitsbereiche und temporäre Ressourcen sind laufbezogen. |
| REQ-14 | Jobs, Job starten, Ausführungen, Laufdetail und Freigabe im Laufdetail zeigen echte Daten. Queue, Fehler, Abbruch, Warten, Erfolg und Leere erhalten verständliche Texte. Detailansichten zeigen Ablauf, technische Angaben, Parameter, Artefakte, verknüpfte Läufe und ein inkrementelles, durchsuchbares und vollständig ladbares Log. |
| REQ-15 | Jenkins Security Realm, ACLs und CSRF gelten für GUI und Direktzugriff. Admins verwalten erlaubte Branches, Ausführungsprofile und Zielumgebungen. Jobdateien erweitern keine Rechte. Uploads und Texte werden sicher behandelt, Secrets verbleiben in Jenkins Credentials. |
| REQ-16 | Die Oberfläche folgt dem [Designsystem](docs/DESIGN_SYSTEM.md), verwendet lokale Assets, bleibt unter Jenkins-Kontextpfaden nutzbar und wirkt ausschliesslich im Pluginbereich. |
| REQ-17 | Ein frischer Checkout mit Docker Compose baut und installiert das HPI mit synthetischen Benutzern, separaten Agents, Original-Images, lokaler Git-Fixture und PostGIS. Die Demo-Jobs im Repository decken die Abnahme ohne individuelle Jenkinsfiles ab. |

## Abnahmekriterien

| ID | Beobachtbarer Nachweis |
| --- | --- |
| AT-01 | Ein frischer Compose-Start liefert bedienbares Jenkins, aktives HPI, null Controller-Executors und separate Online-Agents. |
| AT-02 | GRETL 2 und 3 erzeugen im jeweils originalen Image erwartete fachliche Ergebnisse. |
| AT-03 | Ein Job auf einem nach dem Jenkins-Start angelegten Branch erscheint und startet im automatischen Modus ohne Main-Merge, Änderung der Jenkins-Konfiguration oder manuelle Provisionierung. |
| AT-04 | Branch-Push nach Formular, in der Queue und während Freigabe verändert weder Definition, Code noch aufgelöstes Image des Runs. |
| AT-05 | Fehlende, leere und unzulässige Labels werden abgewiesen. Ein erlaubtes Label ohne passenden Agent wartet ohne Fallback. |
| AT-06 | Alle Eingabetypen, Sonderzeichen, Uploadinhalt und Originaldateiname erreichen den echten GRETL-Job. Fehlerfälle werden serverseitig abgewiesen. |
| AT-07 | Die fünf Ansichten unterscheiden Jobs und Läufe. Reale Zustände und Aktionen einschliesslich wartender Freigaben sind sichtbar. |
| AT-08 | Logs, Artefakte, Start und Abbruch funktionieren. Der Abbruch beendet GRETL und räumt laufbezogene temporäre Ressourcen auf. |
| AT-09 | Nach Schliessen des Browsers und einem Controller-Neustart bleiben der wartende native Lauf und seine Freigabe erhalten. Derselbe Lauf verwendet weiter die festgelegte Definition, Revision und das aufgelöste Image. Für den Dateifall setzt ein Ersatzagent den Lauf mit den erhaltenen Dateien fort. |
| AT-10 | Ein Lauf mit optionaler Processing-Datenbank verwendet nach einem Controller-Neustart und der Freigabe den vorbereiteten, erhaltenen Zustand. Eine dafür erforderliche Ausführungsumgebung darf bestehen bleiben. Ein gezielter Verlust des benötigten Zustands führt zu einem verständlichen Fehler ohne Publikation oder Erfolgs-Folgestart. Abschluss, Abbruch und Fristablauf räumen die laufbezogenen Ressourcen gemäss Regel auf. |
| AT-11 | Erneute Prüfung, Ablehnung, Fristablauf, doppelte Entscheidungen und veraltete Formulare zeigen das festgelegte Verhalten. |
| AT-12 | Erfolg startet das richtige Ziel mit fixierter Revision und expliziten Werten. Fehler und Abbruch starten nichts. Wiederholung und kontrollierter Neustart erzeugen keinen doppelten Folgelauf. |
| AT-13 | Zeitpläne laufen nur im zugelassenen Kontext. Ressourcenprofile, Volumes und Konkurrenzregeln funktionieren. |
| AT-14 | Lesen, Start, Log, Artefakt, Abbruch und Freigabe sind in der GUI und bei Direktaufrufen wirksam getrennt. |
| AT-15 | Designsystem, Tastatur, vergrösserter Text und Kontextpfad sind im installierten Plugin geprüft. Fremde Jenkins-Ansichten sind von dessen CSS unberührt. |
| AT-16 | `simple_gretl2`, `simple_gretl3`, `parameters`, `file_upload`, `database_processing`, `review`, `review_repeat`, `review_processing_db`, `upstream`, `downstream`, `scheduled`, `failure` und `branch_only` laufen ohne individuelles Jenkinsfile. |
| AT-17 | Schema, Dokumentation, Befehle, AGENTS.md und fünf Repository-Skills stimmen mit dem Produkt überein. |
| AT-18 | Der getestete Artefaktstand entspricht dem installierten gebauten HPI. Ausgeführte Prüfungen und offene Verifikationslücken sind ausgewiesen. |

Die Architekturgrenzen und die Abgrenzung zum Bestandsbetrieb stehen in [Architektur](docs/ARCHITECTURE.md) und [Migration](docs/MIGRATION.md).
