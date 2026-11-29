# Betrieb und Automation

## Jenkins konfigurieren

Die administrative [Demo-Konfiguration](../docker/jenkins.yaml) zeigt die verfügbaren Schlüssel. Richte für automatische Starts ein eigenes Jenkins-Konto mit Overall/Read und den nötigen Job/Read- und Job/Build-Rechten ein. Das Konto benötigt keinen API-Token. Das Plugin prüft seine aktuelle Identität im Security Realm und die nativen Rechte am konkreten Ziel. Das konfigurierte Konto darf keine Jenkins-Administrationsrechte haben.

Setze `unclassified.gretl.branches: ['*']`, um alle aktuell von der konfigurierten Git-Quelle gemeldeten Branches im Katalog anzubieten. Eine konkrete Liste beschränkt die Auswahl auf diese Namen. «Aktualisieren» übernimmt neu angelegte und gelöschte Branches. Der Katalog bevorzugt im automatischen Modus `main`, falls vorhanden.

Setze `branches: ['*']` zusätzlich nur bei Testprofilen, deren Netze, Credentials und Schreibziele für Code aus jedem Branch freigegeben sind. Produktive Profile erhalten konkrete Branchnamen. Eine Branchliste enthält entweder `'*'` allein oder konkrete Namen. Ein Start erfordert sowohl einen Branch der zugelassenen Quelle als auch die Freigabe des Profils und die nativen Jenkins-Rechte.

Eine Branch-Löschung entfernt den Eintrag aus der Auswahl. Native Queue-Einträge, offene Freigaben und die Historie bleiben erhalten. Ein noch anstehender Checkout benötigt weiterhin Zugriff auf die festgelegte Revision in Git.

`scheduleBranches` und `scheduleProfiles` schalten Zeitpläne jeweils ausdrücklich frei. Jenkins wertet die zugelassenen Definitionen einmal pro Minute mit seiner Cron-Syntax aus. Eine Kennung pro Quelle, Branch, Job und Minute hält einen Wiederholungsaufruf in derselben Minute eindeutig. Der ermittelte Git-Commit wird beim Einreihen gespeichert. Verpasste Minuten werden übersprungen.

Folgestarts laufen nach dem erfolgreichen Abschluss des Vorgängers asynchron. Der Vorgänger und sein Folgelauf verwenden denselben Git-Commit und Branch. Jeder Vorgänger löst seine eigene Kette aus. Bei ungültigen Zielwerten, fehlender Definition oder fehlender Berechtigung erscheint der Startfehler im Vorgängerlauf. Der Vorgänger behält sein fachliches Ergebnis. Die Oberfläche verlinkt den jeweils lesbaren Vorgänger oder Folgelauf.

Vor der Einreihung speichert der Vorgängerlauf eine Zuordnung zum erwarteten Queue-Eintrag. Nach einem kontrollierten Neustart gleicht Jenkins diese Zuordnung mit der nativen Queue und vorhandenen Läufen ab. Ist der Einreihungszustand mehrdeutig, bleibt er als unbestätigt sichtbar. Ein neuer fachlicher Start ist dann eine bewusste Entscheidung.

## Ressourcen und Lebensdauer

Der Linux-Agent verwendet das konfigurierte Jenkins-Label und eine Remoting-Java-Version gemäss [Kompatibilität](COMPATIBILITY.md). Lege sein Remote-Dateisystem unter `/work` an. `GRETL_WORKSPACE_VOLUME` nennt das Docker-Volume, das der Agent unter `/work` eingebunden hat. `GRETL_NETWORK` nennt das administrativ vorgesehene Docker-Netz. Der Agent braucht Zugriff auf den Docker-Daemon und ein für GRETL mit UID 1001 zugängliches Workspace-Volume. Der Launcher bindet nur den Unterpfad der nativen Workspace-Lease ein.

Ein Profil kann `cpus`, `memoryMiB`, `volumes` und `lockResource` festlegen. Die Startdaten fixieren diese Angaben für den Lauf. Volumes werden vorab administrativ auf dem Docker-Daemon bereitgestellt. Der Profilalias `target` bestimmt den Pfad unter `/gretl-volumes/`. Ohne ausdrückliches `readOnly: false` ist der Mount schreibgeschützt. Definiere für gemeinsame externe Schreibziele über alle beteiligten Profile und Branches hinweg dasselbe native Jenkins-Lock. Ein schreibbares Volume braucht dieses Lock.

Jenkins serialisiert Läufe desselben Items und verwaltet Workspace-Leases und Aufbewahrung. Der Aufräumschritt entfernt den Checkout des Laufs. Administrativ benannte Volumes bleiben erhalten. `retainedBuilds` setzt beim Anlegen eines Items oder bei fehlender Item-Regel die native Standardaufbewahrung. Die Demo verwendet 50 Läufe und behält die von Jenkins geschützten Referenzläufe. Die Processing-Schema-Lebensdauer und die Grenzen bei einer verweigerten Bereinigung stehen in der [Architektur](ARCHITECTURE.md#container-und-freigabe).

`notificationTo` im administrativen Profil aktiviert den nativen Jenkins-Mail-Schritt für Abschlussmeldungen. Jenkins bestimmt die SMTP-Verbindung. Die lokale Demo liefert ausschliesslich an den synthetischen Mailpit-Briefkasten unter [localhost:18025](http://localhost:18025/). `GRETL_DEMO_MAIL_PORT` ändert den lokalen HTTP-Port zum Testbriefkasten. Der Mail-Schritt erhält eine eigene Frist von 30 Sekunden. Fehlgeschlagene Benachrichtigungen sind im Run-Log sichtbar und das fachliche Resultat bleibt erhalten. [Jenkins Mailer](https://plugins.jenkins.io/mailer/) · [Mailpit 1.34.0](https://github.com/axllent/mailpit/releases/tag/v1.34.0)
