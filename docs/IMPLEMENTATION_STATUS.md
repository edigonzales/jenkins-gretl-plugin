# Implementierungsstand

## P0 – Verbindliche Grundlage

Ausgangspunkt `1afe4c6d5d829892e4c808f1841c21ecdfeb4d27`, sauberer Checkout auf `main`. Zielbranch `codex/jenkins-gretl-plugin-v1` neu angelegt. Die externe Auftragsdatei wurde vollständig gelesen. Die Projektunterlagen halten den Umfang, die Abnahme, native Jenkins-Grenzen und den beschränkten Jobvertrag fest. AGENTS.md und fünf Skills liegen im Repository.

Ausgeführt:

- Git-Bestandsaufnahme, Sichtung der fünf gepinnten Git-Referenzen und der lokal verfügbaren Infrastrukturangaben. [Zuordnung und Quellen](MIGRATION.md)
- Abgleich von Jenkins LTS und Java-Policy, Prüfung des Core-POM sowie der Maven-Metadaten. Docker-OCI-Indizes für Controller, Agent und beide GRETL-Images eingesehen.
- Docker Engine 29.8.2 auf Linux arm64 und Compose 5.5.1 verfügbar. `gradle --version` in beiden gepinnten Original-GRETL-Images erfolgreich. UID, Arbeitsverzeichnis und Launcher aus den Images eingesehen.
- Controller-WAR meldete 2.580.3. Controller und Agent meldeten Java 21.0.13.1, die Agent-JAR meldete Remoting 3396.ve02b_5cde31b_2.
- `git diff --cached --check` und relative Markdown-Links geprüft. Der Skill-Creator-Validator meldete mit PyYAML aus `uv run --with pyyaml` alle fünf Skills gültig. Der erste Lauf mit System-Python endete wegen fehlendem PyYAML.
- Bestandscontroller: Registry lieferte HTTP 401. Tatsächliche Core-, Java-, Remoting- und HPI-Kompatibilität für den Bestand bleiben offen. [Laufzeiten und Kompatibilität](COMPATIBILITY.md)

Der unabhängige P0-Review mit `review-change` und `simplify-change` prüfte Baum `7c537dc487bf6e824fc25b81af45aca3dd79d08a` gegen die Ausgangsbasis. Er prüfte die Dokumentationsverträge, fünf Referenzstände, Git-Whitespace und 16 lokale Markdown-Dokumente. Als Folge sind die Ablehnung vor der nativen Queue, sichere Review-Verweise, direkte Input-Rechte und ein einziger Gradle-Wertetransport ausdrücklich festgehalten.

Die P0-Versionsprüfung prüfte die Runtime. Die fachlichen Ausführungen folgen in P1.


## P1 – Reale Entwicklungsumgebung

Maven-Projekt, Wrapper, HPI-Build und Compose mit JCasC, getrennten Inbound-Agents, lokaler Git-Fixture und PostGIS sind vorhanden. Beide GRETL-Images bleiben unverändert. Die Smoke-Pipelines sind Testhilfsmittel. Ihre Launcher-Ressource stammt aus dem installierten HPI.

- `./mvnw -B -ntp clean verify` lief erfolgreich mit Jenkins-Test-Harness und den vom Plugin Parent erzeugten Prüfungen. `docker compose config --quiet`, Shell-Syntax, Python-Syntax und `git diff --cached --check` liefen ebenfalls.
- `docker compose down --volumes` entfernte die Ressourcen der zuvor gestarteten Demo. Der nachfolgende Build und Start mit `docker compose up --build -d` erzeugte neue Volumes und Container. Der Controller hatte null Build-Executors und keinen Docker-Socket. Beide Agents meldeten eine aktive WebSocket-Verbindung. Die Git-Fixture lieferte `main` und `feature/branch-only`. PostGIS beantwortete die Abfrage `ST_AsText(ST_MakePoint(7, 47))` mit `POINT(7 47)`.
- Der unabhängige Review mit `review-change` und `simplify-change` prüfte den vorgemerkten Baum `8e64cbb8413f9e5d87533265139ac3a2fe1aa537` gegen `a7504e6`. Eine simulierte Namenskollision belegte im Review die fehlerhafte Cleanup-Grenze. Nach der Korrektur rief der Launcher im Wiederholungstest ausschliesslich `docker create` auf und propagierte Exitcode 125. Die Bereinigung nach erfolgreicher Erstellung verwendet die Container-ID.
- Weitere Reviewbefunde sind umgesetzt. Der Smoke-Test liest den Launcher aus dem HPI. Die Git-Fixture wird bei Änderungen der Demo-Dateien neu gebaut. Der Pipeline-Aggregator wurde durch eine gepinnte, kleinere Menge der benötigten Plugins mit aktualisierten Transitiven ersetzt. Der Build meldete mit diesem Stand keine Advisories. Erfolgreiche Testjobs werden entfernt.
- Der initiale Package-Build scheiterte an `index.jelly`. Der Wrapper im Container wählte ohne `unzip` ein anderes Archiv, weshalb der ZIP-Hash nicht passte. Der Docker-Build verwendet die bereits gepinnte Maven-Distribution. Für den lokalen Wrapper ist `unzip` dokumentiert. Die Git-Fixture verwendet das Agent-Basisimage mit vorhandenem `git daemon`. Die GRETL-3-Demo nutzt die Taskregistrierung der Original-API und legt das Ausgabeverzeichnis ohne Zugriff auf die Gradle-Property an.
- `python3 -u integration-tests/smoke.py` war gegen das installierte HPI erfolgreich. Das HPI war aktiv und bytegleich mit der Datei im Controller-Image. GRETL 2 und 3 checkten den Job auf einem jeweils passenden Agent aus, verarbeiteten die aus dem Agent übergebenen UTF-8-Testdaten mit dem originalen GRETL-Gzip-Task und lieferten bytegleich wieder entpackbare Artefakte mit UID 1001. Ein unauthentisierter Logzugriff wurde abgewiesen. Jenkins brach einen laufenden GRETL-3-Gradle-Prozess mit Resultat `ABORTED` ab. Der Container war anschliessend entfernt.

