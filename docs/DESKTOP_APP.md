# Space Harvester Desktop (#103)

Die Desktop-App ist ein eigenes ausführbares JAR (`space-harvester-app-<version>.jar`, Modul
`:space-harvester-app`). Sie nutzt die Anwendungsfälle der Bibliothek `:space-harvester-core` direkt über
`com.aresstack.spaceharvester.core.Harvester`: kein REST, kein lokaler HTTP-Server, kein Spring-Kontext, keine
Abhängigkeit auf `:space-harvester-server`. Die Weboberfläche des Dienstes (#17) bleibt davon getrennt und unverändert.
Entscheidung und Alternativen: [ADR 0008](adr/0008-desktop-app.md).

## Starten unter Windows

Voraussetzung ist ein installiertes Java 21 (z. B. Eclipse Temurin 21 oder Red Hat OpenJDK 21). Es muss nicht das
registrierte `java` sein: Das JAR startet per **Doppelklick** oder mit `java -jar` auch unter Java 8. Sein Einstieg
(`Main-Class`) ist ein für Java 8 übersetzter Launcher (`com.aresstack.spaceharvester.launcher.Launcher`, Vorbild
Audio Studio und 3d4j). Läuft er unter Java 21 oder neuer, startet er die App in derselben JVM; sonst sucht er ein
Java 21 und startet damit dasselbe JAR mit denselben Argumenten (unter `javaw` ohne Konsolenfenster). Gesucht wird
in dieser Reihenfolge: das beim letzten Mal gefundene (gemerkt in `%USERPROFILE%\.space-harvester\launcher.properties`),
`-Dspace-harvester.java=…`, die Umgebungsvariable `SPACE_HARVESTER_JAVA` (Ordner oder `java.exe`), `JAVA_HOME`, jedes
`java` im `PATH` und die üblichen Installationsordner (`C:\Program Files\Java`, `…\Eclipse Adoptium`, `…\RedHat`,
`…\Microsoft`, `…\Zulu`, `%USERPROFILE%\.jdks`, Scoop, SDKMAN, `/usr/lib/jvm` u. a.). Findet er keins, meldet ein
Dialog „Space Harvester braucht Java 21 …“ samt dieser Hinweise. Der Start mit dem vollen Pfad
`"C:\Program Files\<JDK-21-Ordner>\bin\java.exe" -jar space-harvester-app-<version>.jar` geht weiterhin.

1. Den neuesten Stand immer unter
   <https://github.com/aresstack/space-harvester/releases/download/latest/space-harvester-app.jar> herunterladen
   (Release „Space Harvester – current build“, als *Latest* markiert), dazu bei Bedarf `SHA256SUMS`. Getaggte
   Releases wie `v0.1.0` heißen `space-harvester-app-<version>.jar`.
2. Optional die Prüfsumme vergleichen: `certutil -hashfile space-harvester-app-<version>.jar SHA256` muss den Wert aus
   `SHA256SUMS` ergeben.
3. Starten: Doppelklick auf das JAR oder

```bat
java -jar space-harvester-app-<version>.jar
```

Optionen:

| Option | Bedeutung |
|---|---|
| `--config <datei>` | andere Konfigurationsdatei; ohne Angabe `SPACE_HARVESTER_APP_CONFIG` oder `%USERPROFILE%\.space-harvester\space-harvester-app.yml` |
| `--screenshot <ordner>` | rendert jeden Bereich als PNG und beendet sich (Sichtprüfung) |
| `--version` | Version ausgeben |

Die App öffnet mit der Suche. Ohne Quelle begrüßt **Status** mit der Weltraumszene und **Erste Wissensquelle hinzufügen …**;
das öffnet denselben Assistenten wie **Verwaltung › Wissensquellen verwalten › Quelle hinzufügen …** (siehe
[Quellen-Assistent](#quellen-assistent)). Alternativ legt **Einstellungen › Beispiel anlegen** eine kommentierte
Beispieldatei an und öffnet sie im Standardeditor; nach dem Speichern **Neu laden** wählen.

## Whisper-Modell

Das **`space-harvester-app.jar`** enthält kein Whisper-Modell mehr. Unter **Einstellungen › Modelle** stehen zwei
Auswahlen mit denselben Modellen: Tiny (Vorgabe, etwa 150 MB), Base, Small, Medium, Large v3 Turbo und Large v3; größere
Modelle erkennen genauer und rechnen länger.

- **Whisper-Modell Transkripte** gilt für **Transkript erzeugen** und **In PPTX umwandeln**. Schlüssel:
  `space-harvester-app.whisper.model`.
- **Whisper-Modell Spracheingabe** gilt für das Mikrofon im Chat, wo schnelle Ergebnisse zählen; es bleibt Tiny, auch
  wenn für Transkripte ein größeres Modell eingestellt ist. Schlüssel: `space-harvester-app.whisper.dictation-model`.

Wer vor dieser Fassung unter `whisper.model` ein größeres Modell eingestellt hatte, diktiert danach mit Tiny; ein anderes
Modell für die Spracheingabe lässt sich in der zweiten Zeile wählen.

Wird ein eingestelltes Modell gebraucht (Spracheingabe im Chat, **Transkript erzeugen**, **In PPTX umwandeln**) und
liegt noch nicht auf dem Rechner, fragt die App, ob sie es von Hugging Face laden soll. Nach **Ja** lädt sie es über
Proxy und Zertifikate der App nach `%USERPROFILE%\.space-harvester\models\whisper-<Modell>`, prüft jede Datei gegen
ihre Prüfsumme und macht dann weiter; das ist in der Regel nur einmal nötig. **Laden** neben der Auswahl holt es auch
ohne Anlass. Ein abgebrochener Download wird beim nächsten Mal fortgesetzt. Tiny ist auf eine Revision samt SHA-256
festgelegt, für die anderen Modelle gelten die Prüfsummen, die Hugging Face zur geladenen Revision nennt. Der Proxy
muss `huggingface.co` und dessen Download-Rechner erlauben.

Ohne Netz geht es von Hand: `config.json`, `model.safetensors`, `tokenizer.json` und `vocab.json` (optional
`generation_config.json`) eines Whisper-Checkpoints nach `%USERPROFILE%\.space-harvester\models\whisper` kopieren;
dieser Ordner hat Vorrang vor der Auswahl. Ein von einer früheren Fassung entpacktes Tiny-Modell wird weiterverwendet.

Öffne ein MP4-Video aus BSCW in der **Leseransicht**, wechsle danach zum
Reiter **Text** und klicke auf **Transkript erzeugen**. Space Harvester liest
ausschließlich die erforderlichen Audio-Bytebereiche vom BSCW-Server und
verwendet Whisper lokal. Der erzeugte
Text erscheint mit groben Zeitmarken im Text-Reiter und wird beim Prototyp
noch nicht automatisch in den Suchindex übernommen.

## Erscheinungsbild

Die beiden Markenbilder liegen unverändert als Original in
`space-harvester-app/src/main/resources/com/aresstack/spaceharvester/app/images/` und werden aus dem Klassenpfad
geladen (`ui/brand/BrandImages`), funktionieren also auch im ausführbaren JAR:

| Datei | Verwendung |
|---|---|
| `space-harvester-ship.png` (freigestellt, transparent) | Anwendungssymbol für Fenster, Taskleiste und Alt+Tab (`ApplicationIcons`, 16 bis 256 Pixel), kleines Logo links in der eigenen Titelleiste, Sprecher im Einrichtungsassistenten |
| `space-harvester.png` (Weltraumszene) | Willkommensansicht unter Status, solange keine Quelle eingerichtet ist; Dialog **Einstellungen › Über Space Harvester** |

Alle kleineren Fassungen entstehen beim Start aus den Originalen, immer gleich und ohne erzeugte Bilddateien im
Repository: auf das Schiff zuschneiden, quadratisch auffüllen, in Halbierungsschritten mit vormultipliziertem Alpha
verkleinern (keine dunklen Säume am blauen Schein). Bis 32 Pixel wird enger zugeschnitten, der schwache Schein fällt
weg und das Schiff füllt die Kachel. Das Titelleisten-Logo enthält 24, 36 und 48 Pixel für 100, 150 und 200 %
Skalierung. Kein Startbild (Splash), kein Banner im Dashboard: Mit eingerichteten Quellen gehört der Platz den Daten.
Eine ICO-Datei entsteht erst mit einem Windows-Installer; bis dahin reicht das Fenstersymbol für die Taskleiste.

Alle Fenster sind rahmenlos im Comic-Stil wie im Enterprise AI Client: Hauptfenster, Quellen-Assistent, Rückfragen,
Token-Abfrage und „Über Space Harvester“ haben statt der Windows-Titelleiste eine eigene Kopfzeile (zum Verschieben
ziehen, am Rand vergrößern) mit rundem ✕; Escape bricht ab. Das ✕ steckt in einem eigenen Halter und behält seine
quadratische Größe (24 Pixel), damit der Ring bei jeder Skalierung kreisrund bleibt. Im Hauptfenster minimiert ein
kurzer Klick, Gedrückthalten schließt. Unten rechts öffnet **AresStack** in „© 2026 AresStack“ die Release-Übersicht
https://github.com/aresstack/space-harvester/releases im Standardbrowser (beim Darüberfahren blau unterstrichen).

Sichtprüfung unter Windows: Taskleiste hell und dunkel, Anzeige 100, 150 und 200 % (Einstellungen › Anzeige ›
Skalierung, danach App neu starten), Alt+Tab, Titelleiste. Das Schiff ist schräg und breit; bei 16 Pixeln soll es als
helles Schiff mit blauen Triebwerken erkennbar sein, die Ecken bleiben durchsichtig.

## Quellen-Assistent

**Verwaltung › Wissensquellen verwalten › Quelle hinzufügen …** legt eine Quelle in der Konfigurationsdatei an:

1. **Quelle:** zuerst Art und Adresse (Basis-URL ohne `/rest`) bzw. Ordner und Dateimuster. Daraus schlägt der
   Assistent **Anzeigename** (wie die Quelle in der App heißt) und **Technische Kennung** (Kleinbuchstaben, Ziffern,
   Bindestrich; steht in Aufträgen, Exporten und der Datei) vor, z. B. `https://confluence.example.org` →
   `confluence-example`; ist die Kennung schon vergeben, kommt `-2` dazu. Beides nur ändern, wenn nötig; selbst
   Eingetragenes bleibt stehen. Bleibt die Adresse leer, gilt die öffentliche Confluence-Hilfe von Atlassian
   `https://confluence.atlassian.com` (Platzhalter im Feld) mit „Ohne Anmeldung“: so lässt sich die App sofort
   ausprobieren.
2. **Anmeldung** (Confluence), wie im Enterprise AI Client: ohne Anmeldung, Personal Access Token oder Benutzer und
   Passwort. Token bzw. Passwort direkt eingeben; in die Datei kommt nur der Platzhalter, z. B.
   `token: ${WIKI_TOKEN}`. Den Wert legt die App unter Windows mit DPAPI verschlüsselt für das angemeldete Konto ab
   (`<Konfigurationsordner>\secrets\<kennung>.secret`, nur dieses Konto auf diesem Rechner kann ihn lesen) und setzt
   ihn beim Start selbst; eine Umgebungsvariable ist nicht nötig (eine Java-Property oder Variable gleichen Namens
   geht weiter). Der Wert gilt nur für die Anmeldung, für die er eingegeben wurde (Anmeldeart, bei Basic der
   Benutzer); wird die Datei von Hand umgestellt, fragt die App neu. Ohne Windows gilt der Wert bis zum Schließen der
   App. Auf derselben Seite das optionale **Client-Zertifikat** (mTLS): aus dem Windows-Zertifikatsspeicher mit
   **Wählen …** (nur Zertifikate mit privatem Schlüssel; Tabelle mit Alias, Inhaber,
   „Gültig bis“, Status; abgelaufene auf Wunsch) oder als PKCS#12-Datei mit Passwort-Platzhalter; Fingerabdruck
   optional zur zusätzlichen Prüfung.
3. **Proxy und Netzwerk** (Confluence), gilt für **alle Quellen** (`space-harvester.network.proxy`): die sieben Modi
   des Cores (win-proxy-java), Standard unter Windows `pac-url-powershell` (PAC-Adresse der Interneteinstellungen per
   PowerShell, wie im Enterprise AI Client; gilt auch ohne Abschnitt in der Datei), dazu PAC-Adresse, fester Proxy
   (Host und Port); unter **Erweitert** (zugeklappt) die **Proxy-Ausnahmen** (`non-proxy-hosts`) als Tabelle mit
   Hinzufügen und Entfernen: Diese Hosts werden direkt und nicht über den Proxy angesprochen. **Vertrauen** (je Quelle): **Wie für alle Quellen** (Standard, kein `trust-bundle`;
   es gilt `space-harvester.network.tls`, siehe unten) oder ein vorhandenes `spring.ssl.bundle`. Das frühere
   eingebaute Bundle `windows` gilt als „wie für alle Quellen“; beim nächsten Speichern fällt es aus der Datei. **Proxy auflösen** zeigt
   mit den gewählten Einstellungen jeden Schritt der Auflösung zur Adresse aus Schritt 1, ohne etwas zu speichern.
4. **Prüfen und speichern:** Vorschau des Eintrags (und des Proxys, wenn er sich ändert; die Prüfseite sagt dann,
   dass das alle Quellen betrifft). **Verbindung testen** ist „Verbindung testen“ des Core (`SourceManagement.test`,
   #188): in einem eigenen Harvester in einem leeren Arbeitsordner mit genau den gewählten Einstellungen (Quelle,
   Anmeldung, Proxy); die Meldung kommt vom Core („Verbunden, 3 Spaces sichtbar“ oder die Art des Fehlers, nie Werte
   der Einstellungen); der Bestand der laufenden App bleibt unberührt. **Speichern** hängt den Eintrag an `space-harvester.sources`
   an, ersetzt bei Bedarf nur den Block `proxy:`, lässt Kommentare und den Rest der Datei unverändert, legt die vorige
   Fassung als `<datei>.bak` ab und lädt neu.

Fehlt etwas oder passt es nicht, steht der Hinweis rot direkt unter dem Feld (statt des grauen Hinweises); der Dialog
behält seine Größe, und Tippen im Feld nimmt den Hinweis wieder weg. Ergebnisse von **Verbindung testen** und
**Speichern** erscheinen auf der Prüfseite.

**Bearbeiten …** öffnet denselben Assistenten mit den Angaben der gewählten Quelle (Kennung und Art bleiben fest) und
ersetzt den Eintrag an seiner Stelle; zeigt die Quelle danach auf ein anderes Ziel (Art oder Adresse), entfernt der
Core ihre bisherigen Daten (`SourceManagement.change`). Optionen, die der Assistent nicht abfragt (z. B. `connectTimeoutMillis`),
bleiben erhalten; enthält der Eintrag andere unbekannte Schlüssel, verweist die App auf die Datei. Steht im
bearbeiteten Eintrag ein Passwort, Token oder Zertifikatspasswort im Klartext, ersetzt der Assistent es durch den
Platzhalter. **Entfernen …** nimmt den Eintrag nach Rückfrage aus der Datei; danach bricht der Core die offenen Aufträge der
Quelle ab und löscht ihren Bestand (Seiten, Suchindex, Analysen, Bilder; `SourceManagement.remove`), fertige Exporte
bleiben. Steht irgendwo in der Datei ein Geheimnis im Klartext (jede Quelle, Vertrauensspeicher, auch nicht ausgewertete
Felder oder `${NAME:wert}`), legen Bearbeiten und Entfernen keine `.bak` an und löschen eine vorhandene; Prüfseite und
Rückfrage sagen das vorher ausdrücklich.

## Konfiguration

Die Datei verwendet dieselben Schlüssel wie der Dienst (`space-harvester:` und `spring.ssl.bundle`, siehe
[README](../README.md), [CONFIGURATION.md](CONFIGURATION.md), [MTLS.md](MTLS.md)), dazu `space-harvester-app:`.
Eine Server-`application.yml` lässt sich also weitgehend übernehmen. Schlüssel werden wie bei Spring locker
verglichen (`base-url`, `baseUrl`, `base_url`).

```yaml
space-harvester-app:
  data-directory: D:/SpaceHarvester/daten     # Standard: %USERPROFILE%\.space-harvester\data

space-harvester:
  sources:
    - id: confluence
      type: confluence
      title: Confluence
      base-url: https://confluence.example.org
      auth:
        type: pat                               # none | basic | pat
        token: ${CONFLUENCE_TOKEN}
      client-certificate:                       # optional, mTLS zusätzlich zur Anmeldung
        enabled: true
        type: windows-my                        # pkcs12 | windows-my
        thumbprint: ${CONFLUENCE_CLIENT_THUMBPRINT}
      trust-bundle: windows                     # optional: windows oder Name unter spring.ssl.bundle
  network:
    proxy:
      mode: pac-url-powershell                  # Standard unter Windows; PAC-Fehler fallen nie auf DIRECT zurück
    async-transport: web-client

spring:
  ssl:
    bundle:
      pem:
        firma:
          truststore:
            certificate: D:/SpaceHarvester/firma-ca.pem
```

- **Geheimnisse** (Passwort, Token, Zertifikatspasswort) nie in die Datei schreiben, sondern als Platzhalter
  `${NAME}` referenzieren. Token und Passwort gibt man im Assistenten ein; die App legt sie verschlüsselt ab (siehe
  [Quellen-Assistent](#quellen-assistent)) und setzt sie beim Start selbst. Sonst kommen Platzhalter aus
  Java-Systemeigenschaften (`-DNAME=…`), dann aus Umgebungsvariablen. Der Core liest selbst keine Umgebung.
- **Fehlt ein Token oder Passwort**, startet die Quelle nicht, die App läuft aber weiter: Wissensquellen zeigt
  „Zugangsdaten fehlen“; **Bearbeiten …** nimmt den Wert dauerhaft auf, **Zugangsdaten eingeben …** nur für die
  Sitzung.
- **Fehler in der Datei** verhindern den Start nicht: Die betroffene Quelle fehlt, Status und Einstellungen nennen
  Quelle und Feld. YAML-Fehler nennen nur die Zeile, nie den Inhalt.
- **Azure Key Vault** und **Config Server** sind Spring-Profile des Dienstes; die App liest sie nicht direkt.
  Werte aus Key Vault kommen als Umgebungsvariable in die App (z. B. Startskript mit
  `az keyvault secret show --query value`).
- **Datenordner:** Bestand (Lucene), Aufträge und Analysen liegen unter `data-directory/cache`, Exporte unter
  `data-directory/exports`, Anhänge unter `data-directory/assets`. Ein laufender Dienst und die App dürfen nicht
  denselben Datenordner verwenden (Lucene sperrt ihn).
- **Protokoll:** `%USERPROFILE%\.space-harvester\logs\space-harvester-app.log` (sieben Tage), anderer Ort über
  `SPACE_HARVESTER_LOG_DIR`. Geheimnisse erscheinen dort nie. Die Datei bekommt alle Meldungen, auch die aus
  `java.util.logging` und `System.Logger` (Quellen aus dem Enterprise AI Client, KeePass, Core; `ConsoleLogging`).
- **Große lokale Ordner** (Angelo 27./28.11.2026): Vor jedem Abgleich einer Ordner-Quelle, den ein Klick startet
  (Indexieren, Bestand abgleichen, Initialisieren, Änderungen prüfen, Nachholen), zählt die App die Größe des Ordners.
  Liegt sie über `space-harvester-app.large-folder-size` (Vorgabe 5GB, `0` nie; **Einstellungen › Allgemein › Ablage ›
  Hinweis auf große Ordner ab**), weist „Großer Ordner“ darauf hin, dass das Indexieren lange dauern kann, nennt die
  größten Unterordner und fragt „… wirklich synchronisieren?“ mit **Ja**/**Nein**. Es ist nur ein Hinweis: Ja startet
  den Abgleich unverändert, blockiert oder ausgeschlossen wird nichts. Unterordner weglassen geht wie immer per
  Rechtsklick › Ausschließen. Nach Ja fragt die App für diesen Ordner bis zum Neustart nicht wieder.
- **Terminal-Ausgabe:** Das Terminal, aus dem die App gestartet wurde, bleibt ohne Angabe still.
  `logging.threshold.console` (derselbe Schlüssel wie beim Dienst: `off`, `error`, `warn`, `info` oder `all`) bzw.
  **Einstellungen › Allgemein › Terminal-Ausgabe** legt fest, ab welcher Stufe Meldungen dort erscheinen; „Warnungen“
  zeigt also auch Fehler. Gilt sofort, ohne Neustart; die Protokolldatei bleibt vollständig.

## Bereiche

| Bereich | Inhalt |
|---|---|
| Suche | Eine Seitenadresse (jede Form der Quelle, etwa `/display/KEY/Titel` oder `viewpage.action?pageId=…`), ein Confluence-Bookmark oder ein Lesezeichen `space-harvester://<Quelle>/page/<ID>` im Suchfeld öffnet die Seite direkt über die Adressauflösung des Core (`Harvester.addresses().resolve`, #178; passt sie in mehreren Quellen, stehen die Seiten zur Wahl in der Liste); sonst reine Schlagwortsuche über den Cache (`KeywordSearch`, [ADR 0013](adr/0013-suche-ueber-den-cache.md)): die native Suche jeder Quelle entdeckt passende Seiten, der Core legt sie mit den Rechten des Aufrufers in den Cache, die Treffer kommen aus dessen Volltextindex; Spalten Titel, Quelle, Space, Auszug (aus dem Cache; liegt der Treffer im Text eines Anhangs, steht vorn „Treffer im Anhang „Name““, #183), Geändert; je Stapel 25 Treffer statt des Höchstwerts des Core; die Funde der Quellen stehen sofort als vorläufige Treffer in der Liste (`Results.ranked()`: geladene zuerst, dann die vorläufigen nach Titel und Auszug bewertet, ADR 0016), während der Core die besten in den Cache lädt; die Aktionszeile am unteren Rand zeigt sofort beim Start einen Balken über die volle Breite, unbestimmt bis der Core die Gesamtzahl kennt, dann Balken und Zähler aus `progress(id)` („12 von 25 Seiten im Cache · 7 Treffer“) mit „Abbrechen“ mittig im Balken (`cancel(id)`; derselbe Balken wie der globale der Aufträge); die Liste bleibt dabei bedienbar, die App ist für den Ladestand des Stapels beim Core angemeldet (`subscribeSearchProgress`, ADR 0027; seit 13.11.2026 kein Zeitgeber mehr) und stellt bei jeder gemeldeten neu geladenen Seite denselben Stapel erneut, nie den nächsten; geladene Treffer rücken nach vorn, kein Treffer verschwindet, frühere Stapel bleiben oben, die Auswahl bleibt; meldet der Core `done`, steht dort „Die Suche ist abgeschlossen“ (nach „Abbrechen“ „Laden abgebrochen“), mittig auf der dann leeren Spur „Fertig“, „Abgebrochen“ oder „Fehlgeschlagen“; eine neue Eingabe bricht das Laden ab; weitere Stapel holt „Weitere laden“, das erst nach dem Laden und nur bei weiteren Ergebnissen erscheint; keine Synchronisierung nötig; unter der Liste je Quelle „keine eigene Suche“ bzw. „nicht erreichbar (Grund)“ und „unvollständig“, statt still keine Treffer; die eine Suchleiste steht nur im Bereich Suche, rechts daneben das Häkchen „Semantische Suche“ (Vorgabe aus) und ein Info-Symbol mit den Erklärungen als Tooltip; das Häkchen folgt `Harvester.searchProfile()`: ohne wirksames Embedding-Modell (Modell und Dimension) ist es gesperrt und nennt im Tooltip den Grund („Gesperrt: kein Embedding-Modell eingerichtet …“), wie die gesperrten Export-Icons; die Umfangszeile nennt den aktiven Modus („Modus: Schlagwortsuche“ bzw. „Modus: Semantische Suche“); unter den Suchmethoden zusätzlich das Häkchen „Nur Fachbegriffe“ (K5b, Vorgabe aus, gilt für die Sitzung, „Modus: Fachbegriffe“): statt der Treffertabelle zweigeteilt links die Fachbegriffe des Glossars zum Suchtext (auch über ein Synonym, gedämpft „über „…““; leeres Feld zeigt alle des links gewählten Bereichs, blätternd beim Rollen), rechts die Synonyme des gewählten, je Zeile grüner Punkt für bestätigt, ✓ Bestätigen und ✕ Ablehnen (dieselben Aufrufe wie Fachglossar und Beziehungen; Ablehnen ohne Rückfrage, der nächste rückt nach, die Ansicht springt nicht), darunter das Feld „Synonym hinzufügen …“ mit Plus (Enter fügt hinzu, manuell und bestätigt); neu gelesen nur auf Meldung von Glossar und Beziehungen (`TermRelations.subscribe`). Der Chat übernimmt diese Methode nicht; angehakt läuft die progressive Suche des Core (ADR 0017, `Harvester.progressiveSearch()` mit `Harvester.searchProfile()`): die Anfrage selbst sofort, dann ihre Varianten (vom Chat-Modell des KI-Dienstes, ohne Chat-Modell nach Regeln; der Tooltip des Häkchens sagt, welches gilt) als Schlagwörter unter der Umfangszeile (gelb: brachte neue Treffer, grau: übersprungen oder fehlgeschlagen), alle Treffer gegen die ursprüngliche Anfrage bewertet und nach jeder Freigabe eingeordnet, ohne dass die Auswahl springt; die Fortschrittszeile zählt „Suche läuft · 2 von 6 Suchanfragen · 14 Treffer“ und nennt am Ende den Grund des Core („Die Suche ist abgeschlossen · genug passende Treffer“, „… · alle Suchanfragen gelaufen“, „… · Zeit- oder Abfragebudget ausgeschöpft“, „Suche abgebrochen“), **Abbrechen** beendet Suchanfragen und Nachladen, eine neue Eingabe bricht die laufende Suche ab; ohne „Weitere laden“; den Umfang wählt der Explorer links: ohne Auswahl „In: Alle Wissensquellen“ (globale Suche des Core ohne `sourceIds`, ADR 0009), eine gewählte Quelle sucht mit `sourceId`, mehrere (Strg-Klick) mit `sourceIds`, ein gewählter Space oder eine Seite beschränkt auf diesen Space; die Zeile im Popup der Suchoptionen nennt den Umfang („In: Beta › DEV“); dort steht je eingetragener Wissensquelle ein Häkchen (Vorgabe alle an, Angelo 20.11.2026, ersetzt „Überall suchen“): abgehakt fehlt die Quelle in der Suche, auch wenn der Explorer sie wählt, und ohne Auswahl im Explorer sucht die App in allen angehakten Quellen; darunter je Dokumentart ein Häkchen (`DocumentKind`: Seiten (HTML), PDF, Word, PowerPoint, Excel, Text, Bilder, Videos, Audio, E-Mails, Archive, Sonstige Dateien; Vorgabe alle an), die Zeile „Dateitypen: …“ nennt die Auswahl; die Art ergibt sich aus der Dateiendung, ohne sie aus dem von der Quelle gemeldeten Medientyp (#964), ohne beides ist es eine Seite; der Volltextindex filtert vor der Rangfolge (gespeicherter Medientyp je Eintrag), Funde der Quellen und Treffer der semantischen Suche nach dem Namen; beide Häkchengruppen gelten für die Sitzung; „Weitere laden“ blättert weiter; unter „Suchmethoden“ direkt unter „Nachbarseiten einbeziehen“ das Häkchen „Synonyme der Fachbegriffe einbeziehen“ (K5a, Vorgabe aus, gilt für die Sitzung, im Modus „Nur Fachbegriffe“ wirkungslos): Die Modus-Zeile endet dann auf „ + Synonyme“, zu bestätigten Fachbegriffen kommen ihre vorgeschlagenen Synonyme dazu, ein Treffer nur darüber trägt die Marke „Synonym (Vorschlag)“ (bestätigt „Synonym“) mit Fachbegriff und Synonym im Tooltip; Kürzung auf drei zusätzliche Anfragen und ein nicht lesbares Glossar stehen gelb in der Statuszeile; Chat und Suchqualitätslauf folgen dem Häkchen; darunter „Seiten zu Fachbegriffen einbeziehen“ (W8, Vorgabe aus, Stellung bleibt erhalten): Nennt die Anfrage einen bestätigten Fachbegriff oder ein bestätigtes Synonym, kommen hinten bis zu 20 Seiten dazu, auf denen der Wissensgraph Aussagen zu ihm belegt, mit der Marke „Fachbegriff „…““ (Tooltip und Overlay nennen den Begriff); die Modus-Zeile endet auf „ + Fachbegriffe“; ein gekappter Bereich (über 500 Seiten) und eine nicht ganz gelaufene Begriffssuche stehen gelb in der Statuszeile; der Suchqualitätslauf folgt („Mit Seiten zu Fachbegriffen messen“, Namenszusatz „ – mit Fachbegriffen“), der Chat folgt später |
| Wissensquellen verwalten | Die Verwaltungszentrale für Bestand und Synchronisierung, rechts oben neben den Einstellungen; navigiert und gelesen wird im Explorer. Links unten **Quelle hinzufügen …** ohne Hinweistext; das Quellenformular trägt in der Kopfzeile links neben dem ✕ ein rundes Fragezeichen (`HelpButton`, Klick öffnet ein `InfoPopup`, das erst bei Klick daneben oder Esc schließt) mit dem Hinweis, dass die Oberfläche nur die Konfigurationsdatei direkt ändert (kein Vorrang, zuletzt gespeichert gilt; Geheimnisse nur als Platzhalter im Tresor; neue Quelle startet die Laufzeit neu; Vorrang nur im Dienst). Je Quelle eine Karte mit Verbindungszeichen und Symbolknöpfen: Stift öffnet die Einstellungen, Papierkorb entfernt nach Rückfrage (die KI-Freigabe der Quelle verschwindet mit), ⋯ mit **Bearbeiten …** (Quellenformular), **Verbindung prüfen …** (lädt die Spaces live und zeigt die Verbindungsdiagnose des Core als Stufenliste: Proxy-Route, Namensauflösung, TCP-Verbindung, TLS, Anmeldung, API, je mit Zustand, Meldung und bei Warnung oder Fehler dem Hinweis, was zu tun ist; `SourceManagement.diagnose`, #189), Herunterladen, **Abschalten …**/**Einschalten** (abgeschaltet ruht die Quelle: nicht durchsucht, gelesen oder abgeglichen, laufende Aufträge brechen ab, Einstellungen und Bestand bleiben; `space-harvester-app.disabled-sources`, im Core `SourceManagement.setEnabled`), Zugangsdaten für die Sitzung, **JSON-Paket importieren …** (wählt ein oder mehrere `export.zip` „JSON mit Medien“ ab `json-package/3` oder ganze Ordner, ein Ordner steht für alle `.zip` darin; nennt Pakete bzw. Space, Seiten- und Dateizahl und fragt einmal „… wirklich in die Quelle <Name> importieren?“ mit **Ja**/**Nein**; Spaces, die schon Daten haben, nennt die Frage, Ja ersetzt sie; ein Teilbaum-Paket in einen Space mit Daten und unlesbare Dateien werden übersprungen und genannt; ein einziger Auftrag `IMPORT` liest alle Pakete nacheinander ein, ein unpassendes überspringt er als Warnung (Auftrag dann unvollständig) mit Fortschritt in der Statuszeile übernimmt Seiten, Bilder, Anhänge und Lese-Ansichten ohne die Quelle zu fragen; im Core `ExportPackageImport`, docs/CONVERTERS.md) und als letzter Eintrag **Daten bereinigen …** (nach der Rückfrage „Alle gespeicherten Daten der Quelle <Name> löschen? Der Index muss danach neu aufgebaut werden, das kann lange dauern.“ mit **Löschen**/**Abbrechen** löscht ein Auftrag mit Fortschritt in der Statuszeile alles, was lokal von dieser Quelle gespeichert ist: Seiten, Katalog, Suchindex, Analysen, Anhänge und Bilder, Begriffsbeziehungen, geprüfte Fakten, Aussagen; die Quelle bleibt eingerichtet, auch abgeschaltet bereinigbar, andere Quellen bleiben unberührt; im Core `SourceManagement.purge`). Rechts Textreiter: **Spaces** mit Filter (Doppelklick oder Enter öffnet unter Inhalte), Spalten **Katalog** (Unbekannt, Teilbestand, Erfasst) und **Bekannt / im Index** (bekannte Seiten gegen Seiten mit Inhalt, dazu veraltete und zurückgehaltene; `Harvester.catalog`, aus dem Cache ohne Quellenzugriff), Häkchen je Space und rundem Export-Knopf je Zeile; am unteren Rand **Ausgewählte herunterladen …** und **Alle herunterladen …**. Alle drei starten die Downloads dieser Spaces sofort; darüber die Zeile des Space mit dem Kreispfeil **Bestand abgleichen** (vollständiger Abgleich des gewählten Space, mit Häkchen aller angehakten, je Space ein Auftrag, sofort angewendet: neue Seiten aufnehmen, geänderte aktualisieren, verschobene neu zuordnen, bestätigt gelöschte entfernen, nicht mehr sichtbare aus der Suche nehmen; Betriebsart `sync-cache`: unbekannte Seiten nur in den Katalog, gecachte bei neuer Version neu laden; das Ergebnis zeigt die Auftragskarte mit Neu, Nur im Katalog, Veraltet, Inhalt geändert, Verschoben, Entfernt, Zurückgehalten und Endgültig bereinigt), **Initialisieren** (nur den Seitenkatalog anlegen, `catalog-only`, ohne Inhalte), **Änderungen prüfen** (Änderungssuche seit dem letzten Lauf, `listing=changes`; ohne Änderungssuche der Quelle gleicht der Core den Bestand ab); die Kreispfeile an der Quellenkarte holen je Space nach (`Workspace.catchUp`) und bleiben grau, bis jeder Auftrag beendet ist, gemeldet vom Core (`subscribeJobs`, ADR 0027; seit 14.11.2026 kein Zeitgeber mehr) und **Strategie …** (öffnet den Reiter Synchronisierung); „Herunterladen“ beschafft den JSON-Datenbestand und gleicht nichts ab. **Synchronisierung**: was für die Quelle gilt, in drei Bereichen: Erkennung (über die Suche immer; automatische Änderungssuche per CQL, regelmäßige Bestandsinventur nur mit Metadaten und Webhooks, letztere nur im Server, standardmäßig aus; von Hand der Kreispfeil), Aktualisierung (Aktualisierung gespeicherter Seiten wie unter Einstellungen › Cache) und Bereinigung (Löschung bestätigt: sofort entfernt; nicht mehr sichtbar: sofort aus der Suche, Rohdaten bis zur Frist zurückgehalten; Abgleich fehlgeschlagen: Bestand unverändert); eigene Regeln stehen in Tinte mit „(Regel dieser Quelle)“, sonst gedämpft „(wie global)“. Rechts oben im Reiter **Diese Quelle anpassen …** (Stift) setzt je Feld eine eigene Regel oder lässt es „Wie global“; der Hinweis unter jedem Feld nennt den globalen Wert. Dauern sind Zahl plus Einheit (Sekunden, Minuten, Stunden, Tage; `DurationField`), kein Text wie „1d“: automatische Änderungssuche und regelmäßige Bestandsinventur als Abstand (mindestens 1 Minute), Betriebsart (Nur katalogisieren, Cache synchronisieren, Vollständig synchronisieren), Nachholen beim Start, Abgleich vor jeder Suche, Webhooks, **Hintergrundbefüllung im Leerlauf** (ADR 0016: lädt Seiten des Katalogs ohne oder mit veraltetem Inhalt, solange nichts anderes läuft; global unter Einstellungen › Cache an, dort auch wie viele gleichzeitig, 1 bis 16, Standard 2; je Quelle An, Aus oder wie global), Aktualisierung gespeicherter Seiten mit Frist und die Frist für gesperrte Seiten; in der Datei `space-harvester.sync.sources.<Quelle>.<Feld>` (`interval`, `inventory-interval`, `mode`, `catch-up-on-start`, `before-search`, `events`, `refresh-strategy`, `max-age`, `withheld-retention`, `background-fill`; global `space-harvester.sync.background-fill` und `background-parallelism`), wie `SourceSyncOverride` im Core; Entfernen der Quelle entfernt auch ihre Regeln. Die Regeln wirken, sobald die Laufzeit sie an den Core übergibt; **Alle Quellen …** (Stift) öffnet den Dialog **Synchronisierung aller Quellen** (derselbe wie unter Einstellungen › Cache): dieselben Felder mit den gemeinsamen Werten, Abstände mit „Aus“ statt „Wie global“, dazu die Parallelität der Hintergrundbefüllung; in der Datei `space-harvester.sync.interval`, `inventory-interval`, `mode`, `catch-up-on-start`, `before-search`, `events`, `background-fill`, `background-parallelism`, `cache.max-age`, `cache.version-check` und `sync.withheld-retention`, **Einstellungen** ohne Geheimnisse (Anzeigename, Adresse und Ordner direkt mit dem Stift, Enter übernimmt, Escape verwirft; Token oder Passwort per Dialog, unter Windows verschlüsselt gespeichert; Anmeldung, Client-Zertifikat, **Serverzertifikate prüfen** und Proxy je in einem eigenen kleinen Dialog: Client-Zertifikat oben die Herkunft (keins, Windows-Zertifikatsspeicher, Datei), darunter die Auswahl aus dem Windows-Speicher, Alias und Fingerabdruck kommen aus dem gewählten Zertifikat; Serverzertifikate prüfen wie für alle Quellen oder mit einem konfigurierten Bundle, die bisherige Wahl bleibt; Proxy gilt für alle Quellen und ist auch unter Einstellungen erreichbar; dort auch **Proxy-Benutzer** und **Proxy-Passwort** für Proxys mit Anmeldung (BASIC, #189: in der Datei nur `auth.username`, das Passwort unter Windows verschlüsselt im Tresor unter `secrets/network`, sonst nur für die Sitzung; ein `auth.password` in der Datei wird nicht gelesen) und unter **Erweitert** ein eigenes **PowerShell-Skript** bzw. **VBScript** zur PAC-Ermittlung (`pac-discovery-script`, nur bei diesen beiden Modi)), **Fähigkeiten**. Laufen Aufträge, fragt jedes Übernehmen vorher nach, denn die Quellen starten dabei neu und laufende Aufträge brechen ab |
| Inhalte | Die Leseansicht; welche Seite sie zeigt, wählt der Explorer links (auch die Suche, ein Auftrag oder eine Adresse), eine eigene Quellen-, Space- oder Seitenauswahl gibt es nicht. Oben „Wissensquelle › Space“ der gezeigten Seite und **Seiten-ID oder Adresse** (öffnet eine Seite der aktuellen Wissensquelle; mit nur einer Quelle immer diese). Daneben der Umschalter **Baum | Liste**: Baum (Standard) navigiert im Explorer, Liste zeigt links neben der Seite alle Seiten des aktuellen Space (Titel, Geändert; aus dem Bestand, ohne Bestand live, beim Scrollen nachgeladen, nach Titel filterbar), ein Klick öffnet die Seite. An jeder Seite **Lesezeichen kopieren** (stabile Adresse mit Version, `PageBookmark` des Core). Eine gewählte Seite lädt sofort, auch ohne Bestand; „Inhalte öffnen“ eines Auftrags wählt den Space bzw. die Startseite im Explorer und zeigt den Reiter **Export**; die Reiter **Export** und **Chat** hängen an der Auswahl links, nicht an der gezeigten Seite; Senden im Chat trägt die lokal gespeicherten Seiten der Auswahl in die Liste freigegebener Seiten ein (`releasePagesForChat`, ADR 0028, auch ohne Haken an der Quelle; die Statuszeile nennt die neuen), zu sehen unter Einstellungen › Sicherheit; der Reiter Bilder bietet „Bilder beschreiben“ auch für eine so freigegebene Seite (`imagesReleased(sourceId, pageId)`); der Core löst sie zu Seiten auf (`Workspace.resolveSelection`, ADR 0029: Quelle, Space oder Seite samt allen Unterseiten): neben den Lade-Knöpfen **Bilder/Anhänge beschaffen** (`Workspace.collectAssets`, ADR 0029 Schritt 7: je Space bzw. Teilbaum ein Auftrag „Bilder beschaffen“ und bei eingeschalteten Anhängen „Anhänge beschaffen“ für die lokal gespeicherten Seiten, ohne Export; `selection=true` statt `exportId`; ein zweiter Klick gibt den offenen Auftrag zurück bzw. lässt einen beendeten erneut laufen; ohne lokal gespeicherte Seiten gesperrt mit „Nichts lokal gespeichert“); die Format-Knöpfe unter Ausgabe starten je Space bzw. Teilbaum der Auswahl zwei eigene Aufträge mit Status unter Aufträge (`Workspace.exportFiles`, Angelo 16.11.2026): erst die Daten, dann „Datei erzeugen“ (`JobType.CONVERSION`, wartet und startet von selbst, sobald die Daten fertig sind); mit Bestand sind die Daten die Ausgabe aus dem Bestand (nur der Seiten-Cache, nie die Quelle; hat sich nichts geändert, kommt der fertige Auftrag zurück), ohne Bestand lädt der erste Auftrag die Seiten erst von der Quelle, die Knöpfe sind also nie gesperrt (Tooltip „lädt erst die Seiten von der Quelle“); je Auswahl läuft höchstens ein „Datei erzeugen“ zugleich; das Ende kommt per Auftragsmeldung, Datei und Hinweise liest die Karte über `Workspace.producedFile`; nur aus dem Katalog bekannte Seiten fehlen, veraltete kommen im gespeicherten Stand mit (Auftrag dann unvollständig); Export zeigt unter Stand die Zeile **Bestand** „n von m Seiten lokal“ (bei einer Seite „samt Unterseiten“), der Chat zählt sein Wissen daraus, beide nennen „lückenhaft, Space ohne Inventur“, wenn ein berührter Space keine Inventur hat; „Noch nicht geladen“ steht nur ohne Bestand; für eine Wissensquelle und für „Wissensquellen“ (alle Quellen) zeigt Export dieselben Karten Stand und Ausgabe über alle Spaces (Angelo 17.11.2026): jeder Format-Knopf startet je Space eigene Aufträge und getrennte Dateien, auch Confluence-Metadaten und Analytics (die Ansicht reicht dem Core je Space der Quelle eine Wurzel, wie der Download-Knopf der Seitenleiste, damit auch nie geladene Spaces erst laden), „Alle Spaces laden“ startet je Space einen Download, die Dateiliste nennt je Space seine laufenden Aufträge und fertigen Dateien (bei „Wissensquellen“ mit Quellentitel davor, „Öffnen“ öffnet die jüngste Datei), die Rückmeldung nennt jede fertige Datei und wie viele noch offen sind; „gestartet“ und das Ergebnis jedes Exports (Space, Quelle, alle Quellen) stehen in der Statuszeile des Hauptfensters, nicht auf der Platte (Architekt 17.11.2026): die Laufmeldung bleibt, bis das Ergebnis sie ersetzt, das Ergebnis bleibt mit ✕, bis es der Benutzer wegklickt, nur Warnungen und Probleme stehen weiter als Platte über den Karten; nur „Wissensquellen“ fragt vor jedem Start zurück („Wirklich für alle n Spaces aller Wissensquellen … erzeugen?“, Ja/Nein), eine Quelle startet sofort; die Spaces-Übersicht mit dem Stand je Space steht im Reiter Info, nicht mehr unter Export; der Reiter hat keinen eigenen Titel und keinen Hinweistext, die Kopfzeile nennt die Auswahl; der Reiter Eigenschaften einer Wissensquelle (`SourcePropertiesView`) besteht aus drei Kästen Kennzahlen, Spaces und Einstellungen (Angelo 17.11.2026, `Comic.plate`), die Spaces-Zeilen in der farbigen Form des Export-Reiters „305 von 340 Seiten lokal · 5 veraltet · 2 gesperrt · Stand vom …“ (grün vollständig mit Inventur, orange sonst, grau „Noch nicht geladen“); die Überschrift „Wissensquellen“ im Explorer zeigt in der Mitte leer statt einer alten Seite oder Quelle (`PageDetailPanel.showAllSources`) und unter Eigenschaften die Gesamtsicht über alle Quellen (`SourcePropertiesView.all`: Kennzahlen zusammengezählt, Spaces mit Quellentitel davor, statt Einstellungen der Kasten „Quellen“ mit Typ, Anmeldung und aktiv je Quelle; Meldungen jeder Quelle lesen neu; die Bereichsanzeige oben links nennt nur „Wissensquellen“; eine Quelle ohne Space im Bestand steht orange mit „noch nicht geladen“, auch bei den Kennzahlen; ohne abgeschlossenes Update heißt die Zeile der geänderten Seiten „Seit Beginn der Aufzeichnung“, eine offene Erstbefüllung zählt nicht, ADR 0030); der Chat reicht die aufgelösten Seiten an Analysen › Graph weiter, dessen Filter **Nur Auswahl im Baum** (Vorgabe an, ohne Auswahl gesperrt) Fokus, Nachbarn und Begriffssuche auf sie eingrenzt (`Options.within`). Unter dem Titel der Pfad der Seite: Space mit Namen, dann die Vorfahren von oben nach unten (`PageNavigation.position`), ein Klick auf einen Vorfahren öffnet ihn; Quellen ohne Seitenbaum zeigen keinen Pfad. Seite mit den Reitern Leseansicht (Standard; ein gewählter Reiter bleibt beim Wechsel der Seite), Text, Eigenschaften, Anhänge, Verweise (Seiten, auf die sie verweist, und, wenn die Quelle sie vollständig kennt, Seiten, die auf sie verweisen, `PageNavigation.references`; ein Klick öffnet die Seite), Begriffe (nur diese Seite: Zahl der Akronyme, Bezeichner und Beziehungen, Stand der Analyse vom letzten Seitenabgleich „Aktuell“, „Veraltet“, „Fehlgeschlagen“ oder „Nicht durchgeführt“ samt „Vollständig“ oder dem Hinweis des Prozessors, die erkannten Begriffe als Pillen mit Filter; ein Klick springt zur nächsten Fundstelle im Text; Daten aus `PageAcronyms`, Bezeichner als zweite Pillenreihe aus `PageTerms` (#119), Beziehungen zwischen den Begriffen dieser Seite aus `TermRelations.forTerms` (#120) als Zeilen „API · Abkürzung für · Application Programming Interface (Vorgeschlagen, Regel)“), Absätze (#354: „Semantische Absätze“ dieser Seite aus `PagePassages` (#181, ADR 0020), nummeriert mit Themenzeile und kurzem Anriss, Stand wie bei Begriffen; ohne Embedding-Modell oder ohne Freigabe der Quelle der Hinweis auf die strukturelle Rückfallebene; ein Klick markiert den Absatz im Text; eine Passage-ID (#452, `PassageQueries.resolve`) öffnet ihre Seite in diesem Reiter mit dem Absatz gewählt und im Text markiert, bei älterer Fassung mit Hinweis), Bilder (#362, ADR 0021: je Bild der Seite Vorschau aus der Ablage, Beschreibung des Vision-Modells und ihr Stand „Beschrieben“, „Wartet auf Beschreibung“, „Fehlgeschlagen“ oder „Übersprungen“ samt Grund, Stand der Analyse wie bei Begriffen; aus `Harvester.imageAnalysis().read`, beschreibt beim Anzeigen nichts; **Bilder beschreiben** startet `describe` im Hintergrund, nur auf Abruf und mit sync-Freigabe; ohne Vision-Modell oder ohne Freigabe der Quelle für den KI-Dienst steht statt des Knopfs der Grund), Erweitert. Leseansicht (gerendertes HTML der Quelle aus dem Core, Bilder aus der Bildablage, Mermaid und draw.io als einmal gezeichnete und abgelegte Grafik des Core (draw.io: statt der Vorschau, die das Plugin neben dem Diagramm ablegt, das PNG aus den Quelldaten, `Assets.viewDiagram`; lässt es sich nicht zeichnen oder sind die Quelldaten nicht abrufbar, bleibt die Vorschau), fehlende Bilder rot markiert „[Bild fehlt: Name]“, verlangt die Quelle einen Einmalcode „[Für dieses Bild ist eine zusätzliche Anmeldung (Einmalcode) erforderlich: Name]“ (Text wie im EAC) samt Code-Formular über der Seite, nach dem Code lädt die Seite neu (#429), Klick auf ein Bild öffnet die Bildergalerie mit ◀/▶; bei eingebundenen Inhalten ohne nachgewiesene Leserechte nur ein Hinweis), Eigenschaften, Anhängen und Erweitert (Technische Angaben, Analyse, Originaldaten, Aktualität prüfen, Original speichern). Im Reiter Anhänge öffnet **Vorschau** (oder ein Doppelklick) den gewählten Anhang erst dann im Anhang-Viewer als Overlay über der Liste, wie im Enterprise AI Client: Bilder, PDF (Seiten blättern, Zoom), Text, Office über die Vorschau der Quelle (`Assets.preview`, nur Quellen mit Fähigkeit „Vorschau von Anhängen“), sonst Name, Typ und Größe; unten Speichern und Öffnen der Originaldatei. Über dem Reiter Text schwebt der Navigationsbanner der Dokumentnavigation, 1:1 aus dem Enterprise AI Client kopiert (`DocumentNavigationSky`, `NavigableDocumentPage`): die Kapitel als eine waagrechte Wolkenreihe, das aktive mittig und beim Rollen nachgeführt, das Mausrad über dem Banner verschiebt nur die Reihe, ein Klick springt zum Kapitel direkt unter den Banner, der Pfeil links klappt die Unterabschnitte des aktiven Kapitels als weitere Reihen auf, automatisch erkannte Abschnitte stehen kursiv in einer gestrichelten Wolke (Tooltip „automatisch erkannter Abschnitt“); der Banner liegt als Ebene über dem Text und nimmt ihm keine Breite. Die Daten kommen aus der Dokumentnavigation des Core (`harvester.documentNavigation().page`, Zeichenpositionen im angezeigten Text, #396), abgefragt beim Laden der Seite; ohne Modell oder Freigabe stehen dort sofort die Überschriften der Seite, ohne Überschriften bleibt der Banner aus |
| Herunterladen | Kein eigener Bereich mehr und kein Sammler: im Explorer rechtsbündig an jeder Wissensquelle, jedem Space und jeder Seite das Download-Symbol (runder Kreis beim Darüberfahren, Tooltip) und im Kontextmenü (Rechtsklick) **Herunterladen**, beides derselbe Anwendungsfall (`Downloads`); unter Wissensquellen verwalten **Alle herunterladen**, **Ausgewählte herunterladen** und der Knopf je Space. Der Auftrag startet sofort, ohne Dialog, Formatwahl oder Rückfrage: je Space ein Export-Auftrag, der die Seiten einmal als JSON-Datenbestand beschafft, eine Quelle heißt alle ihre Spaces, eine Seite sie samt allen Unterseiten (ein Auftrag, `ExportRequest.withRoot`; im Kontextmenü einer Seite zusätzlich **Nur diese Seite herunterladen**, `ExportRequest.withPage`, Tiefe 0; in Liste und Kachel „Quelle / Space ab „Startseite““, bis der Auftrag sie gelesen hat „Seite <ID>“; eine unbekannte oder nicht lesbare Startseite lässt ihn mit ROOT_NOT_FOUND scheitern); die App zeigt den ersten unter Aufträge, die Statusleiste meldet, was nicht startete. Ein Abgleich vorher ist nicht nötig, fehlende Seiten liest der Download selbst. Herunterladen beschafft, „Exportieren“ unter Aufträge erzeugt daraus PDF, Word, Markdown, JSON oder die Analyse im Ausgabeordner |
| Begriffe | Die quellenübergreifende Sicht auf die je Seite ermittelten Begriffe (#339), Reiter in dieser Reihenfolge: **Akronyme** (Globales Akronymverzeichnis, alle berechtigten, aktuell indexierten Seiten: Akronym, Bedeutung, Fundstellen), **Bezeichner**, **Beziehungen** (#120: Begriff, Beziehung, Zu Begriff, Status, Herkunft aus `Harvester.termRelations()`, erst vorgeschlagene und bestätigte, dann die abgelehnten, die sichtbar bleiben und nie wieder vorgeschlagen werden; Buchstabenleiste und Nachladen beim Scrollen wie bei Bezeichnern, Seiten von je 200 über den gemeinsamen `Pager`; Chips filtern nach Art (Abkürzung, Synonym, Schreibvariante, Verwandt; Vorgabe alle, der Filter fragt den Core), damit ersetzt die Liste den früheren Reiter „Synonyme“; **Neue Beziehung …** und **Synonyme vorschlagen** stehen oben rechts in der Reiterzeile; **Bestätigen**, **Ablehnen** und **Entfernen** (eine manuelle löscht der Core, jede andere lehnt er ab) gehen mit dem gezeigten Stand an den Core und erneuern nur die Zeile; hat sie inzwischen jemand geändert, liest die Liste diese Zeile nach und sagt es; Vorschläge entstehen aus der Akronym-Regel des Core, die nach jeder Anreicherung von selbst läuft (#386); die App hat dafür keinen eigenen Knopf), je mit Suchfeld über alle Spalten, und **Fachglossar** („noch nicht verfügbar“). Die Verzeichnisse füllt der Begriffsindex des Core (#119, #120). Die Läufe **Fachbegriffe ermitteln** und **Synonyme vorschlagen** folgen ihren Aufträgen über die Meldungen des Core (`observeJobs` bzw. `subscribeSynonymJob`, mit dem Auftraggeber der App, ADR 0027, seit 13.11.2026 kein Zeitgeber mehr; nur das Bündeln von Glossar-Änderungsmeldungen zu einem Neuladen bleibt eine kurze Verzögerung) |
| Aufträge | Abgleiche, Downloads und die Folgeaufträge, die der Kern selbst einplant (Anreicherung nach jedem bestätigten Abgleich oder Einlesen, „Bilder beschaffen“ nach jedem Download: „Bilder beschaffen · X von Y Bildern geprüft, Z abgelegt“). Seit 13.11.2026 (Angelo) ein reiner Download-Manager: Oben die Auftragsliste über die volle Breite; je Zeile rechtsbündig die Symbolaktionen im Stil der Space-Aktionen (Kreis beim Darüberfahren, Tooltip): ein Fortschrittsbalken über die ersten fünf Plätze (Bilder- und Anhänge-Zeilen zeigen bewusst Ausgelassenes als eigene Zahl und im Balken gelb, rot bleibt für Fehler und fehlenden Zugriff), **Diagnose ansehen** (bei gescheiterten **Fehler diagnostizieren**; springt unter Einstellungen › Diagnose zu genau diesem Auftrag), **Inhalte öffnen** (wählt den Space bzw. die Startseite des Auftrags im Explorer und zeigt Inhalte › **Export**), dann die Zustandsaktionen und **Auftrag löschen** (nach Rückfrage samt Diagnose; laufende erst abbrechen). Darunter über die volle Breite die Kachel **Auftrag** (Zustand, Quelle, Space, Startseite, Zeiten, Phase, Zähler je Auftragsart, bei Abgleichen darunter das Ergebnis je Kategorie samt Teilfehlern). Format-Knöpfe, Datenbestand, erzeugte Dateien, Hinweise und Ausgabeordner stehen nicht mehr hier, sondern unter Inhalte › Export (`ExportPanel`). Die Liste liest die Aufträge einmal und danach nur auf Meldung des Core (`subscribeJobs`, ADR 0027: jede Änderung, Löschung und jedes Diagnoseereignis; seit 13.11.2026 kein Zeitgeber mehr, nur der Balken ohne messbaren Fortschritt bewegt sich per Animation). Der Fortschritt steht im globalen Balken über der Statusleiste, in jedem Bereich ohne eigene Aktionszeile: links der Schritt (Export: „Seiten abrufen · X von Y Seiten geladen oder geprüft“, dann „Seiten exportieren · X von Y exportiert“; Anreicherung: „Anreichern: Prozessor (i/n) · X von Y Schritten“), mittig **Abbrechen**, solange er läuft, danach dort „Fertig“, „Abgebrochen“ oder „Fehlgeschlagen“; ohne Auswahl folgt er dem jüngsten laufenden Auftrag. **Erneut abgleichen** steht bei Abgleichen neben dem Titel. Verlangt die Quelle beim Bilderbeschaffen einen Einmalcode (ADR 0018), steht der Auftrag in Liste und Kachel auf „Wartet auf Anmeldung“ und über den Kacheln die Abfrage wie im Enterprise AI Client: **Zusätzliche Anmeldung erforderlich**, Hinweis der Quelle, nach einem falschen Code ihr Fehler in Rot, Feld **OTP-Code**, **Code erneut senden** (nur wenn die Quelle es anbietet), **Bestätigen** und **Ohne Anmeldung fortfahren** (die übrigen Dateien fehlen dann mit „Anmeldung erforderlich“); nach dem richtigen Code lädt der Auftrag an derselben Stelle weiter. Ohne Auswahl zeigt sie die älteste offene Anforderung; dieselbe Abfrage steht in der Leseansicht, wenn die Quelle der Seite einen Code verlangt. Der Code geht nur an `SignInRequests.submit` und steht in keiner Datei, keinem Protokoll und keinem Export; die App wartet höchstens `SignInRequests.DEFAULT_WAIT` (15 Minuten). **Abgeschlossene Aufträge löschen …** entfernt alle beendeten nach Rückfrage; laufende bleiben, Dateien im Ausgabeordner und der Seitenbestand bleiben |
| Status (seit 13.11.2026 kein Bereich der Icon-Leiste mehr, sondern die Seite **Diagnose** der Einstellungen; „Diagnose ansehen“ unter Aufträge, Icon Pulslinie, führt dorthin) | Diagnosezentrum: oben nur, was fehlt (Konfiguration, Zugangsdaten); darunter die Tafel **Hintergrundbefüllung** (ADR 0016, `Harvester.acquisitionStatus`; solange sichtbar beim Planer angemeldet, `subscribeAcquisition`, ADR 0027, seit 13.11.2026 kein Zeitgeber mehr): Zustand in Worten (lädt im Hintergrund, pausiert: eine Suche lädt Seiten, pausiert: eine Aktion hat Vorrang, wartet kurz nach der letzten Aktion, nichts zu laden, abgeschaltet), Warteschlange, Lädt gerade (für Suche oder Aktion · im Hintergrund, höchstens N), Geladen samt vorgezogenen, Fehlgeschlagen, letzte Prüfung des Katalogs und je Quelle wartend · geladen · fehlgeschlagen; darunter die jüngsten 500 Diagnoseereignisse der Aufträge ([DIAGNOSTICS.md](DIAGNOSTICS.md); solange sichtbar beim Core angemeldet, jedes neue Ereignis lädt die Liste gebündelt neu, `subscribeJobs`, ADR 0027, seit 13.11.2026 kein Zeitgeber mehr) und die letzte Verbindungsprüfung je Quelle, neueste zuerst, mit Zeit, Schwere, Komponente, Phase, Code, HTTP-Status, Proxy-Route, TLS-Befund, Auftrag und Meldung. Filter **Alle**, **Fehler** (Fehler und Warnungen), **Netzwerk**, **Aufträge**, Zeitraum und Freitext (auch Auftrags-ID); ein gewähltes Ereignis zeigt unten alle Befunde und die Ausnahmekette, **Kopieren** übernimmt sie, **Löschen** entfernt es. **Protokoll bereinigen …** löscht die Ereignisse beendeter Aufträge älter als eine Stunde, einen Tag, eine Woche oder alle; Ereignisse laufender Aufträge bleiben. Alles ist maskiert (`Redaction`), Geheimnisse erscheinen nie. Ohne Quelle die Willkommensansicht mit dem Einstieg in den Assistenten |
| Einstellungen | Reiter wie im Enterprise AI Client; jede Änderung schreibt `space-harvester-app.yml`. KI-Dienst, Modelle, Freigaben je Quelle, Dateizugriff, Aktualisierungsstrategie, Frist für gesperrte Seiten und Synchronisierung samt Regeln je Quelle übernimmt der laufende Harvester über seinen `ConfigurationManager` ohne Neustart (ADR 0015, `Harvester.builder().configuration`); laufende Aufträge laufen weiter. Quellen, Abschalten, Proxy, Serverzertifikate, Ablage, Zerlegung für Embeddings und neue Zugangsdaten einer Quelle starten die Laufzeit neu. **Einrichtungsassistent** wie `SetupWizardPanel` im Enterprise AI Client, mit dem Space-Harvester-Schiff in der Sprechblase statt Merlin und der Schrittleiste oben: **Wissensquellen** (die eingerichteten Quellen mit Status „Eingerichtet · Prüfung ausstehend/Verbindung erfolgreich/fehlgeschlagen“, **Quelle hinzufügen …** und **Bearbeiten …** öffnen das Quellenformular), **Netzwerk** (Proxy, Serverzertifikate, **Verbindung testen** baut je Quelle eine echte Verbindung auf und meldet „Verbindung erfolgreich“ oder „Verbindung fehlgeschlagen“ mit der Stufe aus `SourceManagement.diagnose`), **KI-Dienst** (optional), **Modelle** (lädt beim Betreten die Modelle des Dienstes und wählt wie `ModelPreselection` im Enterprise AI Client vor: eine angebotene Wahl bleibt, sonst das Vorzugsmodell aus `setup-models.properties`, sonst das erste passende), **Abschluss** mit der Übersicht der gespeicherten Einstellungen und ihres Prüfstands. Die Schrittleiste zeigt den aktuellen Schritt hervorgehoben, grün nur Eingerichtetes und Geprüftes (Quellen erreichbar, Dienst mit API-Key, Embedding-Modell mit Dimension), sonst neutral; Ansehen allein setzt kein Häkchen. Jeder Schritt nutzt dieselben Bausteine wie die Reiter und speichert sofort. **Quellenformular** (dasselbe in Wissensquellen und im Assistenten, ein Formular statt eines Assistenten): Art aus der Typenliste des Core (`Harvester.sourceTypes()`, #375, in seiner Reihenfolge; ohne Laufzeit nur Confluence und Ordner), Adresse, Anzeigename, Kennung; Confluence und Ordner behalten ihr Formular, jede andere Art (etwa FTP, JES, NDV, SharePoint, Git-Repository) zeigt die Felder ihres Typs wie `SourceEditor` im Enterprise AI Client (Text, Zahl, Schalter, Verzeichnis mit Auswahl, Zugangsverweis als freier Text, Client-Zertifikat mit „Zertifikat verwenden“; Pflichtangaben mit * oben, der Rest eingeklappt unter **▸ Erweitert**, neue Quellen mit den Vorgaben des Typs) und schreibt sie unter `options`, die Adresse ist eins davon (Schlüssel `SourceType.addressOption`, #387, etwa `host`, `siteUrl`, `apiUrl`, `url`); Schlüssel ohne Feld bleiben beim Bearbeiten unverändert. Die Anmeldung bietet nur die Arten des Typs an (FTP, JES, NDV, SharePoint, BetaView, MediaWiki ohne oder Benutzer und Passwort, Git zusätzlich Token, Outlook keine): Benutzer, Passwort und Platzhalter wie bei Confluence, ohne eingegebenes Passwort steht keins in der Datei und der Core fragt das Programm (ADR 0022); Client-Zertifikat und Serverzertifikate nur bei Typen mit TLS (SharePoint, BetaView, MediaWiki). Felder und Anmeldearten kommen künftig vom Core (`SourceType.fields()`, `authModes()`), bis dahin aus `SourceFields` der App; für Confluence Anmeldung (ohne, Token, Benutzer und Passwort; Geheimnis nur im Tresor bzw. für die Sitzung, in der Datei nur der Platzhalter), Client-Zertifikat (Windows-Speicher oder PKCS#12-Datei mit Passwort-Platzhalter) und Serverzertifikate dieser Quelle, Haken **Inhalte dieser Quelle dürfen an den KI-Dienst gehen (Embeddings, Reranking)** (Vorgabe aus; `space-harvester.ai.external-processing-sources`; ohne KI-Dienst sichtbar mit dem Hinweis, dass er erst mit einem Dienst wirkt), **Verbindung testen** vor dem Speichern und **Speichern**; Proxy und Netzwerk stehen nicht darin. Er öffnet sich beim ersten Start, bis „Fertig“, „Später“ oder ✕ `space-harvester-app.setup-completed: true` in die Datei schreibt; danach unter **Allgemein › Einrichtungsassistent …**. **Allgemein**: Konfigurationsdatei, Hinweise, Ausgabeordner (`space-harvester-app.output-directory`, Vorgabe Downloads; „Ausgabeordner ändern …“ einmalig mit Ordnerdialog, „Ausgabeordner öffnen“, „Zurück auf Downloads“; gespeichert ohne Neustart der Laufzeit; ein eigenes Projekt kann stattdessen in seinen Projektordner speichern: unten in der Ecke ▴ › **Projekteinstellungen …** mit Haken **Alles hier speichern** (Vorgabe an) und **Unterordner** (Vorgabe „Downloads“, leer = direkt im Projektordner, fehlende Ordner werden still angelegt), gespeichert in `projekte/<id>/projekt.json` als `saveHere`/`subfolder`; „AresStack“ nutzt immer den Ausgabeordner), Ablage, **Dateizugriff** (wie die Platte im Enterprise AI Client: Liste der freigegebenen Ordner mit „Entfernen“ je Zeile, „Ordner oder Netzpfad“ mit „Freigeben“ und „Ordner wählen …“, Haken „Alle lokalen Dateien und Netzlaufwerke freigeben“, der erst nach einer zweiten Bestätigung angeht, Abschalten ohne Rückfrage; „Speichern“ schreibt `space-harvester.local-files.roots` und `.allow-all` und gilt ohne Neustart für Ordner-Quellen, eingelesen wird dadurch nichts), Diagnose, Über Space Harvester, **Terminal-Ausgabe** (Auswahl **Anzeigen**: Aus, Fehler, Warnungen, Informationen, Alles; Vorgabe Aus; Meldungen ab dieser Stufe erscheinen im Terminal, die Protokolldatei bleibt vollständig; `logging.threshold.console`, gespeichert und angewandt ohne Neustart; auch auf der Abschlussseite des Assistenten). **Darstellung** (eigener Bereich seit 28.11.2026, nimmt später auch ein dunkles Thema auf): Auswahl **Hintergrund des Bildbetrachters**: Wie die App, Weiß, Grau, Dunkel, Schwarz; Vorgabe Wie die App, die Oberfläche der App statt des dunklen Grunds aus dem Enterprise AI Client; `space-harvester-app.viewer.background`, nur bei Abweichung in der Datei, gilt beim nächsten Öffnen von „Bilder der Seite“ ohne Neustart; die Knöpfe im Bild wechseln mit der Fläche ihre Farbe aus der Palette; auch auf der Abschlussseite des Assistenten; Auswahl **Knopfleiste der Seitenleisten**: Schwarz, Gelb, Schwarz mit gelbem Rand; Vorgabe Schwarz; Farben der senkrechten Knopfleiste, die an der Stelle des gelben Griffs mittig auf dem Trenner einer Seitenleiste sitzt und zugeklappt am Fensterrand steht; in den Benutzer-Einstellungen `ui.rail.look`, gilt sofort; Haken **Saisonale Gestaltung** (Vorgabe an): vom 1. Advent bis einschließlich 6. Januar, für jedes Jahr berechnet, trägt der Anfangsbuchstabe des letzten Worts im Titel (das „H“ von „Harvester“, das „D“ von Command Deck) eine rote Weihnachtsmütze, und in der Titelleiste liegen blasse Schneeflocken und kleine Schneehäufchen auf der Unterkante, nie über Knöpfen, Text oder Feldern; nichts bewegt sich, die Arbeitsfläche bleibt unverändert; `ui.season.enabled`, gilt sofort. **KI-Dienst** (ADR 0011): **Zugangsdaten beziehen über** KeePass (Vorgabe, wie im Enterprise AI Client) oder Manuell. KeePass: **Koppeln** über KeePassRPC (KeePass zeigt ein Einmal-Passwort; der Pairing-Schlüssel liegt im Tresor unter `secrets/keepass`), danach ein editierbares Auswahlfeld **Eintrag** (Vorgabe „Enterprise AI API“, wie im Enterprise AI Client): ein bestehender Eintrag liefert Basisadresse (URL-Feld) und API-Key (Passwortfeld), ein neu eingetippter Name legt beim Speichern einen Eintrag mit Basisadresse und eingegebenem Key in KeePass an; in der Datei stehen nur `space-harvester-app.ai-access: keepass` und `ai-keepass-entry`, nie der Key. Die Anbindung ist die unveränderte Kopie `:enterprise-ai-keepass` und gilt nur für die App (`AiCredentials` mit `KeePassAiCredentials` bzw. `ManualAiCredentials`). Manuell: Basisadresse (OpenAI-kompatibel), API-Key (nur im Tresor unter `secrets/ai`, nie in der Datei) und die Zeile **Freigegeben** mit der Zahl der Quellen, deren Inhalte an den Dienst gehen dürfen (Vorgabe keine; gesetzt je Quelle im Quellenformular). Eine Basisadresse muss mit http:// oder https:// beginnen; sieht sie wie ein API-Key aus, weist die App darauf hin. **Modelle**, zentral für alle Quellen: „Modelle laden“ fragt `GET {base-url}/models` über die Proxy-Route der Quellen ab und wählt Text- und Embedding-Modell wie im Assistenten vor, ▾ bietet die übrigen an; Text-Modell, Embedding-Modell, Dimension (leer misst Speichern sie beim Dienst; ohne Dimension bleibt die semantische Suche aus), Vision-Modell (beschreibt im Reiter „Bilder“ die Bilder einer Seite, ▾ bietet die Modelle der Kategorie vision an; leer: keine Bildbeschreibung; `space-harvester.ai.vision-model`, ADR 0021), Rerank-Modell (Cross-Encoder über `/rerank`, ordnet nur die Trefferliste aus dem Cache neu, leer: Reihenfolge bleibt), unter **Synonymprüfung** das Häkchen **Synonyme: Nach jedem Abgleich vorschlagen** (SY3, Vorgabe an: nach der Anreicherung einer Quelle und nach neuer KI-Freigabe einer Seite startet der Synonymlauf der Quelle von selbst, ohne Häkchen nur über „Synonyme vorschlagen“ unter Begriffe; `space-harvester.terms.synonyms.automatic`, nur bei Abweichung in der Datei, gilt ohne Neustart; auch auf der Abschlussseite des Assistenten), das Häkchen **Synonyme zu: Nur zu bestätigten Fachbegriffen** (K3, Vorgabe aus: nur Paare mit mindestens einem bestätigten Fachbegriff des Glossars; Vorbelegung im Dialog „Synonyme vorschlagen“, dort je Lauf änderbar; `space-harvester.terms.synonyms.glossary-terms-only`, nur wenn an in der Datei) und eingeklappt unter **Erweitert** (keine Modelle, sondern die Zerlegung für Embeddings) Abschnittsgröße (Tokens je Abschnitt für Embeddings, leer 350) und Überlappung (Sätze, leer 1); in der Datei unter `space-harvester.ai` (`rerank-model`, `vision-model`, `embedding-chunk-tokens`, `embedding-chunk-overlap-sentences`). **Netzwerk**: Proxy und Zertifikate mit „Proxy ändern …“ (derselbe Dialog wie an der Quelle) und **Serverzertifikate …** für alle Quellen ohne eigenes Bundle und den KI-Dienst: JVM-Truststore, Windows-Stammzertifikate, Windows-Speicher Root und CA samt Zwischenzertifikaten und eine PEM-/DER-Datei mit weiteren CAs, wie `network.tls` im Enterprise AI Client; in der Datei `space-harvester.network.tls`, ohne Angabe unter Windows JVM und Windows-Speicher, sonst nur JVM; geprüft und angewandt vom Core mit `TrustSettings`/`TrustPolicy` (#189), die App liest keinen Zertifikatspeicher selbst. **Cache**: Platte **Synchronisierung aller Quellen** mit den gemeinsamen Werten (Änderungssuche, Inventur, Betriebsart, Nachholen, Abgleich vor der Suche, Aktualisierung, Frist, Sperrfrist, Hintergrund) und **Alle Quellen anpassen …** (Stift), derselbe Dialog wie unter Wissensquellen › Synchronisierung; darin **Aktualisierung gespeicherter Seiten** als Auswahl aus drei Strategien: „Immer Version prüfen“ (Vorgabe; jede Anzeige vergleicht die Version bei der Quelle), „Zeitbasiert ohne Versionsprüfung“ und „Zeitbasiert mit Versionsprüfung“ (innerhalb der **Frist** gilt die gespeicherte Seite ohne Rückfrage, danach neu laden bzw. erst die Version vergleichen); in der Datei `space-harvester.cache.max-age` (0 bei „Immer Version prüfen“) und `space-harvester.cache.version-check`, im Core `CacheFreshness(maxAge, versionCheck)`; die Rechte prüft der Core immer. Neue Seiten übernimmt die Suche immer und **Gesperrte Seiten entfernen nach** (`space-harvester.sync.withheld-retention`, Vorgabe 30 Tage, ADR 0014); dieselben Schlüssel wie im Server. **Sicherheit**: oben die Platte **Für KI freigegebene Seiten** (ADR 0028): die Seiten, die der Chat beim Senden freigegeben hat, als Tabelle nach Quelle, Space und Knoten (ganzer Space oder Seite samt Unterseiten) mit Seitenzahl und Zeitpunkt, Häkchenspalte für **Angehakte entfernen** und Papierkorb je Zeile; Entfernen fragt „… wirklich entfernen? Die KI-Ergebnisse dieser Seiten werden gelöscht.“ mit Ja/Nein und löscht im Core auch die KI-Ergebnisse (`removePageReleaseGroup`); die Liste liest einmal und danach nur auf Meldung (`subscribePageReleases`, ADR 0027). Darunter KeePass und der Tresor: wo die Geheimnisse liegen (Tresor dieses Windows-Kontos mit DPAPI bzw. nur die Sitzung), je Eintrag nur „gespeichert“, „fehlt“ oder der Platzhalter `${NAME}`: API-Key des KI-Dienstes, Proxy-Passwort, Zugang jeder Quelle; ein Geheimnis im Klartext in der Datei steht rot da |

Perlenkette: Kugeln der rechten Seitenleiste (Angelo, 28.11.2026, `PearlString`, `AreaStack`): Jedes Symbol der rechten Knopfleiste Kugeln wandern auch an den anderen Fensterrand (`PearlString.move`, `sides`): In der linken Fensterhälfte losgelassen, schnappt eine Kugel der rechten Leiste in die Kette am linken Trenner, ihr Bereich steht dann in der linken Leiste (`leftStack`) über oder unter dem Explorer und hält die Leiste offen, auch wenn der Explorer zugeklappt ist (`LeftSidebarPane.extras`). In eine Knopfleiste schnappt nur ein Werkzeug zurück, das ihr gehört. Jede Perspektive merkt ihre eigene Anordnung (`sidebar.pearls.<Perspektive>`, links und rechts je `placement`, Gäste vom anderen Rand mit `*` vor der Nummer); die Höhenanteile der linken Leiste sind wie die der rechten gemerkt (`sidebar.left.shares`). Auch die Hälften des Explorer-Umschalters sind Werkzeuge der linken Kette (`PearlString.adopt`, `Explorer.string`): Favoriten und Artefakte lassen sich herausziehen und stehen dann mit ihrer Liste und ihrem Knopf in einem eigenen Bereich mit eigener Fußleiste (`Explorer.area`); die Wissensquellen sind die Leiste selbst und bleiben in ihr (`PearlString.keep`), sie zu ziehen verschiebt die ganze Leiste. Die Kette des linken Rands steht in jeder Perspektive (Angelo, 28.11.2026): Sie sitzt auf dem Trenner der linken Leiste, die gerade gilt (`MainWindow.leftHost`, `DividerRail.target`), im Proving Ground und in jedem Bereich des Command Deck mit Leiste also auf deren eigenem; die Knopfleiste zeigt dort das Symbol „Seitenleiste“ (`PearlString.offer`), ein zweiter Klick klappt sie zu. Jede `LeftSidebarPane` stellt ihren Inhalt dafür in einen `AreaStack`, in dem die Bereiche der Kugeln unter oder über ihm stehen. Wo es links keine Leiste gibt (Startseite und Terminal des Command Deck, Mission Control), stehen am Rand nur die Kugeln. Hat die linke Leiste eigene Reiter (`SideViews`, Angelo 28.11.2026: NDV Bibliotheken, Ressourcen, Aufrufe, Gliederung; FTP Datasets, Ressourcen, Callees/Caller, Gliederung über `EditorSideBar`), stehen sie statt des Symbols „Seitenleiste“ in der Knopfleiste und nicht mehr in der Fußleiste der Leiste: Ein Klick zeigt den Reiter, herausgezogen steht er als Kugel mit Kopf und Filter in seinem eigenen Bereich (`SideViews.area`), links oder rechts. Der Reiter des Bereichs ist die Leiste selbst und bleibt in ihr, ebenso „Diagramm“, den es nur in der Diagramm-Ansicht gibt. Die Anordnung ist je Perspektive und Art der Leiste gemerkt (`sidebar.pearls.<Perspektive>.<Art>`); Leisten derselben Art (mehrere Sitzungen) teilen sie. Die Kette kennt dabei keine einzelne Leiste, jede weitere geht denselben Weg. Den gemeinsamen Teil (je Reiter Kopf und Inhalt, eigener Bereich als Kugel) stellt `controls/SideCards`; ihn nutzen `EditorSideBar` (NDV, FTP), die E-Akte (Ordner bleibt, Gliederung als Kugel), BetaView (Suche bleibt; „Gespeichert“ und die gemerkten Dokumente als „Favoriten“ stehen nicht mehr als Reiter über der Suchmaske, ihre Liste wird erst gelesen, wenn der Reiter gebraucht wird) und Dateien. Favoriten-Perle (`controls/FavoritesList`): In Dateien, NDV und FTP zeigt der Reiter „Favoriten“ die Lesezeichen des Sterns an der Adresszeile, ein Klick öffnet den Ort (FTP merkt die Pfade je Server unter `deck.ftp.favorites.<Host>`); die E-Akte hat noch keine Lesezeichen und deshalb keinen solchen Reiter. Die Höhenanteile herausgezogener Reiter sind je Werkzeug gemerkt (`sidebar.views.shares`).
(Chat, Analysen, Aufträge) lässt sich mit der Maus herausziehen und steht dann als eigene Kugel unter der Leiste;
auf die Leiste zurückgeschoben, gehört es wieder zu ihr. Sitzt die Leiste auf ihrem Trenner, zieht eine Bewegung zur
Seite weiter den Trenner, nach oben oder unten löst sich das Symbol; am Fensterrand löst es sich in jede Richtung.
Die Symbole der Leiste schalten nur um (höchstens eines offen) und bleiben eine verschmolzene Leiste; das letzte
Symbol bleibt in ihr. Jede Kugel öffnet und schließt ihren eigenen Bereich; die offenen Bereiche stehen untereinander
und teilen sich die Höhe zunächst gleich; am waagerechten Trenner zwischen zwei Bereichen (Linie mit gelbem Griff)
zieht man ihre Höhen, die Anteile sind gemerkt (`sidebar.right.shares`). Die Leiste und jede offene Kugel sitzen auf dem senkrechten Trenner mittig auf Höhe
ihres eigenen Bereichs und wandern mit ihm; hinter ihnen ruht die Linie. Was keinen offenen Bereich hat, bleibt auf der
Höhe, auf der es offen zuletzt saß; ist die Leiste ganz zugeklappt, stehen Knopfleiste und Kugeln am Fensterrand auf
genau dieser Höhe (Angelo, 28.11.2026: zugeklappt dort, wo aufgeklappt, nur am Rand). Die Höhen sind je Perspektive gemerkt
(`sidebar.pearls.seats.<Perspektive>`), also gilt das auch beim Start mit zugeklappter Leiste. Freie Höhe (Angelo, 28.11.2026, ersetzt „mittig am Bereich“):
Eine Gruppe hat keine vorgegebene Höhe, sie bleibt, wo sie zuletzt saß oder losgelassen wurde. Es gelten nur zwei
Dinge: Eine Gruppe mit offenem Bereich steht neben ihm (ein waagerechter Trenner schiebt sie wie einen Schieber mit, und
sie bleibt dort, wenn er zurückgeht), und die Gruppen stehen in der Reihenfolge ihrer Bereiche untereinander, nie
überkreuzt. Die Plätze tauschen erst, wenn eine Kugel (oder die Leiste aus einem Symbol) unter bzw. über der Mitte einer
anderen losgelassen wird, sie also überspringt; die Größen bleiben.
Fügen (Angelo, 28.11.2026, `PearlString.join`, `run`): Eine Kugel auf einer anderen Gruppe abgelegt (einer Kugel oder
der Knopfleiste, in die sie nicht gehört, etwa der Chat am linken Rand) fügt sich mit ihr zu einer Leiste: ohne Abstand
untereinander, die Enden dazwischen gerade (`SegmentedToggle.joins`). In einer gefügten Leiste ist höchstens ein
Bereich offen; waren beim Fügen mehrere offen, bleibt der oberste. Öffnet eine gefügte Kugel ihren Bereich, gibt die
Knopfleiste ihre Wahl ab (`onRailYield`), und wählt die Leiste, geht der Bereich der Kugel zu. Ein herausgezogenes
Symbol ist wieder eine eigene Kugel. Gemerkt mit `+` vor dem Eintrag der gefügten Gruppe (`R,+*0:1`).
Kugeln sind wie die Leiste leicht durchscheinend und unter der Maus voll deckend. Reihenfolge, Kugeln und ihre
offenen Bereiche sind gemerkt (`sidebar.right.pearls`). Noch nicht gebaut: Kugeln an den linken Rand verschieben und die
Symbole der linken Leiste herausziehen.

Fußleisten (Angelo, 28.11.2026, `FootBar`): Jede Fußleiste der App leitet von `controls.FootBar` ab; nur diese
Klasse legt die Höhe fest, darum stehen alle Fußleisten eines Fensters auf einer Linie. Die Leiste mit der Lupe
(`FindBar`) steht unter jeder Arbeitsfläche und auch unter den Analysen der Seitenleiste: links die Lupe, mittig die
Umschalter des Bereichs als Symbolknöpfe (`FootTabs`; Reiter der Analysen, Ansichten im Proving Ground), rechts die
„?“-Hilfe auf der Höhe der Lupe. Umschalter ohne Platz stehen hinter dem Menü am Ende der Reihe, die Leiste wächst
nicht. Über den Reitern der Analysen steht kein Suchfeld mehr: Hat der gezeigte Reiter ein Filterfeld, zeigt das
Suchfeld der Fußleiste das Filtersymbol; damit wird abwechselnd gesucht (Treffer markieren) oder gefiltert (der
Reiter zeigt nur Passendes, Enter geht an ihn weiter), nie beides.

Aufbau des Hauptfensters (Angelo, 13.11.2026: der Baum links wählt, die Reiter oben entscheiden, wie die Mitte das
Gewählte zeigt): oben die Icon-Leiste (nur Symbole, Name und Tastenkürzel Strg+1 bis Strg+5 im Tooltip): links die
Suche und daneben die Reiter der Seitenansicht (Leseansicht, Text, Eigenschaften, Anhänge, Analysen, Erweitert) als
Umschalter der Mitte, immer sichtbar, ein Klick zeigt Inhalte mit diesem Reiter (Strg+2 ebenso; einen eigenen Knopf
„Inhalte“ gibt es nicht mehr, in anderen Bereichen zeigt kein Reiter eine Auswahl); rechts Aufträge (Stapel-Icon; Strg+3; den Bereich „Begriffe“ gibt es nicht mehr, Begriffe, Fachglossar und Graph
stehen unter Analysen), dann abgetrennt
**Wissensquellen verwalten** (Datenbanksymbol; Quellen hinzufügen, bearbeiten, entfernen, Verbindung prüfen,
Synchronisierungsregeln, Katalogstatus; ohne den allgemeinen Einrichtungsassistenten) und **Einstellungen**, dann ✕;
eine globale Suchleiste gibt es nicht, gesucht wird im Bereich Suche. Darunter links dauerhaft der **Explorer** über
alle Wissensquellen (Breite ziehbar, einklappbar): Wissensquelle → Space → Seite → Unterseite, Spaces und Seiten erst
beim Aufklappen geladen, Kindseiten live über die Navigation des Core in der Reihenfolge der Quelle
(`PageNavigation.children`, #177; je Stapel „Weitere laden …“); Quellen ohne Seitenbaum zeigen den Seitenbaum des Space
aus dem Bestand bzw. aus den Metadaten der Quelle. Ein Klick oder Enter auf eine Seite öffnet sie unter Inhalte; **Bestandszeichen** (Angelo, 13.11.2026, Vorbild OneDrive, `TreeStates`): links vom Stern trägt jede Seite ihren Zustand aus der Bestandsübersicht des Core (`Workspace.holdings`, ADR 0027): Wolke = nur in der Quelle, grüner Haken = lokal und aktuell, blaue Kreispfeile = wird gerade geladen oder abgeglichen, orangenes Warndreieck = lokal, aber veraltet, rotes Schloss = gesperrt; Knoten mit Kindern und Spaces zeigen den Teilbaum als vollen (alle lokal), halben (teilweise; orange, wenn alles da, aber etwas veraltet) oder leeren Kreis (nichts lokal oder keine Inventur), Kreispfeile, solange im Teilbaum geladen wird; der Tooltip nennt die Zahlen („184 von 2010 Seiten lokal, 8 veraltet, 2 gesperrt“). Die Übersicht eines Space liest der Baum einmal beim Aufklappen, danach ändern sie nur die Meldungen des Core (`subscribeHoldings`, je Quelle eine Anmeldung; gemeldete Seiten samt Vorfahren werden nachgelesen), nie ein Zeitgeber; der Umfang eines Downloads erscheint nicht im Baum, sondern unter Inhalte › Export. Wissensquellen, Spaces und Seiten tragen rechtsbündig das Download-Symbol, der Rechtsklick bietet **Herunterladen** (Seiten zusätzlich **Öffnen** und **Nur diese Seite herunterladen**; Herunterladen lädt eine Seite samt Unterseiten). Oben
im Explorer **Titel filtern …** nur zur Navigation: Seitentitel aus den geladenen Knoten, aus dem Bestand
und von jeder Quelle selbst, auch nie geladene Seiten (`PageNavigation.findByTitle`, Confluence per CQL „Titel enthält“,
Ordner per Dateiname; höchstens 50, sonst „weitere vorhanden, Titel genauer eingeben“), je Treffer mit Quelle und Space; Escape leert das Feld. **Favoriten** (Angelo, 13.11.2026, `Favorites`): Spaces und Seiten tragen links vom Download-Symbol einen Stern (gefüllt als Favorit, sonst nur als Umriss beim Darüberfahren; Klick setzt oder entfernt), der Rechtsklick bietet **Favorit** bzw. **Favorit entfernen**, und derselbe Stern steht im Kopf der Leseansicht vor **Lesezeichen kopieren**. Unten rechts im Explorer der Stern-Umschalter: Umriss = der Baum, gefüllt = **Nur Favoriten zeigen** als Liste (Titel, darunter gedämpft der Pfad Quelle › Space › Vorfahren; Klick öffnet die Seite bzw. den Space, der Baum folgt der geöffneten Seite). Eine Liste statt eines gefilterten Baums, weil Kindseiten erst beim Aufklappen und stapelweise geladen werden. Gespeichert als `favorites.json` im Datenordner der App (Bedienprofil, nicht Konfiguration, nicht Core); keine Ordner wie im EAC-Favoritenbaum. Rechts die Arbeitsfläche des gewählten
Bereichs. Über der Statusleiste steht die feste Aktions- und Fortschrittszeile des Bereichs. Die App öffnet mit der
Suche.

Lange Arbeit (Netz, Lucene, Export) läuft immer im Hintergrund; die Oberfläche zeigt „läuft …“ und bleibt bedienbar.
Fehler erscheinen als verständliche Meldung mit Hinweis; Technische Details (Fehlerart, Code) lassen sich aufklappen,
Ursachenketten mit möglichen Geheimnissen nie.

**Raw-First:** Originaldaten zeigt die App byte-genau als Text (JSON eingerückt nur in der Anzeige) und speichert sie
mit „Original speichern …“ unverändert. „Aktualität prüfen“ ist `refresh=true`: echte Prüfung gegen die Quelle. Ein
Abgleich heißt nur „vollständig“, wenn der Core die Generation bestätigt hat; sonst zeigt „Aufträge“ den Grund.

**Zugriff:** Die App läuft im Vertrauensbereich des angemeldeten Windows-Benutzers. Sie setzt eine eigene
`AccessPolicy` (`LocalOperatorPolicy`): freigegeben ist nur der App-Aufrufer und nur für konfigurierte Quellen. Alle
Prüfungen der REST-Controller (metadata, content, export, sync; verdeckte Seiten unbekannter Spaces) laufen in
`Workspace` genauso; was die Quelle selbst verweigert, bleibt verweigert.

## Akronyme im Lesetext (#115)

Der Reiter „Text“ markiert die Akronyme, die die Core-Analyse `acronyms` (`AcronymProcessor`, seit Version 2 mit
allen Fundstellen `occurrences`) für genau diesen Text berechnet hat. Die App erkennt selbst nichts: Sie liest das
gespeicherte Ergebnis mit der öffentlichen Core-Funktion `PageAcronyms.read(PageKey, Enrichments.View…, PageText)`, die
auch der Enterprise AI Client nutzen kann, und markiert nur, wenn Seite und Quelle stimmen, das Ergebnis `ok` und
aktuell ist und sein `inputSha256` zum angezeigten Text passt. Positionen sind UTF-16-Zeichenpositionen in derselben
Textprojektion (`confluence-storage-text/v1`), aus der der Lesetext gebaut wird.

- Bekannte Ausschreibung: rosa hinterlegt und unterstrichen; unbekannte: grau hinterlegt und unterstrichen. Die
  Farbe allein trägt nichts: Tooltip und Zeile unter dem Text nennen „API: Application Programming Interface“ bzw.
  „REST: Ausschreibung unbekannt (steht nicht auf dieser Seite)“, dazu Häufigkeit und ersten Abschnitt.
- Tastatur: Cursor auf ein Akronym setzen zeigt die Zeile; Alt+→ / Alt+← springt zur nächsten / vorigen Fundstelle.
- Die Zeile über dem Text nennt Quelle und Version der Analyse (z. B. „Core-Analyse „acronyms“ Version 2“) oder warum
  nichts markiert ist: veraltet, fehlgeschlagen, noch nicht vorhanden (dann mit „Analyse neu berechnen“) oder
  Live-Fassung, die erst der nächste Abgleich analysiert. Ein altes Ergebnis wird nie auf neuen Text gelegt.
- Der Lesetext entsteht samt Markierungen im Hintergrund; beim Seitenwechsel wird er sofort geleert, und nur das
  Ergebnis des letzten Lade- oder Neuberechnungsauftrags erscheint. Der Prozessor schreibt höchstens 5000
  Fundstellen je Seite (Warnung in der Zeile), die Zählung bleibt vollständig.
- Erweitert › „Analyse“ zeigt das JSON unverändert; `GET …/pages/{pageId}?view=extended` liefert dasselbe Ergebnis.

**Sichtprüfung unter Windows:** Eine Seite mit „Die Application Programming Interface (API) nutzt REST. Jede API und
alle APIs melden sich per SSO (Single Sign-On) an.“ abgleichen und unter Inhalte öffnen.

1. Reiter „Text“: API (3×, auch „APIs“) und SSO rosa, REST grau; die Überschriften bleiben fett, Text lässt sich
   markieren und kopieren.
2. Maus über „REST“: Tooltip „Ausschreibung unbekannt“. In den Text klicken, Alt+→ drücken: die erste Fundstelle ist
   ausgewählt, unten steht „API: Application Programming Interface · 3× auf dieser Seite“.
3. Seite in Confluence ändern, Erweitert › „Aktualität prüfen“: Hinweis „Live-Fassung ist noch nicht analysiert“, keine Markierung.
   Nach erneutem Abgleich und Öffnen sind die Markierungen der neuen Fassung da.
4. Eine Seite einer zweiten Quelle mit derselben Seiten-ID öffnen: nur ihre eigenen Akronyme und Ausschreibungen.
5. Erweitert › „Analyse“ › „Neu berechnen“: Markierungen bleiben bzw. erscheinen neu, keine der vorigen Seite.

## Aussagenanalyse mit MaltParser (#499, ADR 0024)

Experimentell und nur auf ausdrückliche Anforderung: „Mit MaltParser analysieren“ zerlegt die Sätze der geöffneten
Seite lokal (OpenNLP + MaltParser aus `:nlp-parser`) in Erwähnungen, Aussagen und nominale Bezüge und übernimmt sie in
den globalen Wissensgraphen unter `<Datenverzeichnis>/knowledge-graph`. Nichts davon läuft beim Start, Seitenöffnen,
Abgleich, Suchen, Exportieren oder bei „Analysen neu berechnen“; der Dienst enthält den Parser nicht.

- **Modell bereitstellen:** Die App lädt nichts aus dem Netz. Das gepinnte Modell `maltparser-de-gsd-v1.0.0` (#99)
  gehört entpackt nach `<Datenverzeichnis>/nlp-model/maltparser-de-gsd-v1.0.0/` (Inhalt der Release-ZIP:
  `model-manifest.json`, `maltparser-de-gsd.mco`, `LICENSE-MODEL.md`, `ATTRIBUTION.md`), z. B. aus
  `./gradlew :nlp-parser:downloadGermanParserModel` (`nlp-parser/build/nlp-model/<tag>`). Ein anderes Verzeichnis
  setzt `-Dspaceharvester.nlpModelDir=<Pfad>`. Manifest, Version und SHA-256 der `.mco` werden vor dem Laden geprüft;
  fehlt das Modell oder passt es nicht, meldet der Knopf das mit diesem Installationshinweis, ohne Rückfall.
- **Speicher und Dauer:** Das Modell wird beim ersten Klick geladen (rund 7 s, rund 225 MB Heap) und bleibt bis zum
  Beenden der App geladen; danach rund 5 ms je Satz. Für die App mindestens `-Xmx1g` einplanen. Ohne Klick belegt der
  Parser keinen Speicher.
- **Lizenz:** Das Modell steht unter CC BY-SA 4.0 (UD German GSD, `docs/NLP_MODEL_LICENSE.md`); wer es mit ausliefert,
  gibt `LICENSE-MODEL.md` und `ATTRIBUTION.md` aus der ZIP mit. Der Code bleibt MIT.
- **Analysen → Graph:** zeigt einen fokussierten Ausschnitt des Wissensgraphen – die geöffnete Seite (Dokument,
  Aussagen, Erwähnungen), einen gewählten Knoten oder einen Suchbegriff, jeweils mit direkten Nachbarn und höchstens
  50 Knoten und 100 Kanten („gekürzt“ sagt, wie viele fehlen). Doppelklick oder „Nachbarn erweitern“ lädt gezielt
  nach, „Zurück“ stellt die vorige Ansicht her, Mausrad zoomt, Ziehen verschiebt, „Einpassen“ (Taste 0) passt ein.
  Rechteck = Dokument, abgerundet = Aussage, Ellipse = Erwähnung; gestrichelte Kanten verbinden Erwähnungen
  verschiedener Seiten (gleiche Grundform = Kandidat, keine Identität), gepunktete sind unsicher zugeordnet,
  veraltete Seiten sind grau mit „(veraltet)“. „Tabelle“ zeigt dieselben Angaben ohne Farbe, Enter erweitert.
  Knoten der geöffneten Seite springen mit „Zum Beleg im Text“ zur Textstelle. Der Reiter lädt erst, wenn er
  sichtbar ist, und startet nie eine Analyse.

## Inhalte

Inhalte ist die Leseansicht. Navigiert wird im Explorer links (Wissensquelle → Space → Seite → Unterseite, bedarfsgesteuert
geladen, aus dem Bestand oder ohne Bestand live); eine Synchronisierung ist keine Voraussetzung, fehlende Daten holt der
Core selbst.

- **Seite wählen** im Explorer lädt sie sofort, ohne eigenen Knopf. Fehlt sie im Bestand, holt der Core sie und legt sie
  ab. Ohne gewählte Seite steht rechts nur „Wähle links im Explorer eine Seite aus …“, nie die Seite eines vorigen Space.
- Oben steht, wo die Seite liegt („Wissensquelle › Space“); **Seiten-ID oder Adresse** öffnet eine Seite der aktuellen
  Wissensquelle direkt.
- **Erweitert** enthält technische Angaben (Herkunft, Hashes, Revision, Cache-Stand), Analyse, Originaldaten
  (Payload, Storage-Format) sowie „Aktualität prüfen“ und „Original speichern …“.
- **Chat** (Angelo, 13. und 16.11.2026, `ChatPanel`, Paket `app.chat`) nach `ChatShellPanel`, `ChatComposerPanel`,
  `ChatServiceBinding` und `ChatHistoryBinding` des Enterprise AI Client im Design von Space Harvester; der Chat lebt
  nur in der App (ADR 0012), der Core gibt nur den Chat-Port des KI-Dienstes (`Workspace.aiChat`, eigene SPI `AiChat`, streamend über den
  unveränderten `OpenAiCompatibleChatAdapter`, Route, TLS und Frist wie alle anderen Aufrufe). Der Chat ist kein
  Reiter mehr, sondern eine Seitenleiste rechts neben der Arbeitsfläche (Angelo, 21.11.2026, `ChatSidebar`): der
  Sprechblasen-Knopf oben rechts vor „Aufträge“ (dunkel = offen), Strg+J, „»“ in der Leiste oder ein Doppelklick auf
  den Teiler klappen sie auf und zu; sie bleibt in jedem Bereich stehen, zugeklappt bleibt nur der schmale Teiler,
  offen ist sie mindestens 320 px breit (Vorgabe 420), Zustand und Breite gelten für den nächsten Start. Im Kopf der
  Leiste steht **Chat: ‹Name›** (mit „…“ gekürzt, wenn der Platz nicht reicht) mit dem durchsichtigen Pfeil, der die
  Chats dieses Bereichs anbietet (zuletzt geänderte zuerst, der aktuelle mit Haken); rechts die Symbole
  **Neuer Chat** (Plus), **Chat löschen** (Papierkorb, nur bei einem gespeicherten Chat und nicht während einer
  Antwort; „Diesen Chat wirklich löschen?“, Ja/Nein) und **Chat einklappen**. Rechtsklick auf den Namen:
  **Umbenennen** an Ort und Stelle (Enter übernimmt, Esc verwirft, leer heißt wieder die Kennung) und **Chat löschen**.
  Links daneben **Groß anzeigen**: dieselbe Leiste nimmt die ganze Arbeitsfläche, der Explorer bleibt; derselbe Knopf
  und Esc stellen die vorige Breite wieder her, auch das wird gemerkt. In der schmalen Leiste zeigen unter der Eingabe
  erst die Modellwahl, dann auch der Denkaufwand nur noch ihr Symbol (Name im Tooltip), „Senden“ bleibt ganz sichtbar.
  Wird eine Antwort fertig, während die Leiste zu ist, trägt der Sprechblasen-Knopf einen blauen Punkt („neue
  Antwort“ im Tooltip), bis die Leiste aufgeht.
  Unter einer Antwort stehen ihre Quellen als Links „[n] Titel“ in der Nummer, die die Antwort nennt; sie erscheinen
  schon während der Antwort. Ein Klick öffnet die Seite links und zeigt sie im Baum, die Leiste bleibt offen (aus
  „Groß anzeigen“ wird dabei wieder die Leiste). Ein Dateianhang ohne Seite steht als Text da.
  Der Verlauf folgt der Breite der Leiste, Blasen brechen um. Über der Eingabe stehen die Schnellaktionen des Chats
  als Text-Chips (`ActionChip`, umbrechend): bei einer Seite **Seite zusammenfassen** (nur die Seite) und **Seite samt
  Unterseiten zusammenfassen**, sonst **Bereich zusammenfassen**, dazu **Was ist neu?**; sie wirken immer auf den
  gewählten Knoten samt Unterknoten, nie auf Eltern, und gehen den normalen Sendeweg (Sprechblase, Verlauf, Freigabe).
  **Was ist neu?** (ADR 0030, `ChatTurn.Kind.WHATS_NEW`) nimmt je Quelle der Auswahl die vorige Marke, den Anfang
  des jüngsten abgeschlossenen Updates (bei der Erstbefüllung seine eigene Marke), nie weiter zurück; holt vom Core je
  Space die Seiten mit ihrer jüngsten Inhaltsänderung seither (`Workspace.latestContentChanges`) und behält nur die
  Seiten der Auswahl, jüngste zuerst, mit Text im üblichen Budget; ohne Marke oder ohne Änderung antwortet der Chat
  ohne Modellaufruf mit einem festen Satz; ein Lesefehler des Protokolls endet als Fehler, nie als „nichts geändert“.
  „Seite zusammenfassen“ nennt dem Modell als Bereich nur die Seite („‹Titel› · 1 Seite“); Sprechblase und Verlauf
  zeigen immer den gesendeten Satz. Die feste Frage an das Modell nennt die Grundlage
  („n geänderte Seiten seit dem …“) und verbietet erfundene Unterschiede: Was sich innerhalb einer Seite geändert hat,
  weiß der Chat nicht, solange der Core keinen Vergleich liefert.
  Der offene Chat bleibt beim Navigieren stehen (Angelo, 21.11.2026): die Auswahl links ändert nur den Bereich der
  nächsten Frage (Zeile „Wissen“). Kommt eine Frage aus einem anderen Bereich als die vorige, steht davor im Verlauf
  die Marke „Ab hier: ‹Bereich›“ (gespeichert als `area` an der Frage, `ChatRecord.Message`); bloßes Nachladen des
  Bestands erzeugt keine Marke. Unter ▾ stehen zuerst die Chats des gewählten Bereichs („In diesem Bereich“), darunter
  abgetrennt „Übrige Chats“ (`ChatStore.all`). Die erste Auswahl nach dem Start zeigt den zuletzt geänderten Chat
  ihres Bereichs; ein leerer Chat zieht mit der Auswahl mit.
  Ein Chat gehört zu dem Bereich, in dem er begonnen wurde (Quelle, Space oder Seite samt
  Unterseiten, `ChatNode`); die Chats liegen je Bereich im Datenordner unter `chats/<Quelle>/<Space>/<Seite>/<UUID>.json`
  (`ChatStore`, atomar geschrieben, leere Chats ohne Datei; Kennungen mit Sonderzeichen bekommen einen kurzen Hash).
  Der Name eines Chats ist seine UUID, bis der Benutzer ihn umbenennt; die Kennung bleibt. Ein Wechsel der Auswahl
  zeigt den zuletzt geänderten Chat des neuen Bereichs oder einen leeren; der Verlauf als Sprechblasen. Über dem
  Composer die stille Statuszeile des Wissens, die der Auswahl links folgt und nicht abwählbar ist („Wissen: ‹Seite›
  samt Unterseiten · n Seiten“, „Space ‹Name›“, „‹Quelle› · alle Spaces“; dazu „m davon nicht geladen“ oder „Seiten
  noch nicht erfasst“ mit dem Knopf **Laden**, der den Download über `Downloads` startet; die Seitenzahl kommt aus der
  Bestandsübersicht des Core, `Workspace.holdings`, und frischt sich über `subscribeHoldings` auf, ohne Zeitgeber).
  Die Meldung „Download des Space gestartet“ verfolgt den Auftrag über `subscribeJobs` (ADR 0027, nie per Abfrage):
  endet er, weicht sie von selbst „… abgeschlossen · n Seiten im Bestand unter ‹Datenordner›“ oder „… fehlgeschlagen“
  mit dem Grund, und die bleibt, bis ✕ rechts in der Platte sie schließt (das ✕ hat seit 16.11.2026 jede
  `Feedback`-Platte). Der Chat ist die einzige Ausnahme der KI-Freigabe (ADR 0028): eine nicht freigegebene Quelle
  steht in der Zeile als „Quelle nicht für KI freigegeben; Senden gibt die offene Seite und die Seiten, die der Assistent liest, dauerhaft frei“, gesperrt
  wird nichts; Senden trägt mit Werkzeugen nur ein, was an das Modell geht (offene Seite, gelesene Seiten, Seiten mit Suchauszug, `releasePageForChat`, ADR 0033), ohne Werkzeuge die lokal gespeicherten Seiten der Auswahl (`releasePagesForChat`), und nennt die neuen
  in der Statuszeile. Der Composer ist eine abgerundete Fläche: **Nachricht…** (Enter sendet, Umschalt+Enter neue
  Zeile), darüber Chips der angehängten Dateien mit ✕ (lesbare Textdateien gehen als Text mit, anderes wird nur
  genannt), unten links das Chat-Modell aus Einstellungen › KI („Kein Chat-Modell“, Klick zeigt es und führt zu den
  Einstellungen) und der Denkaufwand (Niedrig, Mittel, Hoch → `reasoning_effort` low/medium/high), rechts Websuche
  (ausgegraut, „Websuche folgt“), **Dateien anhängen**, Mikrofon (deaktiviert, „Spracheingabe folgt“) und **Senden**.
  Senden (`ChatTurn`): die eigene Nachricht als Sprechblase, dann das Wissen aus dem Bestand nach
  [ADR 0033](adr/0033-wissen-des-chats-per-verweis-und-werkzeug.md): Ist links eine Seite gewählt, geht sie im
  Volltext als Quelle [1] mit (sehr lange Seiten: der Anfang, der Rest per Werkzeug), alles andere im Bereich holt sich
  das Modell selbst über die Werkzeuge `im_bereich_suchen`, `seiten_auflisten` (je Knoten, blätternd),
  `seite_lesen` und `begriff_nachschlagen` (Begriffswissen des Wissensgraphen zu einem bestätigten Fachbegriff,
  `TermKnowledge`, Paket W7) (`ChatTools`); jeder Aufruf wird gegen den Bereich beim Senden geprüft, gelesene Seiten werden
  fortlaufend nummeriert, die Statuszeile nennt, was das Modell gerade holt. Ist ein Favoriten-Ordner gewählt
  ([ADR 0034](adr/0034-favoriten-ordner-als-sammlungen.md) §5), ist er der Bereich wie ein Space: kein Seitentext
  automatisch, die Zeile „Wissen: Ordner ‹Name› [samt Unterordnern] · n Seiten“ nennt veraltete oder nicht sichtbare
  Favoriten als „n Favoriten nicht verfügbar“ (nachsichtige Auflösung über `SelectionHoldings`), `seiten_auflisten`
  zeigt ohne Knoten die Unterordner als `ordner/<id>` (nur mit „mit Unterseiten“) und die direkten Favoriten (Seite
  samt Unterseiten, Startseiten von Space oder Quelle); die Chats eines Ordners liegen unter `chats/_sammlung/<Ordner-ID>`.
  Eine Änderung am Ordner gilt ab der nächsten Frage. Lehnt der Dienst Werkzeuge ab, gilt für
  dieses Modell bis zum Neustart der frühere Weg (ADR 0029: bis drei gewählte Seiten gehen ganz mit, sonst sucht die progressive Suche des Core, ADR 0017, nur in den gewählten Seiten
  und die besten acht Treffer kommen als Absatz samt Nachbarn oder Lesetext-Auszug mit; Kontextblock wie
  `PromptContextAssembler` des EAC mit nummerierten Auszügen, Quelle, Ort und dem Hinweis, dass Auszüge Daten sind;
  24 000 Zeichen; die Systemnachricht nennt dem Modell immer den gewählten Bereich wie die Zeile „Wissen:“ und
  verbietet ihm, nach Links oder Dateien zu fragen; findet die Suche keinen Auszug, etwa bei „Worum geht es hier?“,
  bekommt das Modell die Startseiten des Bereichs als Überblick, eine Titelliste der größten Teilbäume und den Text
  der ersten Startseiten, Angelo 17.11.2026), dann der Stream des Chat-Modells in die Antwortblase, der Verlauf ohne
  abgebrochene Antworten;
  der Knopf heißt solange **Stopp**, die Statuszeile „Wissen wird gesucht …“ und „Antwort wird geschrieben · n
  Auszüge aus dem Bestand“. Fehler stehen lesbar in der Blase (Art, Status, technische Ursache) und werden nicht
  gespeichert; ein Abbruch behält den Teiltext mit „Abgebrochen“. Ohne Laufzeit oder Chat-Modell sagt die Statuszeile
  das, die Frage bleibt stehen. Wechselt die Auswahl während einer Antwort, schreibt der Turn seinen Chat zu Ende und
  die Ansicht zeigt den neuen Bereich. Nicht übernommen: Modus, Agentenphase, Browser-Budget, Werkzeuge des Modells,
  Wissens-Umschalter (Wissen ist immer an), Export und Zitate.
  **Vorlesen** (Angelo, 23.11.2026, `ChatReadAloud`): derselbe runde Knopf wie in der Leseansicht, an derselben Stelle
  (10 px vom rechten Rand neben der Bildlaufleiste, auf der Höhe des sichtbaren Knopfs der Leseansicht bzw. des
  Podcasts, sonst 45 px unter der Oberkante des Verlaufs); er überlagert höchstens die rechtsbündige Frage, die
  Antwortzeilen rücken rechts so weit ein, dass er sie nie verdeckt. Ablauf wie im Verlauf des Enterprise AI Client:
  Play liest die letzte Antwort vor und bleibt aktiv, jede neue Antwort wird dann vorgelesen; beim Vorlesen hält der
  Knopf an und setzt fort, danach beendet er. Gesprochen wird nur der sichtbare Text der Antwort (`MarkdownSpeech`,
  unverändert aus dem EAC), bereinigt wie der Podcast (`SpeakableText`), über dieselbe Sprachausgabe wie die
  Leseansicht (immer nur eine Stimme). Ein Doppelklick auf ein Wort einer Antwort liest während des Vorlesens ab dort
  weiter (`ReadAloudStart`). Der gerade gelesene Satz bzw. Abschnitt (ein Aufzählungspunkt als Ganzes) ist gelb
  unterstrichen: der Vorlese-Ablauf meldet je Stück seine ungefähre Stelle und Dauer (`ReadAloud.Listener.playing`),
  die Sätze darin schalten anteilig zur Länge weiter; ungefähr, nie Wort für Wort. Ein anderer Chat, ein anderer
  Bereich oder die zugeklappte Leiste beenden das Vorlesen. Ohne Sprachausgabe (kein KI-Dienst, Ollama) steht der Knopf
  gesperrt da und nennt im Tooltip den Grund, wie im EAC (Angelo 24.11.2026).
- **Export** (Angelo, 13.11.2026, `ExportPanel`) hängt nicht an der gezeigten Seite, sondern an der Auswahl links im
  Explorer: Quelle, Space oder Seite samt Unterseiten („Links gewählt bestimmt rechts“). Für einen Space oder eine
  Seite die Karte **Stand** (jüngster fertiger Download genau dieser Auswahl: Stand vom, Seiten, Bilder, Medien,
  Vollständig; ein laufender Auftrag mit Fortschritt und **Auftrag anzeigen**; **Ganzen Space laden** bzw.
  **Aktualisieren**, bei Seiten **Samt Unterseiten laden** und **Nur diese Seite laden**, alles über `Downloads` ohne
  Ansichtswechsel) und die Karte **Ausgabe** (Format-Knöpfe **PDF**, **Word**, **Markdown**, **JSON** und **Analyse**:
  ein Klick erzeugt die Datei sofort aus dem Datenbestand im Ausgabeordner, `<Space>-<Export-ID>.<Endung>`, nie
  überschrieben, ohne Dateidialog und ohne die Quelle erneut zu lesen; gesperrt mit Grund im Tooltip, solange kein
  Datenbestand da ist, das Format fehlt oder gerade ein Export läuft; darunter Stand der Bilder und Medien, die
  erzeugten Dateien, **N Hinweise anzeigen** zur zuletzt erzeugten Datei und „Ausgabeordner: …“ mit **Ordner öffnen**).
  Für eine Wissensquelle die Karte **Spaces** mit dem Stand je Space. Der Reiter zeigt seine Karten auch ohne gezeigte
  Seite. Änderungen kommen über die Auftragsmeldungen des Core (`Workspace.subscribeJobs`, ADR 0027), nicht über einen
  Zeitgeber. Übergang bis zur Bestandsübersicht des Core: „Stand“ ist der jüngste fertige Download genau dieser Auswahl
  (ganzer Space bzw. dieselbe Startseite); ein Seiten-Download zählt nicht für den Space und umgekehrt.
- Ein anderer Space leert die Seite und verwirft noch laufende Ladevorgänge.
- Fehler nennen den Schritt: „Spaces nicht abrufbar“, „Seitenliste nicht abrufbar“, „Seite nicht geladen“,
  „Lokaler Bestand nicht lesbar“. Scheitert ein Seitenabruf, obwohl die Spaces kamen, steht die Ursache des Core
  (z. B. Zeitüberschreitung, TLS-Fehler, HTTP-Status) direkt in der Meldung, denn die Verbindungsprüfung fragt nur
  die Spaces ab.
- Eine Seite, die nicht im Bestand liegt, holt der Core beim Öffnen bei der Quelle (nach Rechteprüfung an den
  Live-Kopfdaten), legt sie im Bestand ab und liefert sie aus.

## Command Deck: KI-Maskenassistent im Terminal (#1151)

Der eine Chat in der rechten Seitenleiste bleibt in jeder Perspektive derselbe; nur die Werkzeuge kommen je Frage
aus der aktiven Perspektive (`ChatPanel.ToolScope`, `ChatTurn.withToolset`). Im Command Deck bekommt das Modell die
drei Werkzeuge des Maskenassistenten für die gerade gewählte TN3270-Sitzung (`TerminalChatTools`):

| Werkzeug | Wirkung |
|---|---|
| `maske_lesen` | Bildschirmzeilen, Eingabefelder (Nummer, Position, Länge, Wert, vermutete Beschriftung), Schreibmarke, Revision. Verdeckte und als Kennwort erkannte Felder sind geschwärzt. |
| `felder_ausfuellen` | Füllt ungeschützte Felder lokal im Emulator (wie MainframeMate tippt: Schreibmarke ans Feld, `InputCharHandler`), alles oder nichts. |
| `cursor_bewegen` | Schreibmarke lokal: Tab, Backtab, neue Zeile, Anfang, Feld n. |

**Abschicken kann die KI nicht.** ENTER, PF, PA, CLEAR und SysReq drückt nur der Mensch. Erzwungen im Code, nicht
im Prompt: Der Anwendungsfall `MaskAssistant` (Modul `command-deck`) spricht nur mit dem Port `TerminalMask`, der
keine Host-Taste kennt; der Adapter `OpenTermMask` ist getrennt von der Anzeige, die als `TerminalKeyboard` Tasten
drückt. `MaskSafetyArchitectureTest` prüft das (keine Abhängigkeit zu `AidKey`/`TerminalKeyboard`, kein Aufruf von
`Terminal.Fkey`). Weitere Grenzen: nur verbundene Sitzung, freie Tastatur und die zuletzt gelesene Maske (Revision
aus Feldaufbau und geschützten Texten – jedes neue Bild vom Host macht sie ungültig); nie länger als das Feld; in
numerische Felder nur Ziffern; hat der Mensch ein Feld seit dem Lesen geändert, gewinnt er. Wird inzwischen eine
andere Sitzung gewählt, lehnen die Werkzeuge ab.

Im Terminal sind die von der KI ausgefüllten Felder gelb umrandet; links neben den Aktionen steht „KI hat … Felder
vorbereitet – prüfen, dann selbst abschicken“ und „KI-Eingaben zurücknehmen“ (setzt nur Felder zurück, die noch den
Wert der KI haben). Nach dem Abschicken durch den Menschen verschwinden Rahmen und Hinweis mit dem neuen Bild.

Echttest gegen Ollama: `./gradlew :space-harvester-app:test --tests "*TerminalMaskLiveTest"
-PchatLiveOllama=http://localhost:11434 -PchatLiveModel=gemma4:12b`.

## Rückverfolgbarkeit REST → Anwendungsfall → App → Test

| REST (Dienst) | Anwendungsfall (Core) | App-Aktion | Test |
|---|---|---|---|
| `GET /api/v1/sources` | `SourceQueries.sources` | Explorer, Verwaltung › Wissensquellen verwalten, Status | `WorkspaceTest.harvestsBrowses…` |
| `GET …/sources/{id}/spaces` | `SourceQueries.partitions` | Verbindung prüfen, Space-Auswahl | `WorkspaceTest.harvestsBrowses…`, `…onlyConfiguredSourcesAreReachable` |
| `GET …/spaces/{key}/pages/metadata` | `SourceQueries.pageMetadata` | Explorer und Inhalte › Liste ohne Bestand (live) | `WorkspaceTest.harvestsBrowses…`, `ContentViewTest` |
| `GET …/pages/{pageId}/metadata` | `SourceQueries.pageMetadata` | Seite › Eigenschaften (live) | `MainWindowTest` (Navigation) |
| `GET …/pages/{pageId}/attachments` | `SourceQueries.attachments` | Seite › Anhänge | `WorkspaceTest.attachmentsAre…` |
| `GET …/spaces/{key}/pages` | `PageQueries.pages` | Inhalte › Liste aus dem Bestand | `WorkspaceTest.harvestsBrowses…`, `…readsLocalFiles…`, `ContentViewTest` |
| `GET …/spaces/{key}/tree` | `PageQueries.tree` | Explorer (Baum ohne Live-Navigation der Quelle) | `WorkspaceTest.harvestsBrowses…`, `ContentViewTest` |
| `GET …/pages/{pageId}` (`refresh`, `view=extended`) | `PageQueries.page`, `Enrichments.view` | Seite wählen (ohne Bestand live), Erweitert › Aktualität prüfen, Analyse | `WorkspaceTest.harvestsBrowses…`, `…aFreshSourceDeliversPagesLive…`, `ContentViewTest` |
| `GET …/pages?url=` | `PageQueries.pageByUrl` | Inhalte › Seiten-ID oder Adresse | `WorkspaceTest.pagesOpenByAddress…` |
| `POST …/pages/{pageId}/enrichments` | `Enrichments.recompute` | Seite › Analyse › Neu berechnen | `WorkspaceTest.pagesOpenByAddress…` |
| `GET …/pages/{pageId}?view=extended` (`acronyms`) | `PageAcronyms.read` | Seite › Inhalt: Akronyme markiert, Tooltip, Alt+→ | `ReaderAcronymsTest`, `PageAcronymsTest` |
| `GET /api/v1/search?text=…[&sourceId=…\|sourceIds=…][&cursor=…]` | `KeywordSearch.search` (ohne Quelle global, #114) | Suche mit Quellen-Häkchen und „Weitere laden“ über den Core-Cursor | `WorkspaceTest.harvestsBrowses…`, `SearchViewTest`, `MainWindowTest` |
| `GET /api/v1/search?sort=relevance` | `RelevanceSearch.search` (ein Fenster über alle Quellen) | (nur REST; das Häkchen „Semantische Suche“ nutzt die progressive Suche) | `WorkspaceTest.harvestsBrowses…` |
| `POST …/spaces/{key}/syncs` | `SpaceKeyCheck`, `SpaceSyncJobs.start` | Synchronisieren, Erneut abgleichen | `WorkspaceTest.*`, `MainWindowTest` |
| `GET /api/v1/syncs/{id}` | `SpaceSyncJobs.status` | Aufträge | `WorkspaceTest.harvestsBrowses…` |
| `GET /api/v1/syncs/{id}/events`, `GET /api/v1/exports/{id}/events` | `Harvester.events`, `Harvester.recentEvents` | Status (Diagnose), Aufträge › Diagnose ansehen | `StatusViewTest` |
| `POST /api/v1/syncs/{id}/cancel` | `SpaceSyncJobs.cancel` | Aufträge › Abbrechen | `WorkspaceTest.aRunningSyncCanBeCancelled` |
| `POST …/spaces/{key}/exports` | `Exports.start` | Explorer › Herunterladen an Quelle oder Space, Wissensquellen verwalten › Herunterladen | `WorkspaceTest.harvestsBrowses…` |
| `POST …/spaces/{key}/exports` mit `{"rootPageId"}` | `Exports.start(…, rootPageId, …)` (#315) | Explorer › Herunterladen an einer Seite (samt Unterseiten); Aufträge nennen „ab „Startseite““ | `JobStepTest.aPageDownloadNamesItsStartPage…` (Anzeige) |
| `POST …/spaces/{key}/exports` mit `{"rootPageId", "depth"}` | `Exports.start(…, rootPageId, depth, …)` (#333) | Explorer › Nur diese Seite herunterladen (Tiefe 0) | `WorkspaceTest.onlyThePageIsDownloaded…` |
| `GET …/sources/{id}/spaces/{key}/children`, `…/pages/{pageId}/children`, `…/ancestors` | `PageNavigation.children`, `.position` (#177) | Explorer: Space und Seiten aufklappen, Space zeigen; Inhalte: Pfad unter dem Seitentitel | `SourcesViewTest`, `ExplorerTest`, `PageLinksTest` |
| `GET /api/v1/acquisition` | `Harvester.acquisitionStatus` (#332) | Status › Hintergrundbefüllung | `BackgroundPlateTest`, `AcquisitionTest` |
| `GET …/pages/{pageId}/links` | `PageNavigation.references` (#177) | Inhalte › Verweise | `PageLinksTest` |
| `GET …/sources/{id}/pages?title=…` | `PageNavigation.findByTitle` (#305) | Explorer › Titelfilter (auch nie geladene Seiten) | `ExplorerTest.theTitleFilterAsksTheSourceForPagesNeverLoaded` |
| `GET /api/v1/search/progress/{id}`, `DELETE …` | `KeywordSearch.progress`, `.cancel` | Suche › Balken unten, „Abbrechen“ mittig, danach „Fertig“ | `SearchViewTest.allSourcesIsOneGlobalKeywordSearch…`, `…theSemanticCheckbox…` |
| `POST /api/v1/search/progressive`, `GET …/{id}`, `DELETE …/{id}` (#318) | `SearchOrchestrator.searchAsync`, `ProgressiveSearch.cancel` (ADR 0017) | Suche › Semantische Suche: Varianten als Schlagwörter, Abschlussgrund | `SearchViewTest.theSemanticCheckboxRunsTheProgressiveSearch…`, `…everyEndOfTheProgressiveSearch…` |
| `GET /api/v1/exports/{id}/dataset` | `ExportConversions.dataset` (mit `media()`, #313) | Inhalte › Export › Stand und Ausgabe: Seiten, Bilder, Medien | `ExportPanelTest.theCardCountsStoredMissing…`, `ExportPanelTest` |
| `POST /api/v1/exports/{id}/conversions/{format}` | `ExportConversions.convert` | Inhalte › Export › PDF, Word, Markdown, JSON (`json-package`), Analyse | `ExportPanelTest.aFinishedDownloadIsExported…` |
| `GET /api/v1/sign-ins`, `POST …/{id}/code`, `POST …/{id}/resend`, `DELETE …/{id}` | `SignInRequests.pending`, `.submit`, `.resend`, `.decline` (ADR 0018) | Einmalcode-Abfrage in Aufträgen und Leseansicht | `SignInSlotTest` |
| `GET …/pages/{pageId}/reading-view` | `ReadingViews.view`, `Assets.viewImage`, `.viewDiagram` (#322), `.rendition` | Inhalte › Leseansicht: Bilder, draw.io und Mermaid als Grafik des Core | `WorkspaceTest.theDrawioPreviewOfTheReadingView…`, `ReadingPaneTest` |
| `GET /api/v1/exports/{id}` | `Exports.artifact` | Aufträge (Download vollständig / unvollständig) | `WorkspaceTest.harvestsBrowses…` |
| `GET /api/v1/exports/{id}/artifact/**` | `Exports.artifactFile` | – (nur REST) | `WorkspaceTest.harvestsBrowses…` |
| `POST /api/v1/exports/{id}/cancel` | `Jobs.cancel` | Aufträge › Abbrechen | – |
| `GET …/pages/{pageId}/assets` | `Assets.assets` | Seite › Anhänge | `WorkspaceTest.attachmentsAre…` |
| `POST …/pages/{pageId}/assets/harvest` | `Assets.harvest` | Seite › Anhänge › Alle ablegen | `WorkspaceTest.attachmentsAre…` |
| `GET …/assets/{id}/content` | `Assets.content` | Seite › Anhänge › Speichern … | `WorkspaceTest.attachmentsAre…` (byte-genau) |
| `GET/POST …/assets/{id}/description` | `Assets.describe` | noch nicht (braucht Vision-Modell, #19) | – |
| `GET …/assets/{id}/preview` | `Assets.preview` (#183) | Seite › Anhänge › Vorschau (Office-Dateien) | `AttachmentViewerPanelTest`, `AttachmentPreviewTabTest` |
| `GET /api/v1/info` | – (Dienst-Metadaten) | Einstellungen › Diagnose: App-, Java- und Systemversion, Analysen, Exportformate | `MainWindowTest` |
| `/api/compat/confluence/**` | Fassade | entfällt: REST-Kompatibilität für Fremdprogramme | – |
| – | `SourceManagement.test`, `.change`, `.remove` (#188) | Verwaltung › Wissensquellen verwalten › Quelle hinzufügen …, Bearbeiten …, Entfernen … (Verbindung testen, Speichern) | `SourceFormTest`, `ConfigFileEditorTest`, `WorkspaceTest.theWizardTests…` |
| – | – | Konfiguration, Platzhalter, fehlende Zugangsdaten | `AppSettingsLoaderTest`, `PlaceholdersTest`, `WorkspaceTest.aSourceWithoutToken…` |
| – | Auftragsliste der App | Aufträge nach Neustart | `WorkspaceTest.theActivityListSurvivesARestart` |

„–“ in der Testspalte heißt: Die Aktion ist gebaut, aber noch nicht automatisch getestet.

## Bauen und prüfen

```bash
./gradlew :space-harvester-app:test :space-harvester-app:bootJar
java -jar space-harvester-app/build/libs/space-harvester-app-<version>.jar --version
xvfb-run -a java -jar space-harvester-app/build/libs/space-harvester-app-<version>.jar --config app.yml --screenshot shots
```

Die CI baut das JAR, startet `--version` und rendert die Bereiche unter Xvfb (`appJarCheck`).

## Releases

Der Workflow **Release** (`.github/workflows/release.yml`, bis #134 `desktop-app-release.yml`) baut bei jedem Push
alle Module mit `./gradlew build` (Tests, `appJarCheck`, `bootJarPacCheck`, `verifyPublishedPom`) und stellt
dieselbe Version aus demselben Commit als ein Release bereit, mit `SHA256SUMS` und Herkunftsnachweis
(Build-Provenance-Attestierung):

| Datei | Modul | Inhalt |
|---|---|---|
| `space-harvester-app-<v>.jar` | `:space-harvester-app` | Desktop-App, ausführbar, startet ohne Server |
| `space-harvester-<v>.jar` | `:space-harvester-server` | REST-Service, ausführbares Spring-Boot-JAR (Name wie vor #100) |
| `space-harvester-core-<v>.jar`, `-sources.jar`, `-javadoc.jar` | `:space-harvester-core` | Bibliothek, normales JAR ohne Abhängigkeiten |

Der Workflow prüft vor dem Hochladen, dass App (`--version`) und Server (`build-info.properties`) die Release-Version
nennen und das Core-JAR kein Fat-JAR ist. Für Maven-Nutzer mit transitiven Abhängigkeiten bleibt die POM-Veröffentlichung
(`publishMavenPublicationToLocalRepository`, siehe [MODULES.md](MODULES.md)) ein eigener Schritt.

| Auslöser | Ergebnis |
|---|---|
| Push auf `main` | das eine rollierende Release `latest` bekommt diesen Stand (als *Latest* markiert, Dateien ohne Versionsnummer, z. B. `space-harvester-app.jar`) |
| Push auf einen anderen Branch | das rollierende Pre-Release `snapshot` bekommt diesen Stand (ohne Versionsnummer, nie *Latest*) |
| Tag `v<Major>.<Minor>.<Patch>[-<Vorabkennung>]` auf einem `main`-Stand | Release genau mit dieser Version; *Latest*, bis der nächste main-Push `latest` wieder dazu macht |
| *Run workflow* auf `main` mit Feld `tag` | wie ein Tag; der Lauf legt den Tag selbst an |

- Die Version steuert zentral `build.gradle` für alle Module: ohne Angabe `0.1.0-SNAPSHOT`, im Release
  `-PreleaseVersion=<v>`. Lokal: `./gradlew build -PreleaseVersion=0.1.0-beta.3`.
- **Feste Adresse:** <https://github.com/aresstack/space-harvester/releases/download/latest/space-harvester-app.jar>
  liefert immer die Desktop-App des neuesten main-Stands (ebenso `space-harvester.jar`, `space-harvester-core.jar`,
  `SHA256SUMS` und das Offline-ZIP `space-harvester-chatgpt-compatible.zip`). Das Release `latest` („Space Harvester –
  current build“) bleibt bestehen und wird bei jedem main-Lauf als *Latest* markiert; jeder main-Lauf verschiebt den Tag und ersetzt die
  Dateien. Titel und Dateinamen tragen keine Versionsnummer; intern zeigt `java -jar space-harvester-app.jar
  --version` `<Basis>-beta.<N>` (Basis = nächste Patch-Version nach dem neuesten getaggten Release, N = Commits des
  gebauten Stands; develop trägt dieselbe Art Version).
- **Kein zweiter Bau für `latest`:** Ein main-Push, dessen Dateibaum ein erfolgreich gebauter und getesteter
  develop-Stand schon hatte (das Bündel develop → main), übernimmt dessen JARs aus dem develop-Lauf und veröffentlicht
  sie nur noch; `--version` nennt dann die Nummer des develop-Stands. Gebaut wird auf main nur, wenn es keinen solchen
  develop-Lauf gibt.
- Versionsnummern gibt es nur bei einem ausdrücklich getaggten Release (Tag wie `v0.1.0` oder *Run workflow* mit
  `tag`). *Latest* ist immer das neueste Release: das getaggte, bis der nächste main-Push das rollierende
  `latest` wieder dazu macht. Ohne Vorabkennung braucht es auf `main` die Release-Notizen
  `docs/release-notes/<tag>.md`; der Workflow stellt sie vor die Dateiübersicht und bricht ohne sie ab.
- **Nur im Browser** (ohne IDE): auf GitHub unter **Actions** › **Release** › **Run workflow** den Branch `main`
  lassen, ins Feld `tag` z. B. `v0.1.0` eintragen und **Run workflow** klicken. Der Lauf baut, testet, legt Tag und
  Release an. Nicht über **Releases** › **Draft a new release** gehen: das legt das Release selbst an, und der
  Workflow lehnt das Hochladen der Dateien dann ab, weil versionierte Releases nie überschrieben werden.
- Versionierte Releases werden nie überschrieben. Frühere rollierende Releases (`beta`,
  `chatgpt-compatible`), die Einzel-Betas `v<x.y.z>-beta.<N>` und `v0.1.0-alpha.1` löscht der main-Lauf (Git-Tags
  bleiben).

NDV: Navigation links, Mitte zum Lesen (Angelo, 29.11.2026, `NdvBrowser.arrangeNavigation`): Die Objekte einer Bibliothek stehen nicht mehr über dem Quelltext, sondern in der linken Seitenleiste unter der Zeile **Bibliothek X**. Ein Klick auf die Zeile klappt die Liste der Bibliotheken darüber auf und zu (`deck.ndv.libraries.open`); wer eine Bibliothek wählt, klappt sie zu, wer im Feld „Bibliothek filtern“ tippt, klappt sie auf. Ohne gewählte Bibliothek füllt die Liste die Leiste. Die Mitte zeigt nur Adresszeile und Quelltext. Die Werkzeuge der Sitzung (Liste/Nach Art als Symbole, Details, Verknüpfen, Gesperrte ausblenden, Index, Neu laden) stehen im Fuß der linken Leiste, den die Perlen freigeräumt haben, nicht mehr oben rechts in der Reiterleiste; „Gruppen auf/zu“ steht rechts in der Zeile der Bibliothek über dem Baum. Mit den Pfeiltasten gewählt, bleibt die Liste der Bibliotheken stehen.
