---
name: integration-testing
description: Prüft das gebaute und installierte Jenkins-HPI mit Compose, echten Agents, Original-GRETL und Chromium.
---

1. Verwende den Build und den projektbezogenen Compose-Start im [README](../../../README.md). Kontrolliere Plugin-Aktivierung, Controller ohne Executor und passende Agents.
2. Starte fachliche Demos über ihre regulären Einstiege. Prüfe Ausgaben, Artefakte, Rechte und gegebenenfalls Queue, Prozessabbruch und Neustart. Prüfe die im Diff betroffenen Kriterien in [SPEC.md](../../../SPEC.md).
3. UI-Tests steuern den installierten Jenkins. Freigabetests schliessen den Browser, starten den Controller neu und prüfen dieselbe Run-ID. Ersetze Agent und Workspace im Dateifall. Prüfe optionales Processing mit erhaltenem Zustand und bei gezieltem Verlust eigens angelegter Testressourcen.
4. Halte Revision, tatsächlich ausgeführte Befehle, Ergebnisse und blockierte Belege im [Implementierungsstand](../../../docs/IMPLEMENTATION_STATUS.md) fest. Räum ausschliesslich Ressourcen dieses Projekts auf.
