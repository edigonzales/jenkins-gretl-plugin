# Laufzeiten und Kompatibilität

Verifiziert am 28. November 2026. Die Projektreferenzen für den ursprünglichen Jobbestand und die Containerquellen stehen in [Migration](MIGRATION.md).

| Komponente | Grundlage und Prüfung |
| --- | --- |
| Jenkins Core und Controller | `2.580.3` ist die aktuelle LTS vom 25. November 2026. Controller `jenkins/jenkins:2.580.3-jdk21`, OCI-Index `sha256:161ec15b027ea80911256552191034bf2aaede1aa39dd06ca1fef60d9b585be5`. Plattformen umfassen `linux/amd64` und `linux/arm64`. [LTS-Changelog](https://www.jenkins.io/changelog-stable/#v2.580.3) |
| Java | Jenkins 2.580.x unterstützt Java 21 und 25. Für HPI-Build, Controller und Remoting gilt Java 21. Der lokale Maven-Prozess meldete Temurin 21.0.7. Controller und Agent meldeten Temurin 21.0.13.1+2. Die Java-Wahl für GRETL folgt den Original-Images. [Jenkins Java Support Policy](https://www.jenkins.io/doc/book/platform-information/support-policy-java/) |
| Maven-Pluginprojekt | Jenkins Plugin Parent `6.2250.va_d01d559a_209` und Jenkins BOM `bom-2.580.x:7436.v02974117228b_` werden mit Maven 3.9.15 verwendet. Der Compose-Build und der lokale Maven-Wrapper verwenden dieselbe Maven-Version. Die Demo-Pluginauflösung ist in [docker/plugins.txt](../docker/plugins.txt) fixiert. |
| Remoting | Jenkins-Core-POM für 2.580.3 deklariert `3386.v353e57a_1b_ea_0`. Agent-Basis `jenkins/inbound-agent:jdk21` mit geprüftem OCI-Index `sha256:38be636e3564556ded40bf0a1bcac52fd5c10e18e45997094cb4819e7bef6234` für unter anderem `linux/amd64` und `linux/arm64`. Die enthaltene Agent-JAR meldete `3396.ve02b_5cde31b_2`. |
| Docker und PostGIS | Die lokale Basis verwendet Engine 29.8.2 und Compose 5.5.1. Das per OCI-Index fixierte `sogis/postgis:16-3.4` ist für amd64 und arm64 verfügbar. Das Image enthält PostgreSQL 16.4 und PostGIS 3.4.2. Den Laufzeitnachweis der laufbezogenen Instanzen führt die [Abnahme](IMPLEMENTATION_STATUS.md). |
| GRETL 2 | `sogis/gretl:2@sha256:3849557c8f4c39dbcc55441c9741d722c651c93b6067d62dbd0a498aa35bf517`. Plattformen `linux/amd64` und `linux/arm64`. Lokal auf arm64 gemeldet: OCI-Versionslabel 2.2.528 und enthaltene JAR `gretl-2.3.528.jar`, BellSoft Java 8u362, Gradle 5.1.1. |
| GRETL 3 | `sogis/gretl:3@sha256:c23ffb8777636e2e1e6b0ed75e6589f6589850710af2d6ba529a3abb49d2a0b2`. Plattformen `linux/amd64` und `linux/arm64`. Lokal auf arm64 gemeldet: GRETL 3.2.863, Temurin Java 11.0.25+9, Gradle 7.6.4. |

Die GRETL-Versionsangaben stammen aus den Image-Labels und den mitgelieferten JARs. Java, Gradle, UID 1001, Projektverzeichnis und Init-Dateien wurden am arm64-Image geprüft. Ein Versionsaufruf belegt die Verfügbarkeit der Runtime. Den fachlichen Nachweis am installierten HPI führt die Abnahme separat.

Wartende Freigaben setzen nach einem Neustart mit gleicher Plugin-Version und erhaltenem Jenkins-Home fort. Im Docker-Backend setzt der Zugriff auf den bestehenden Processing-Container einen Agent am ursprünglich verwendeten Docker-Daemon voraus. Die üblichen externen Fach- und Publikationsdatenbanken bleiben in ihrer bestehenden Betriebsverantwortung.

## Bestehender Jenkins

Die lokal verfügbaren GRETL-Betriebsunterlagen nennen für den Controller `registry.redhat.io/ocp-tools-4/jenkins-rhel9:v4.16.0-1750858387` sowie für den Agent den Tag `v4.16.0-1750856372`. Das sind Konfigurationsindizien. Der Registry-Aufruf lieferte HTTP 401 mit verpflichtender Red-Hat-Anmeldung. Eine Auskunft des laufenden Systems lag nicht vor. Tatsächliche Core-, Java- und Remoting-Versionen sowie die HPI-Installation auf dem Bestand bleiben offen. Das HPI benötigt mindestens die in seinem Manifest genannte Jenkins-Basis und die deklarierten Plugin-Abhängigkeiten.

Eine spätere Bestandsprüfung erfasst freigegebene Image-Digests, `jenkins.war --version`, `java -version`, die Version von `agent.jar` und die Plugin-Aktivierung in einer isolierten Instanz. Produktionszugriff gehört nicht zu den lokalen Prüfungen.
