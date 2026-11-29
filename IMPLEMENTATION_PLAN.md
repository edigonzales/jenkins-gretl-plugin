# Implementierungsplan

Die [Spezifikation](SPEC.md) beschreibt den Funktionsumfang und die Abnahme. Der [Implementierungsstand](docs/IMPLEMENTATION_STATUS.md) führt Belege und Lücken.

| Phase | Lieferumfang | Erforderlicher Nachweis |
| --- | --- | --- |
| P0 | Originalquellen, Abgrenzung, Architektur und Schema-Grundentscheidungen. AGENTS.md und fünf Skills. | Referenzstände und Laufzeitbasis geprüft. Offene externe Voraussetzungen bezeichnet. |
| P1 | Ein HPI, Maven-Wrapper, Compose mit Controller, Agents, JCasC, Git-Fixture und Original-Images. PostGIS wird laufbezogen gestartet. | Installiertes HPI und tatsächliche Jobs für GRETL 2 und 3, Dateirechte, Eingabe, Artefakt und Abbruch. |
| P2 | Verbindliches Schema, Validierung, administratives Profil mit Agent-Label und zentrale Pipeline. | Einfacher YAML-Job ohne eigenes Jenkinsfile. Fehlerbelege für ungültige Definitionen, ungültige Profil-Labels und kein Label-Fallback. |
| P3 | Branchkatalog, automatische native Jobzuordnung, unveränderlicher Start und Historie. | Branch-only-Job startet unmittelbar. Push zwischen Formular und Start ändert den Run nicht. |
| P4 | Datenwerkstatt-Regeln, lokale Assets, Komponentenreferenz, Navigation und echte Listen. | Berechtigungsgefilterte reale Katalog- und Laufdaten unter einem Kontextpfad. |
| P5 | Startformular mit sämtlichen Typen, serverseitiger Prüfung und laufbezogenen Uploads. | Reale Parameter- und Dateiverarbeitung, Sonderzeichen, Rechte und negative Eingaben. |
| P6 | Queue, Laufdetail, Abbruch, Resultate, Artefakte und inkrementelles Log. | Installiertes HPI mit lesenden, startenden und abbrechenden Zugängen sowie direkten Endpunkten. |
| P7 | Native Freigaben und ausdrücklich konfigurierte Wiederholungsprüfungen setzen denselben Lauf fort. Benötigte Dateien und die eigene Processing-Instanz bleiben bei einer Freigabe verfügbar. Die Pipeline räumt die Instanz am Laufende auf. | Nach Browserwechsel und Controller-Neustart setzen Datei- und Processing-Freigaben mit Ersatzagent fort. Für Processing verwendet der Ersatzagent denselben Docker-Daemon. Benötigter Datenverlust stoppt vor der Publikation. Abbruch, Fristablauf und fehlgeschlagener Datenbankstart bereinigen laufbezogene Ressourcen. |
| P8 | Zeitpläne, Folgestarts, explizite Processing- und Volume-Anforderungen, Branch-Freigaben, Sperren und Betriebsregeln. | Automations-, Ressourcen- und Konkurrenzgrenzen, Fehlerfälle und kontrollierter Neustart ohne doppelten Folgelauf. |
| P9 | Abnahme des gebauten HPI, Korrekturen und Vereinfachung, Betriebs- und Abschlussdokumentation. | AT-01–AT-18 pro Nachweis ausgewiesen und Gesamtabnahme belegt. |

Die Reihenfolge gilt für die Implementierung. Falls eine externe Voraussetzung fehlt, bleibt ihr Nachweis offen. Davon unabhängige Arbeit läuft weiter. Substanzielle Änderungen erhalten die in [AGENTS.md](AGENTS.md) vorgesehenen Reviews. Zusätzliche Audits erfolgen auf Auftrag.
