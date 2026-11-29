# Betrieb und Automation

## Jenkins konfigurieren

Die administrative [Demo-Konfiguration](../docker/jenkins.yaml) zeigt die verfügbaren Schlüssel. Richte für automatische Starts ein eigenes Jenkins-Konto mit Overall/Read und den nötigen Job/Read- und Job/Build-Rechten ein. Das Konto benötigt keinen API-Token. Das Plugin prüft seine aktuelle Identität im Security Realm und die nativen Rechte am konkreten Ziel. Das konfigurierte Konto darf keine Jenkins-Administrationsrechte haben.

Setze `unclassified.gretl.branches: ['*']`, um alle aktuell von der konfigurierten Git-Quelle gemeldeten Branches im Katalog anzubieten. Eine konkrete Liste beschränkt die Auswahl auf diese Namen. «Aktualisieren» übernimmt neu angelegte und gelöschte Branches. Der Katalog bevorzugt im automatischen Modus `main`, falls vorhanden.

Setze `branches: ['*']` bei Testprofilen mit für alle Branches freigegebenen Agent-Umgebungen. Produktive Profile erhalten konkrete Branchnamen. Eine Branchliste enthält entweder `'*'` allein oder konkrete Namen. Ein Start erfordert die Freigabe der Quelle, des Profils und jeder angeforderten Ressource sowie die nativen Jenkins-Rechte.

Eine Branch-Löschung entfernt den Eintrag aus der Auswahl. Native Queue-Einträge, offene Freigaben und die Historie bleiben erhalten. Ein noch anstehender Checkout benötigt weiterhin Zugriff auf die festgelegte Revision in Git.

`scheduleBranches` und `scheduleProfiles` schalten Zeitpläne jeweils ausdrücklich frei. Verwende `scheduleBranches: [main]` für die üblichen produktiven Timer. Jenkins wertet die zugelassenen Definitionen einmal pro Minute mit seiner Cron-Syntax aus und prüft die Ressourcenfreigaben beim Einreihen. Eine Kennung pro Quelle, Branch, Job und Minute hält einen Wiederholungsaufruf in derselben Minute eindeutig. Der ermittelte Git-Commit wird beim Einreihen gespeichert. Verpasste Minuten werden übersprungen.

Folgestarts laufen nach dem erfolgreichen Abschluss des Vorgängers asynchron. Der Vorgänger und sein Folgelauf verwenden denselben Git-Commit und Branch. Jeder Vorgänger löst seine eigene Kette aus. Bei ungültigen Zielwerten, fehlender Definition oder fehlender Berechtigung erscheint der Startfehler im Vorgängerlauf. Der Vorgänger behält sein fachliches Ergebnis. Die Oberfläche verlinkt den jeweils lesbaren Vorgänger oder Folgelauf.

Vor der Einreihung speichert der Vorgängerlauf eine Zuordnung zum erwarteten Queue-Eintrag. Nach einem kontrollierten Neustart gleicht Jenkins diese Zuordnung mit der nativen Queue und vorhandenen Läufen ab. Ist der Einreihungszustand mehrdeutig, bleibt er als unbestätigt sichtbar. Ein neuer fachlicher Start ist dann eine bewusste Entscheidung.

## Ressourcen und Lebensdauer

Der Linux-Agent verwendet das konfigurierte Jenkins-Label und eine Remoting-Java-Version gemäss [Kompatibilität](COMPATIBILITY.md). Lege sein Remote-Dateisystem unter `/work` an. `GRETL_WORKSPACE_VOLUME` nennt das Docker-Volume, das der Agent unter `/work` eingebunden hat. `GRETL_NETWORK` nennt das administrativ vorgesehene Docker-Netz. Der Agent braucht Zugriff auf den Docker-Daemon und ein für GRETL mit UID 1001 zugängliches Workspace-Volume. Der Launcher bindet nur den Unterpfad der nativen Workspace-Lease ein.

Die folgenden JCasC-Einträge zeigen die Ressourcenverwaltung für ein Testprofil.