P1 belegt AT-01 und AT-02 auf Linux arm64. Die Tests belegen die technische Dateiübergabe aus dem Agent; Formulardateien und deren Grenzen folgen in P5. Die Prüfung der vollständigen Abnahmematrix, der produktive Bestand und ein physischer amd64-Durchlauf bleiben offen.

## P2 – Jobvertrag und gemeinsame Ausführung

Das HPI enthält das versionierte JSON-Schema für `job.yaml`, die zentrale Pipeline und den Launcher. Jenkins Git SCM stellt die Definition und den Checkout an konkreten Revisionen bereit. Native Jobs erhalten nur validierte Starts mit einem zugelassenen Profil. Das Profil liefert ein gepinntes Original-Image. Ein Agent-Label ist verpflichtend und die Pipeline bezieht den angegebenen Agent über Jenkins. Die Jobdatei kann auch konkrete Artefakte für die native Archivierung angeben.

- `mvn -B -ntp clean verify` im Compose-Build prüfte das HPI mit dem Jenkins-Test-Harness und sechs Jobdefinitionstests. Die Tests prüfen unter anderem Labels, unbekannte Felder, Dateipfade, Gradle-Tasknamen sowie mehrdeutige YAML-Konstrukte. Python-, Shell- und Compose-Syntax sowie `git diff --cached --check` geprüft.
- Erstlauf am installierten HPI: Der Pipeline-Schritt `stage` erforderte das Paket `pipeline-stage-step`. Es wurde als HPI- und Compose-Abhängigkeit ergänzt. Der lokale HTTP-Test wiederholt vorübergehend zurückgesetzte Verbindungen beim Controller-Start. Referenzaktualisierung und Fehlerdekodierung des Tests wurden anhand der tatsächlich auftretenden Git- und HTTP-Ausgaben korrigiert.
- Der unabhängige Review mit `review-change` und `simplify-change` prüfte Baum `c4ebb366f213c3922a52a92ad477d03aa0157444` gegen `17ed5ce`. Die Route behandelt versteckte und fehlende Jobs gleich. Sie prüft vor dem Einreihen auch bei noch nicht gespeicherten Items und speichert neue Items erst nach gültiger, autorisierter Definition. Die YAML-Prüfung lehnt Aliasreferenzen und Tags an Werten ab. Der HTTP-Test erzwingt Loopback im gemeinsam genutzten Client. Eine zwischen Einreihen und Ausführung gewechselte Plugin-Version führt zu einem erklärbaren Abbruch. Der Review bestätigte die SHA-Bindung des Git-Build-Choosers.
- `python3 -u integration-tests/job_contract.py` lief gegen den aktuell gebauten und installierten Compose-Stand erfolgreich. Beide YAML-Jobs erzeugten über den exakten ausgegebenen Git-Commit das erwartete Gzip-Artefakt. Direkter GET, nativer Start ohne validierten Kontext, Start mit Leserecht und Sichtbarkeit ohne Job-Leserecht wurden kontrolliert. Fehlende, leere und nicht zugelassene Labels lieferten HTTP 400 ohne native neue Items. Mit gestopptem GRETL-2-Agent wartete die Pipeline in der nativen Queue beim geforderten Label. Nach dem Agent-Start war derselbe Lauf erfolgreich.

