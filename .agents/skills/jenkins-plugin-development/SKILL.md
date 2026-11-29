---
name: jenkins-plugin-development
description: Leitet Änderungen an Jenkins-APIs, Pipeline-Zustand, Remoting, ACLs und HPI-Packaging dieses Plugins.
---

1. Prüfe [Architektur](../../../docs/ARCHITECTURE.md) und [Versionen](../../../docs/COMPATIBILITY.md) vor der Wahl von APIs oder Dependencies. Verwende Jenkins-APIs der festgelegten LTS-Basis.
2. Prüfe beim Start das konkrete Item und seine Repository-Revision. Jenkins- und Agent-Rechte gehören an den serverseitigen Einstieg. CPS erhält serialisierbare Identitäten und fachliche Werte. Secretwerte bleiben in Jenkins Credentials.
3. Teste Änderungen an Queue, Input und Run-Lebenszyklus am Harness und am installierten HPI. Prüfe Agent- und Controller-Wechsel an den betroffenen Phasengrenzen. GRETL verwendet Java und Gradle seines Images.
4. Baue mit dem im [README](../../../README.md) dokumentierten Wrapper `./mvnw -B -ntp clean verify`. Kontrolliere Abhängigkeiten und Ressourcen im HPI.