```yaml
unclassified:
  lockableResourcesManager:
    allowEphemeralResources: false
    declaredResources:
      - name: demo-shared-target
      - name: demo-publication
  gretl:
    defaults:
      cpus: 1
      memoryMiB: 768
    limits:
      cpus: 4
      memoryMiB: 4096
    profiles:
      - name: gretl3
        branches: ['*']
        nodeLabel: demo-gretl3
        image: sogis/gretl:3@sha256:c23ffb8777636e2e1e6b0ed75e6589f6589850710af2d6ba529a3abb49d2a0b2
        defaults:
          memoryMiB: 1024
    processingDatabase:
      branches: [main]
      databaseUrl: jdbc:postgresql://postgis:5432/processing
      databaseCredentialsId: demo-processing
    volumes:
      - alias: reference-data
        name: gretl-reference-data
        branches: ['*']
      - alias: shared
        name: gretl-shared
        branches: [main]
        readOnly: false
        lockResource: demo-shared-target
    notifications:
      - alias: demo
        to: demo@example.invalid
        branches: ['*']
    locks:
      - name: demo-publication
        branches: [main]
```

Für `cpus` und `memoryMiB` gilt je Feld die Reihenfolge vom zentralen `defaults` über `profiles[].defaults` zu `job.yaml.execution`. `limits` legt die zentralen Obergrenzen fest. Wenn für ein Feld nur die Obergrenze gesetzt ist, gilt sie als Containerwert. Ein Job-Override braucht eine Obergrenze für das jeweilige Feld. Jenkins lehnt Überschreitungen vor dem Einreihen ab. Die Startdaten fixieren die wirksamen Werte für den Lauf.

Ein Job mit `processingDatabase: true` braucht einen für seinen Branch freigegebenen Processing-Dienst. Hinterlege den PostgreSQL-Endpunkt und die ID eines Jenkins-Credentials vom Typ Benutzername und Passwort. Controller und GRETL-Container müssen den Endpunkt erreichen können. Das Plugin verwaltet darin die Schemas einzelner Läufe. Verarbeitungsschritte, die nach einer Freigabe auf diesen Zustand angewiesen sind, lesen aus dem expliziten Laufschema und prüfen die benötigten Daten vor der Publikation.

Stelle Volumes vorab auf dem Docker-Daemon bereit. Ein Job fordert die benötigten Aliase in `volumes` an. Der jeweilige Alias bestimmt den Pfad unter `/gretl-volumes/`. Ohne `readOnly: false` ist der Mount schreibgeschützt. Für schreibbare Aliase desselben physischen Volumes gilt dieselbe deklarierte native Sperre.

`lockResource` in den zentralen oder den Profildefaults legt eine administrative Sperre für weitere externe Schreibziele fest. `execution.lockResource` ergänzt bei Bedarf eine weitere Sperre. Alle diese Sperren müssen unter `locks` für den Branch freigegeben sein. Die Sperren aus den zentralen Defaults, dem Profil und den angeforderten Schreibvolumes gelten verbindlich. Für alle Schreibzugriffe auf dasselbe Ziel verwende denselben nativen Lock. Jenkins erwirbt die erforderlichen Sperren zusammen und hält sie über den Lauf einschliesslich allfälliger Freigabepausen. Bei einem Wechsel der Lock-Zuordnung lass aktive Läufe zuerst abschliessen.

Jenkins serialisiert Läufe desselben Items und verwaltet Workspace-Leases und Aufbewahrung. Der Aufräumschritt entfernt den Checkout des Laufs. Administrativ benannte Volumes bleiben erhalten. `retainedBuilds` setzt beim Anlegen eines Items oder bei fehlender Item-Regel die native Standardaufbewahrung. Die Demo verwendet 50 Läufe und behält die von Jenkins geschützten Referenzläufe. Die Processing-Schema-Lebensdauer und die Grenzen bei einer verweigerten Bereinigung stehen in der [Architektur](ARCHITECTURE.md#container-und-freigabe).

`notification` in den zentralen Defaults, den Profildefaults oder `job.yaml.execution` wählt einen unter `notifications` für den Branch freigegebenen Empfänger-Alias. Der spezifischste Wert gilt. Jenkins bestimmt die SMTP-Verbindung und verwendet den nativen Mail-Schritt für Abschlussmeldungen. Die lokale Demo liefert ausschliesslich an den synthetischen Mailpit-Briefkasten unter [localhost:18025](http://localhost:18025/). `GRETL_DEMO_MAIL_PORT` ändert den lokalen HTTP-Port zum Testbriefkasten. Der Mail-Schritt erhält eine eigene Frist von 30 Sekunden. Fehlgeschlagene Benachrichtigungen sind im Run-Log sichtbar und das fachliche Resultat bleibt erhalten. [Jenkins Mailer](https://plugins.jenkins.io/mailer/) · [Mailpit 1.34.0](https://github.com/axllent/mailpit/releases/tag/v1.34.0)