P2 belegt AT-05 auf arm64. Der Nachweis der Formularbindung bei einem Branch-Push folgt in P3.

## P3 – Branchfähiger Katalog

Der Katalog liest die administrativ zugelassenen Branches der konfigurierten Quelle. Er zeigt pro Branch und Git-Commit gültige Jobs und erkannte Definitionsfehler. Die Administration lässt Branches und Laufzeitprofile ausdrücklich gemeinsam zu. Jenkins behält native Items und Läufe auch nach Entfernen eines Branches.

- Der Startnachweis verwendet einen vom Controller signierten Formularinhalt und bindet Benutzer, Quelle, Branch, Jobpfad und Revision. In Queue und Lauf bleiben die validierte Definition, der konkrete Image-Digest und die Plugin-Version erhalten. Der Agent lädt den einzelnen konfigurierten Branch und checkt den gespeicherten Commit aus. Fehler am Commit lösen keinen Wechsel zum Branchkopf aus.
- Der unabhängige Review mit `review-change` und `simplify-change` prüfte Baum `59ef089d240871951288a2c94cb2ba865d3f392c` gegen `9f0f8f2`. Die Kollision `aa`/`aG` bei Jenkins-Namenssuche ohne Beachtung der Gross-/Kleinschreibung ist durch kleingeschriebenes Base32 behoben und mit einem Regressionstest belegt. Der Katalog isoliert Itemnamenskonflikte und prüft vor Ausgabe individueller Fehler das Leserecht. Er erkennt auch Jobverzeichnisse unter einem anderen Job. Der Start gleicht nach dem Öffnen der Quelle die tatsächliche Quellenidentität nochmals mit der Formularbindung ab.
- `python3 -u integration-tests/job_contract.py` lief mit dem neuen Formular-Einstieg gegen das installierte HPI. Die bisherigen Label-, Queue-, Checkout- und Artefaktprüfungen blieben erfolgreich. Ungültige Einträge erschienen mit Feldfehler im Katalog, neben weiterhin startbaren gültigen Jobs.
- `mvn -B -ntp clean verify` im letzten Compose-Build lief mit sieben gezielten Tests und dem Jenkins-Test-Harness. Compose-Konfiguration, Python-Syntax und Git-Whitespace wurden geprüft.
- `python3 -u integration-tests/branch_catalog.py` lief seriell am letzten installierten HPI erfolgreich. Der neue Branch-only-Job und ein temporär verschachtelter Job waren im Feature-Branch auffindbar. Ein manipuliertes oder benutzerfremdes Formular wurde abgewiesen. Nach Änderungen an `job.yaml` und Eingabedatei verwendete der Einreihungsstart weiterhin die alte Definition. Ein weiterer Push bei offline genommenem Agent änderte weder Jobname noch Artefakt des ausstehenden Laufs. Ein nachfolgender Lauf auf derselben nativen Job-ID verarbeitete den neuesten Stand. Die Branchlöschung verbarg den Branch und liess den nativen Lauf lesbar.
- Zwei überlappende Demo-Testversuche wurden beendet. Die lokale Git-Fixture wurde getrennt neu initialisiert und unterbrochene Testläufe wurden auf Jenkins abgebrochen. Der letzte erfolgreich ausgeführte Branch-Test verwendete einen freien Agent und eine unveränderte Ausgangsfixture.

P3 belegt AT-03 und AT-04 für Formular und Queue auf arm64. Die Bindung während einer Freigabe und ihre Fortsetzung mit dem gespeicherten Image bleiben bis P7 offen.

## P4 – Designsystem und echte Navigation

Die Jenkins-Ansichten Jobs, Start und Ausführungen verwenden reale Katalog- und Laufdaten. Branchwechsel, Suche, Filter und Start funktionieren unter `/jenkins`. Lesende Nutzer sehen die vorgesehenen Jobs. Startaktionen und Startendpunkt folgen Item-Rechten. Die Ausführungsansicht zeigt die neuesten 50 lesbaren nativen Läufe und verlinkt ihre Detailansicht. Der Pluginbereich lädt lokale Schriften, neutrale Datenwerkstatt-Tokens und das dokumentierte Logo.

