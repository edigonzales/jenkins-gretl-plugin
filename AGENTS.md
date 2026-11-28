# Repository-Anweisungen

Prüfe Gitstatus, Ausgangscommit und betroffene Aufrufer. Bewahre vorhandene Änderungen. Der Auftrag läuft auf `codex/jenkins-gretl-plugin-v1`. Push, Merge, Release und Eingriffe in produktive Systeme erfordern einen ausdrücklichen Auftrag.

Die [Spezifikation](SPEC.md) führt die prüfbaren Anforderungen. Der [Plan](IMPLEMENTATION_PLAN.md) ordnet P0–P9. Halte ausgeführte Prüfungen, Befunde und offene Nachweise im [Implementierungsstand](docs/IMPLEMENTATION_STATUS.md) fest. Committe nachvollziehbar pro Phase.

Ein Maven-Projekt baut ein HPI mit einer zentralen Pipeline. Verwende Jenkins für Queue, ACLs, Logs, Artefakte, Freigaben und Abbruch. GRETL bleibt in den Original-Images. Halte Jobvertrag, Katalog und Laufidentität gemäss [Architektur](docs/ARCHITECTURE.md) zusammen. Begründe neue Klassen und Abhängigkeiten mit einem Aufrufer oder einer technischen Grenze.

Die Build- und Testbefehle stehen im [README](README.md). Stand P0 sind Maven-Wrapper und Compose geplant. Ab P1 muss der installierte Testaufbau das verifizierte HPI verwenden.

- [review-change](.agents/skills/review-change/SKILL.md) für unabhängige Reviews substanzieller Änderungen und vor Abschluss.
- [simplify-change](.agents/skills/simplify-change/SKILL.md) im gleichen Review bei grösseren Entwürfen und Umbauten.
- [jenkins-plugin-development](.agents/skills/jenkins-plugin-development/SKILL.md) für Jenkins-, Pipeline- und Packaging-Änderungen.
- [integration-testing](.agents/skills/integration-testing/SKILL.md) für Prüfungen am installierten HPI.
- [design-system](.agents/skills/design-system/SKILL.md) für Änderungen an der Oberfläche.
