# Bestandsanalyse und Migration

## Verwendete Quellen

| Repository | Revision | Gelesene Grundlagen |
| --- | --- | --- |
| [sogis/gretljobs](https://github.com/sogis/gretljobs/tree/48c2bbc668baa12a15f1e1c3d775d995332b37fa) | `48c2bbc668baa12a15f1e1c3d775d995332b37fa` | Joblayout, README, Jenkinsfile-Dokumentation, Generator, Standard- und spezielle Jenkinsfiles, 220 Dateien `job.properties`. |
| [sogis/gretl](https://github.com/sogis/gretl/tree/a9222dc0ffd08f8f76570e998101db041822df71) | `a9222dc0ffd08f8f76570e998101db041822df71` | README, Runtime-Dockerfiles, Gradle-Init und `gretl`-Launcher. Die Image-Quellen für die gepinnten Tags tragen die Revisionen [2.2.528](https://github.com/sogis/gretl/tree/e765aa2444f8ffee9a197d4bcf5b66a21d71f3ec) und [3.2.863](https://github.com/sogis/gretl/tree/d3e4e1c040d1aa4dc750ef3f4efeb67541a254ce). Die Launcher dieser Revisionen wurden ebenfalls geprüft. |
| [sogis/dateninfrastruktur-datenwerkstatt](https://github.com/sogis/dateninfrastruktur-datenwerkstatt/tree/3b385385c9dd6a8378dc22c427a090231090dd00) | `3b385385c9dd6a8378dc22c427a090231090dd00` | Neutrales Design, CSS-Tokens, Iconquelle, Fonts und Lizenzen. |
| [edigonzales/gretl-runtime](https://github.com/edigonzales/gretl-runtime/tree/aeba63d8418fb867149f879baa6a5d8fb07b2eca) | `aeba63d8418fb867149f879baa6a5d8fb07b2eca` | AGENTS.md, Review und Vereinfachung. |
| [edigonzales/hop-vector-raster-plugin](https://github.com/edigonzales/hop-vector-raster-plugin/tree/57833dc15a47e03b39c0dda007199cc0033668bc) | `57833dc15a47e03b39c0dda007199cc0033668bc` | Bauen, Installieren und Test des identischen kanonischen Artefakts. |

## Zuordnung des Bestands

| Beobachtung | Abdeckung oder Grenze |
| --- | --- |
| `parameters.stashedFile`, `xy_jenkinsfile_template_fileupload*`, `afu_schutzbauten_import` | Deklariertes Uploadfeld und stabiler Laufpfad. Jobs, die eine BFS-Nummer auslesen, erhalten den Originalnamen als Property. |
| `parameters.stringParams`, `xy_jenkinsfile_template_stringparams` | Typisierte Parameter je Job und explizite Gradle-Bindung. Defaults und Beschreibungen stammen bei der Migration aus der Fachdefinition. |
| `arp_naturreservate_pub`, `afu_gewaesserschutz_zonen_areale_pub` | Staging, fachliche Prüfung, nativer Input, Publikation als nachfolgender Task. |
| `alw_fruchtfolgeflaechen`, `arp_nutzungsplanung_import` | Explizite Wiederholungs-Tasks mit neuen Inputs. Der freigegebene Run setzt die Publikation fort. |
| `triggers.upstream` | Die expliziten Zielzuordnungen werden bei den Vorgängern deklariert. Mehrere Vorgänger lösen unabhängig aus. |
| `triggers.cron`, Produktionsschalter im Generator | Jenkins-Zeitplan und administrativ freigegebener Branch-/Umgebungskontext. |
| `xy_jenkinsfile_template_processing`, PostGIS im Pod | `processingDatabase: true` startet eine eigene PostGIS-Instanz je Lauf. Der Job verwaltet seine Schemas. Die Instanz bleibt während der Freigabe verfügbar. Der Docker-Ersatzagent verwendet denselben Daemon. Der Verlust benötigter Daten beendet den betroffenen Lauf vor der Publikation. |
| `nodeLabel`, GRETL-Versionswechsel, CPU-/RAM-Einstellungen im Deployment | Das Profil liefert Label und Image. Jenkins definiert Ressourcen-Defaults und Obergrenzen. Zulässige Jobs können die Defaults ändern. |
| `agi_dummy_pvc`, `arp_nutzungsplanung_pub`, Datahub-Unterpfad | Der Job fordert Volume-Aliase an. Jenkins verwaltet zugehörige Mounts und Branch-Freigaben. Ein gemeinsames Schreibziel benötigt denselben nativen Jenkins-Lock. |
| `afu_bootsanbindeplaetze_mfk`, `afu_bootsanbindeplaetze_sap`, `agi_schema_dump` | Deklarierte Resultate und native Jenkins-Artefakte. Zugriff folgt Item-Leserecht. |
| `authorization.permissions` und Abteilungsgruppen | Übertrage die Gruppennamen nach `authorization.startGroups`. Übernimm individuelle Startrechte und das zentrale Startrecht der AGI-Gruppe in die native Jenkins-ACL. Freigabeberechtigte stehen separat in `review.submitters`. |
| `logRotator.numToKeep`, `disableConcurrentBuilds`, Timeout und `emailext` | Native Aufbewahrung, Konkurrenzregeln, Laufzeitlimit und administrativ zugeordnete Benachrichtigung. |
| `agi_suchindex_pub_feature` mit dynamischer Task-Ermittlung, Datenquellschleifen und eigener Teilergebnisbehandlung | Bleibt bis zu einem fachlichen Umbau im bisherigen Betrieb. Das eingeschränkte YAML beschreibt feste Taskfolgen. Die ermittelte Schleife kann bei einer späteren Migration als fachlicher Gradle-Task umgesetzt werden. |
| OpenShift-spezifische Pod-Templates, beliebige Sidecars, individuelle Mailauswertung | Bestehende betriebliche Ausnahmen verbleiben im bisherigen Betrieb, falls ein zugelassenes Profil oder die konfigurierbare Standardmeldung den Bedarf nicht abdeckt. |

## Job umstellen

Ergänze `job.yaml` neben `build.gradle`. Überführe die tatsächlich benötigten Startwerte, Tasks und Artefakte und verifiziere die Propertynamen. Wähle ein zugelassenes Profil und fordere die benötigten Ressourcen ausdrücklich an. Prüfe beim bisherigen Jenkinsfile vor allem das Arbeitsverzeichnis, den Dateipfad, externe Datenbankabhängigkeiten und die Trennung vor und nach einem Input. Prüfe das Resultat in einer Testumgebung, bevor die Administration Zeitpläne und Zielzugriff produktiv freigibt.

## Jobvertrag V1 auf V2 umstellen

1. Lass vor dem Plugin-Upgrade alle aktiven, eingereihten und auf Freigabe wartenden Läufe abschliessen. Abgeschlossene Läufe bleiben in der nativen Jenkins-Historie lesbar.
2. Stelle JCasC und die betroffenen Git-Branches gemeinsam um. Konfiguriere das PostGIS-Image, die Branch-Freigabe und die Credential-Referenz unter `unclassified.gretl.processingDatabase`. Übertrage Volumes in den zentralen Katalog. Setze für jede Ressource eine zu ihren bisherigen Zugriffsgrenzen passende Branchliste und behalte native Locks für geteilte Schreibziele bei.
3. Setze in jeder Jobdefinition `version: 2` und entferne das dortige `nodeLabel`. Wähle ein Laufzeitprofil mit dem gewünschten administrativen Label und Image. In der Demo ersetzen `gretl3` und die expliziten Ressourcenangaben die bisherigen Profile `gretl3-db` und `gretl3-shared`. Jobs mit Processing-Bedarf erhalten `processingDatabase: true`. Trage Volume-Aliase unter `volumes` ein. Wenn ein Alias vom bisherigen Volume-Ziel abweicht, passe die Dateipfade in den Tasks an.
4. Übertrage CPU und RAM in die zentralen oder profilspezifischen `defaults`. Lege die zentralen `limits` für Job-Overrides fest. Hinterlege Empfänger unter `notifications`. Verweise für Abschlussmeldungen mit `notification` und für Fehler mit `failureNotifications` auf ihre Aliase. Aktualisiere die Liste `scheduleProfiles` nach einer Profilumbenennung und prüfe die freigegebenen Branch-/Profilkombinationen.

Prüfe auf einer Testinstanz mit AIO-LDAP das zentrale AGI-Startrecht, je ein Mitglied und Nichtmitglied der betroffenen Fachgruppen sowie die tatsächlichen AGI- und Fachverteiler. Verwende zum lokalen Entwickeln dieselben Gruppennamen im Mock Security Realm der Compose-Demo. [Rechte und Mailkonfiguration](OPERATIONS.md)

V1-Definitionen liefern im Katalog einen Migrationshinweis. Der neue [Jobvertrag](../schema/README.md) beschreibt die Felder. Die [Betriebsanleitung](OPERATIONS.md#ressourcen-und-lebensdauer) enthält JCasC-Beispiele.

## Gemeinsame Processing-Datenbank stilllegen

1. Lass aktive, eingereihte und auf Freigabe wartende Läufe mit der bisherigen Plugin-Version abschliessen. Kläre bereits ausstehende Bereinigungen am bisherigen Dienst. Abgeschlossene Läufe behalten ihre Jenkins-Historie.
2. Ersetze `unclassified.gretl.processingDatabase.databaseUrl` durch das per Digest fixierte `image`. Übernimm `branches` und eine Processing-Credential-Referenz. Bei Jobs mit der bisherigen `currentSchema`-Auswertung ersetze diese durch vom Job gewählte Schemanamen. Lege die Schemas im vorbereitenden Gradle-Task an. `processingDatabase: true` und die drei Processing-Gradle-Properties bleiben der Jobvertrag.
3. Prüfe bei der bisherigen lokalen Compose-Demo Dienst und Datenvolume am verwendeten Docker-Daemon. Die Compose-Labels müssen zum eigenen Projekt und zum bisherigen Dienst `postgis` bzw. Volume `processing` gehören. Stoppe den bisherigen, eindeutig zugeordneten Dienst nach dem Betreiberentscheid. Falls Altdaten aufzubewahren sind, sichere sie kontrolliert. Eine Löschung betrifft erst nach ausdrücklicher Freigabe das einzeln identifizierte Alt-Volume. Volumes für dauerhaft betriebene oder fremde Datenbanken bleiben unter ihrer bisherigen Betriebsverantwortung.