- Der unabhängige Review mit `review-change` und `simplify-change` prüfte Baum `dcd9a32d8bbe1211a7075de52858e0f46eb0f3c3` gegen `89ce3b8`. Die Branch-Auswahl bleibt bei einem API-Fehler verfügbar. Die Einreihungsrückmeldung erscheint auch vor dem ersten nativen Lauf, mit Aktualisieren-Aktion. Abstände folgen dem 4-px-Raster. Die Statusregion bleibt für assistive Technik bestehen. Die Laufansicht nutzt Jenkins `RunList.fromJobs`. Der Review verglich die WOFF2-Dateien mit ihren gepinnten Originalen.
- Der erneute Compose-Build und `npm --prefix integration-tests run test:ui` waren erfolgreich. Playwright 1.65.1 mit Chromium 159 führte drei Tests gegen das installierte HPI aus. Die Browserprüfung startete einen realen Feature-Branch-Job und fand dessen erfolgreiche Ausführung. Sie prüfte Tastaturfokus, beide lokalen Fonts, Leserechte, leere Daten für `demo-limited` auch am direkten Laufendpunkt, Wiederwahl des Branches nach einer Fehlermeldung, 480 px Breite mit 200 Prozent Textgrösse und eine fremde Jenkins-Seite ohne Plugin-CSS. Drei Screenshots wurden visuell geprüft.
- Im ersten Browserlauf war der Branchfeldname durch eine implizite Labelzuordnung nicht eindeutig. Die Controls verwenden jetzt explizite Labels. Der betroffene Browserfall wurde erneut erfolgreich ausgeführt. JavaScript-Syntax, Jelly-XML, Compose-Konfiguration und Git-Whitespace wurden geprüft.

P4 belegt die implementierten Ansichten und die zugehörige CSS-Isolation. Dynamische Eingaben, Laufdetails, Freigabe und nativer Browserzoom bleiben Teil der späteren Abnahme.

## P5 – Parameter und Uploads

Das Startformular erzeugt Eingaben aus der signierten Definition. Backend und Schema prüfen Pflichtwerte, Defaultwerte, Typen, Grenzen, eindeutige Bindungen und unbekannte Felder. Die Pipeline transportiert Werte als Prozessumgebung an unveränderte Original-GRETL-Container. Dateiinhalt, Originalname und tatsächlicher Pfad sind getrennt. Der [Jobvertrag](../schema/README.md#eingaben-und-bindung) beschreibt Typfilter und Lebensdauer.

- Der unabhängige Review mit `review-change` und `simplify-change` prüfte Baum `07425dc4d2a17c6477358994d912b33678981d9d` gegen `c752dd1`. Leere Werte werden mit explizitem Docker-Argument transportiert. Gradle-Bindungen unterscheiden sich auch ohne Beachtung der Gross-/Kleinschreibung. Formulare lesen Controls direkt und senden Multipart-Text und Originalnamen als JSON-Metadaten. Commons FileUpload verwendet ein privates Requestverzeichnis. Die Prüfung verwaister Dateien liest Laufhistorie erst bei einem alten Kandidaten. Der Zugriff auf eine fehlende Formularrevision gibt wieder eine eigene Meldung aus.
- Der erste Live-Test bestätigte Typen, Defaults, Metazeichen, unveränderten Inhalt, doppelte Starts und Uploadbereinigung. Das erste Browser-Ergebnis für Dateifehler zeigte ein Kodierungsproblem der nativen Fehlerseite. Eingabefehler werden jetzt explizit als UTF-8-Text geliefert. SpotBugs wies beim initialen Build auf den potenziell fehlenden Dateinamen im Bereinigungsjob hin. Die Stelle prüft den Pfad vor der Verwendung.
- Der abschliessende Compose-Build mit Maven, SpotBugs und acht gezielten Tests lief erfolgreich. `python3 -u integration-tests/parameters.py` prüfte das installierte HPI gegen echte GRETL-Läufe. Es bestätigte alle Typen, Defaults, leeren Text, Umlaute, Zeilenumbrüche, Anführungszeichen, Shell-Metazeichen, gleichzeitige doppelte POSTs, sichere Dateipfade, Dateiinhalt und Originalname. Der Test wies ein falsches Format, zu grosse oder binäre Textdateien und Namen mit Pfadtrennern ab. Das Uploadverzeichnis war nach Laufabschluss und nativem Queue-Abbruch wieder leer.
- `npm --prefix integration-tests run test:ui` lief mit vier erfolgreichen Chromium-Tests. Bei der Datei-Eingabe zeigte der Serverfehler den Feldzustand an. Ein gemischter Browserstart lieferte Anführungszeichen und das literale `%22` im Originalnamen sowie die Zeilenumbrüche des Textfelds unverändert im GRETL-Artefakt. JavaScript-, Python- und Shell-Syntax sowie Git-Whitespace geprüft.

P5 belegt AT-06 auf arm64. Das Aufräumen nach einem kontrollierten Controller-Neustart und der Weiterbetrieb nach Agent-Verlust werden in P7 geprüft.
