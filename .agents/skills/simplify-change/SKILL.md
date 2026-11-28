---
name: simplify-change
description: Findet im GRETL-Plugin-Entwurf oder Diff konkret entfernbaren Code und doppelte Mechanismen.
---

1. Lies die betroffenen Anforderungen und [Architekturgrenzen](../../../docs/ARCHITECTURE.md).
2. Verfolge die tatsächlich verwendeten Aufrufer jeder neuen Schicht. Prüfe, ob Jenkins, bestehender Plugin-Code oder ein direkter Aufruf dieselbe Aufgabe übernehmen kann.
3. Suche nach parallelen Vertragsfassungen, überflüssigen Wrappern, Erweiterungspunkten ohne Verbraucher und eigenen Mechanismen für vorhandene Jenkins-Funktionen.
4. Nenne Fundstelle, heutigen Verbraucher, konkrete Kürzung und Verhaltens- oder Testfolgen. In einer Reviewrunde bleiben Produktdateien unverändert.
