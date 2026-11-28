# Designsystem

Referenz ist das neutrale Datenwerkstatt-Theme. Das Plugin verwendet weisse Arbeitsflächen, helles Grau für Funktionsbereiche und gedämpftes Blau `#2B5C8A` für führende Aktionen. Bedingungen, Gestaltung und Marke werden zentral gepflegt. Die [Herkunft](DESIGN_SYSTEM_PROVENANCE.md) nennt die Quellrevision.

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

P4 ergänzt diese Referenz um die tatsächlich eingesetzten Styles und Tests. Gezielte Tests nutzen das installierte HPI und prüfen Tastatur, vergrösserten Text, schmale Breite, Kontextpfad und fremde Jenkins-Ansichten.
