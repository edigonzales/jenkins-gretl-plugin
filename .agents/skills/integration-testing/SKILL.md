---
name: integration-testing
description: Prüft das gebaute und installierte Jenkins-HPI mit Compose, echten Agents, Original-GRETL und Chromium.
---

1. Verwende den Build und den projektbezogenen Compose-Start im [README](../../../README.md), sobald P1 diese bereitstellt. Kontrolliere Plugin-Aktivierung, Controller ohne Executor und passende Agents.
2. Starte fachliche Demos über ihre regulären Einstiege. Prüfe Ausgaben, Artefakte, Rechte und gegebenenfalls Queue, Prozessabbruch und Neustart. Prüfe die im Diff betroffenen Kriterien in [SPEC.md](../../../SPEC.md).
3. UI-Tests steuern den installierten Jenkins. Neustarttests schliessen den Browser, ersetzen Agent und Workspace gezielt und prüfen dieselbe Run-ID.
4. Halte Revision, tatsächlich ausgeführte Befehle, Ergebnisse und blockierte Belege im [Implementierungsstand](../../../docs/IMPLEMENTATION_STATUS.md) fest. Räum ausschliesslich Ressourcen dieses Projekts auf.
