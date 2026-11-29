# Designsystem

Referenz ist das neutrale Datenwerkstatt-Theme. Das Plugin verwendet weisse Arbeitsflächen, helles Grau für Funktionsbereiche und gedämpftes Blau `#2B5C8A` für führende Aktionen. Die CSS-Tokens und die administrativ konfigurierbare Marke sind getrennt. Die [Herkunft](DESIGN_SYSTEM_PROVENANCE.md) nennt die Quellrevision.

- Semantische Tokens definieren Fläche, Text, Aktion, Auswahl, Kontur, Fokus und Status. Verwende das 4-px-Raster, 4-px-Controlradien, feine Trennlinien und genügend Abstand.
- Source Sans 3 (400, 500, 600 und sparsam 700) dient der Oberfläche. JetBrains Mono dient Log und Code. Assets werden lokal mit Systemfallback geladen.
- Die führende Aktion ist gefüllt, die zweite umrandet, nachgeordnete Aktionen flach. Destruktive Aktionen haben eine eigene semantische Rolle. Inhaltslinks sind unterstrichen. Ein Status enthält verständlichen Text.
- Eingaben erhalten sichtbare Labels und semantische Pflichtkennzeichnung, wenn erforderlich. Optionale Felder tragen „(optional)“. Fehler sind dem Feld zugeordnet und verfügen über lesbaren Text. Layout und Metadaten sind auch bei Textumbruch verständlich.
- Tab-Taste und native Controls ermöglichen eine vollständige Bedienung. Fokus ist sichtbar. Aktionsgruppen und beschriftete Metadaten können bei schmaler Breite umbrechen. Log und Tabellen dürfen lokal scrollen.
- Scope ist das Wurzelelement des Plugins. Theme und Marke sind getrennt. Assets, Links und Aktionen verwenden den Jenkins-Kontextpfad.

## Komponentenreferenz

| Element | Einsatz und zu prüfende Zustände |
| --- | --- |
| Hauptnavigation | Jobs und Ausführungen mit erkennbarer aktiver Route und zusätzlichem Tastaturfokus. |
| Jobzeile | Name, Beschreibung, beschriftete Metadaten und eine Startaktion. Katalogfehler erscheinen am betroffenen Eintrag. |
| Feld und Aktionsgruppe | Zugeordnete Hilfe und Fehler, Optionalzusatz, ausstehende Übertragung und stabile Bedienung bei Textvergrösserung. |
| Laufzeile und Status | Job, Nummer, Zeit, Auslöser und lesbarer Status. Link öffnet den konkreten Lauf. |
| Resultate und Freigabe | Semantische Ergebnisliste, Auftragsbeschreibung, Kommentar und klar gewichtete Entscheidungen. |
| Log | Lokale Monospace-Schrift, inkrementeller Text, Suche im geladenen Umfang sowie der vollständige native Download. |

Die Oberfläche verwendet das Wurzelelement `.gretl` und die semantischen `--dw-*`-Tokens in [gretl.css](../src/main/webapp/gretl.css). Die Jobliste nutzt `.gretl-job` mit Name, Beschreibung und beschriftetem Bereich. Eingaben und Aktionsgruppen nutzen `.gretl-field` und `.gretl-actions`. Ausführungen verwenden die semantische Tabelle `.gretl-table` mit Textstatus `.gretl-status`. Primäraktionen nutzen `.gretl-button`. `.gretl-secondary` kennzeichnet die umrandete zweite Gewichtung. Das Laufdetail gruppiert Ablauf, Ergebnisse, Parameter und Log. Ein natives `details`-Element hält technische Metadaten nachgeordnet. Die Abbruchaktion ist umrandet und destruktiv. Das Log nutzt `.gretl-log` mit lokaler Monospace-Schrift und eigenem Scrollbereich. Die Suche markiert wörtliche Treffer im geladenen Ausschnitt. Jenkins liefert im Browser inkrementell die letzten angezeigten 100 000 Zeichen und einen vollständigen Download. Im Laufdetail zeigt die Freigabekomponente Prüfauftrag und erlaubte Entscheidungen am nativen Input. Der Warnstatus «Freigabe erforderlich» ist zugleich ein Listenfilter.

Unter `unclassified.gretl` in JCasC stehen `productName`, der optionale `organizationName` und `brandLogo`. Das Standardlogo wird mit dem Plugin ausgeliefert. Ein angepasstes Logo darf im lokalen Jenkins-`userContent` liegen. Der Katalog verwendet ein natives Auswahlfeld für die aktuell verfügbaren Branches. Bei einem einzelnen verfügbaren Branch entfällt das Feld, solange dieser Branch angezeigt wird. Nach einer Branch-Löschung bleibt die Auswahl für den Wechsel zu einem verfügbaren Branch bedienbar.

Die [Browserprüfung](../integration-tests/navigation.spec.cjs) verwendet das installierte HPI und echte Jobs und Läufe. Sie prüft Tastaturfokus, 200 Prozent Textgrösse, schmale Breite, den Jenkins-Kontextpfad und den CSS-Geltungsbereich. Die veränderte Textgrösse simuliert Textvergrösserung. Die Abnahme beim nativen Browserzoom ist damit noch offen.
