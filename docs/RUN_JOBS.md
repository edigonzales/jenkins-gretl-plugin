# GRETL-Jobs starten und freigeben

Melde dich in Jenkins an und öffne die GRETL-Oberfläche deiner Instanz unter `/gretl/` relativ zur Jenkins-Basis-URL. In der lokalen Demo kannst du als `demo-starter` einen Job starten und als `demo-review` eine Freigabe erteilen. Beide Demo-Konten verwenden ihren Namen als Passwort. [Lokale Compose-Demo](../README.md#lokale-compose-demo)

## Job starten

1. Öffne **Jobs** und wähle den **Branch**, wenn eine Auswahl angezeigt wird. Wenn ein neuer Branch erwartet wird, klicke auf **Aktualisieren** und wähle ihn anschliessend aus.
2. Suche den Job und öffne über **Job starten** sein Formular. Prüfe den Branch und fülle die angezeigten Pflichtfelder aus. Beachte bei Uploads die Feldhinweise. Bei einer abgelehnten Datei zeigt Jenkins einen Hinweis zur Ursache an.
3. Klicke im Formular auf **Job starten**. Jenkins reiht den Job ein und zeigt **Ausführungen** an. Ein Lauf mit Status **Wartet** zeigt den Wartegrund, sofern Jenkins einen meldet. Klicke bei Bedarf auf **Aktualisieren**.

Fehlt **Job starten**, prüfe den gewählten Branch und den Hinweis beim Job. Der Start braucht das Jenkins-Startrecht sowie die Freigabe für das Profil und die angeforderten Ressourcen.

## Lauf verfolgen und Ergebnis herunterladen

Wähle unter **Ausführungen** beim betreffenden Job **Lauf öffnen**, sobald eine Laufnummer erscheint. Das Laufdetail zeigt den Status und die Schritte unter **Ablauf**. Unter **Ergebnisse** kannst du die vom Job bereitgestellten Dateien herunterladen. Im Log kannst du die geladene Ausgabe durchsuchen oder über **Vollständiges Log herunterladen** sichern.

Bei einem fehlgeschlagenen Lauf findest du die Ursache im Log. Gib bei Rückfragen den Link zum Lauf an. Den Branch siehst du in der Laufübersicht und den Git-Commit unter **Technische Details**. Mit Abbruchrecht kannst du einen eingereihten Eintrag über **Abbrechen** und einen gestarteten Lauf über **Lauf abbrechen** beenden.

![Erfolgreicher Demo-Lauf mit Ausführungsschritt, Ergebnisdatei und Log](images/gretl-laufdetail.png)

## Prüfauftrag bearbeiten

1. Öffne **Ausführungen** und klicke auf **Freigabe erforderlich**. Öffne den betreffenden Lauf.
2. Lies unter **Freigabe** den Prüfauftrag und die **Frist je Prüfrunde**. Öffne die bereitgestellten Prüfdateien unter **Ergebnisse**. Erfasse bei Bedarf einen Kommentar, wenn ein Kommentarfeld angeboten wird.
3. Wähle die passende Aktion. **Freigeben** setzt denselben Lauf fort. **Erneut prüfen** startet bei entsprechend konfigurierten Jobs eine neue Prüfrunde, die einen eigenen Entscheid braucht. **Abbrechen** beendet den wartenden Lauf. Jenkins beendet das Warten auch bei Fristablauf.

In der Demo kannst du als `demo-starter` auf `main` den Job **Datei prüfen und freigeben** starten. Wechsle danach zu `demo-review`, öffne die Prüfdatei und gib den Lauf frei. Nach dem Abschluss erscheint das Publikationsergebnis unter **Ergebnisse**.

![Wartender Demo-Lauf mit Prüfdatei, Prüfauftrag, Frist und Freigabeknöpfen](images/gretl-freigabe.png)
