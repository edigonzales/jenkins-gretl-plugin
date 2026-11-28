---
name: review-change
description: Prüft unabhängig einen benannten Diff des Jenkins-GRETL-Plugins auf Verhalten, Regressionen, Rechte und Testabdeckung.
---

1. Lies den Auftrag und die betroffenen Verträge in [SPEC.md](../../../SPEC.md). Halte Basis, geprüfte Revision und Umfang fest.
2. Folge Änderungen von ihren regulären Einstiegen bis zu Jenkins- und GRETL-Nebenwirkungen. Prüfe insbesondere direkte Endpunkte, native Berechtigungen, Queue und Wiederanlauf, soweit betroffen.
3. Führe gezielte Tests anhand konkreter Fehlerhypothesen aus. Ziehe bei grösseren Änderungen den benachbarten Skill `simplify-change` hinzu. Belasse Änderungen an Produktdateien bei der implementierenden Person.
4. Nenne je Befund Fundstelle, Auslöser, Auswirkung und erforderliche Korrektur. Liste ausgeführte Prüfungen und offene Belege. Kennzeichne eine Selbstprüfung ausdrücklich.
