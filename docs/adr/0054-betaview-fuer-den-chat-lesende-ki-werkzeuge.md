# ADR 0054: BetaView für den Chat – lesende KI-Werkzeuge

- Status: beschlossen als Plan, Bau freigegeben (Angelo, 03.12.2026, 23:35 MEZ)
- Datum: 03.12.2026
- Bezug: Epic #1461 (Abschnitte E und F), [ADR 0036](0036-gemeinsame-systemzugriffsarchitektur.md) (Punkte 9, 10,
  12, 13), [ADR 0038](0038-indexbasierte-progressive-und-agentengestuetzte-suche.md) (Punkt 7),
  [ADR 0033](0033-wissen-des-chats-per-verweis-und-werkzeug.md) (`ChatToolset`), [ADR 0047](0047-artefakte-des-projekts.md) (Artefakte)

## Anlass

Angelo, 03.12.2026, 23:22 bis 23:30 MEZ, sinngemäß und in seinen Festlegungen wörtlich:

- BetaView archiviert die Listen des Mainframes. Die Listen sind nah an der Fachlogik und gingen an Empfänger, die sie
  geprüft haben. Von jedem Listentyp gibt es sehr viele Exemplare. Ziel ist, je Listentyp ein Beispiel zu nehmen und
  daraus abzuleiten, was an einem Tag passiert, wie der Ablauf ist und welche Fachbereiche es gibt.
- Zuerst nur die Listen. Die Wissensbank kommt später dazu.
- Das vorhandene BetaView im Command Deck soll KI-Werkzeuge bekommen („KI-Tools, MCP-Tools“), damit der Chat sich die
  Informationen selbst holt. Die KI muss sich zuerst einen Überblick verschaffen, welche Dateien und Filter es gibt.
- „Die KI soll natürlich nichts bearbeiten. Sie soll nur lesen, aber sie soll auf jeden Fall suchen dürfen und sich
  die Ergebnisse dann auch angucken dürfen.“
- Der Server merkt sich je Benutzer die offenen Reiter. Sie stauen sich auf, wenn niemand sie schließt. Einzeln
  schließen und alle schließen sind gebaut und getestet. Entweder achtet die KI darauf, oder der Benutzer schließt.
- „Wir brauchen jetzt einen guten Plan, dass es nachher auch wirklich funktioniert.“

Um 23:35 MEZ hat Angelo den Bau dieses Plans in einem eigenen Strang freigegeben, der Architekt nimmt ab.

## Was schon da ist (am Code geprüft, develop `87c9c6b84`)

- Modul `command-deck`, Paket `deck.betaview`: `BetaViewConnection` (Port), `http.HttpBetaViewConnection`,
  `http.BetaViewHtml`, `BetaViewSession`, `SearchFilter`, `FilterPatterns`, `ResultTable`, `DocumentTab`,
  `OpenedDocument`, `SavedSearch`. Das Protokoll ist 1:1 aus MainframeMate übernommen. Die Sitzung reiht alle Aufrufe
  in eine Warteschlange und merkt sich das aktuelle Dokument (`currentDocument`, `onDocument`).
- Testattrappe `FakeBetaViewServer` (testFixtures) mit Anmeldung, Struts-Token, Suche, Dokumentreitern und
  Einzelschließen.
- App: `ui.deck.betaview.SessionPanel`, `SearchPane`, `BetaViewDefaults`. Der Chat bekommt im BetaView-Bereich heute
  nur `ansicht_lesen` und `text_lesen` (`CommandDeck.chatScope()`), keine eigenen Werkzeuge.
- Muster für Bereichswerkzeuge: `ChatToolset`, `DeckChatTools` (Rahmen, `page(...)` bemisst die Ausgabe über
  `ChatRoom`), `FtpChatTools`, `JesChatTools`, `NdvChatTools`. Rückfrage mit zwei Knöpfen im Chat:
  `AreaAnalysisChatTools.Consent` („Indexieren“ / „Nicht jetzt“). Echte Modelltests: `DeckFilesLiveTest`,
  `DeckNdvLiveTest` (`-PchatLiveOllama`).
- In MainframeMate gibt es keine KI-Werkzeuge für BetaView. Es gibt dort also kein Vorbild, das zu übernehmen wäre.

## Drei Befunde, die den Schnitt bestimmen

1. **Treffer sind beim Server Nummern in der zuletzt gesuchten Liste.** `BetaViewHtml.resultTable` nimmt die Aktion
   einer Zeile aus dem Link (`open.action?index=…`). Sucht jemand neu, zeigt dieselbe Nummer auf ein anderes
   Dokument. Der Schutz dagegen sitzt heute in der Oberfläche (`SessionPanel.serverOrigin`: vor dem Öffnen wird die
   Suche der Trefferliste erneut ausgeführt). Sucht die KI in derselben Sitzung, ohne dass dieser Schutz in der
   Sitzung selbst sitzt, öffnet ein Klick des Benutzers das falsche Dokument und umgekehrt.
2. **Eine zweite Anmeldung für die KI gibt es nicht.** Das Kennwort wird nach dem Anmelden überschrieben
   (`BetaViewProfile`), und der Server führt die Reiter je Benutzer. KI und Benutzer teilen sich also eine Sitzung.
3. **Ob eine Ergebnisseite alle Treffer zeigt, ist am Code nicht erkennbar.** `resultTable` liest die erste Tabelle
   der Seite. Blättern oder eine Trefferobergrenze behandelt weder Space Harvester noch MainframeMate. Ebenso ist
   nicht belegt, ob schon eine Suche oder erst das Öffnen eines Dokuments einen Reiter beim Server anlegt.

## Entscheidung

Die Quelle jeder Festlegung steht dabei. Wo keine steht, ist es eine Entscheidung des Architekten.

1. **Nur lesen, technisch gesperrt** (Angelo). Die KI erreicht BetaView ausschließlich über eine neue Fassade
   `BetaViewResearch` im Modul `command-deck`. Sie bietet Suchen, Gruppieren, Öffnen zum Lesen, Seite lesen,
   Eigenschaften und Textsuche im Dokument. Lesezeichen, Suche speichern, alle Reiter schließen, Herunterladen und
   Drucken kommen in ihr nicht vor. Ein Test belegt am Anfrageprotokoll der Attrappe, dass kein Werkzeuglauf eine
   dieser Aktionen auslöst.
2. **Unabhängig von der Oberfläche** (ADR 0036, Punkt 9; Epic #1461 E). `BetaViewResearch` kennt kein Swing und
   steuert die Oberfläche nicht fern. Mensch und KI benutzen dieselbe `BetaViewSession`. Das Werkzeug liest nicht die
   sichtbare Trefferliste des Benutzers und verändert sie nicht.
3. **Der Schutz der Treffernummern zieht in die Sitzung um** (verschieben, nicht neu bauen). `BetaViewSession`
   merkt sich, welche Suche beim Server gerade gilt, so wie heute `currentDocument`. Suche und gespeicherte Suche
   liefern eine Trefferliste mit Herkunft. Es gibt genau einen Weg zu öffnen: Trefferliste plus Zeile. In einem
   Schritt der Warteschlange führt die Sitzung die Suche der Liste erneut aus, falls inzwischen eine andere gilt,
   prüft, dass die Zeile an dieser Nummer dieselben Zellen hat wie die gemerkte, sucht sie sonst über ihre Zellen und
   meldet andernfalls „Treffer nicht mehr vorhanden“. `SessionPanel` benutzt denselben Weg und verliert
   `serverOrigin`. Damit stören sich Benutzer und KI nicht.
4. **Die KI räumt nur ihre eigenen Reiter auf** (Angelo: darauf achten). `BetaViewResearch` vergleicht in jedem
   Schritt der Warteschlange die Reiter des Servers vor und nach seiner Aktion (`openTabs()`). Was neu ist, gehört
   der KI. Das gilt für Suchen wie für Öffnen, der dritte Befund ist damit ohne Annahme abgedeckt. Die KI hält
   höchstens einen eigenen Reiter: Vor dem nächsten Dokument schließt sie den vorigen. Am Ende der Frage schließt sie
   den letzten. Reiter, die vorher schon da waren, schließt sie nie, auch nicht, wenn sie dasselbe Dokument liest.
   `closeAll()` ist für die KI nicht erreichbar. `ChatToolset` hat heute nur `cancel()`. Es bekommt einen Aufruf für
   das Ende der Frage, den `ChatPanel` nach der letzten Antwort und nach Stopp auslöst.
5. **Freigabe je Verbindung, Standard aus** (ADR 0036, Punkt 9; ADR 0038, Punkt 7; Vorgabe „neue Optionen als
   Checkbox, Standard = bisheriges Verhalten“). Im BetaView-Bereich steht ein Häkchen „Der Chat darf in BetaView
   suchen und Listen lesen“. Es gilt je Verbindung (Adresse und Benutzer), liegt bei den BetaView-Einstellungen in
   `AppState` und wird bei jedem Aufruf geprüft. Ohne Häkchen bleibt alles wie heute. Ein Eintrag in der Liste der
   KI-Freigaben entsteht nicht, weil BetaView hier Live-Dienst und keine Wissensquelle ist (ADR 0037, Punkt 14).
6. **Kein Gedächtnis ohne Auftrag** (ADR 0036, Punkte 9 und 10). Eine KI-Abfrage speichert und indexiert nichts.
   Dauerhaft wird nur der Katalog aus Punkt 9, und nur nach Klick.
7. **Ehrliche Vollständigkeit** (ADR 0036, Punkt 13; Epic F: keine Annahme ohne Praxistest). Jede Trefferausgabe
   nennt den angewandten Filter und die Zahl der gelesenen Zeilen. Zeigt die Ergebnisseite Hinweise auf weitere
   Treffer (Blätterlinks, Zähltext außerhalb der Tabelle), gibt `BetaViewHtml` sie als Text mit, und die Ausgabe sagt,
   dass die Liste unvollständig sein kann und ein engerer Zeitraum hilft. Blättern wird erst gebaut, wenn am echten
   BetaView feststeht, wie es aussieht.
8. **Keine festen Grenzen** (ADR 0036, Punkt 12). Die Ausgabe eines Aufrufs bemisst sich wie bei den anderen
   Deck-Werkzeugen über `DeckChatTools.page(...)` und `ChatRoom`, mit „weiter ab“. Eine Listenseite geht ganz oder
   gar nicht an das Modell. Wartezeit ist `deck.timeouts.betaview-seconds`.
9. **Der Katalog der Listentypen ist ein Auftrag, kein Chat-Schritt.** Ein Beispiel je Listentyp über einen Zeitraum
   zu lesen, sprengt bei vielen Typen eine einzelne Frage. Die KI bietet ihn an, der Benutzer entscheidet in der
   gelben Blase „Katalog aufbauen“ oder „Nicht jetzt“ (Bauweise von `AreaAnalysisChatTools.Consent`). Der Auftrag
   läuft sichtbar unter Aufträge, ist abbrechbar, wiederholt KI-Fehler mit Backoff und legt das Ergebnis als Artefakt
   des Projekts ab (ADR 0047). Der Chat liest den Katalog danach wie jedes Artefakt.

## Aufbau

```
Chat (ChatPanel, ChatTurn)
   │  ChatToolset
BetaViewChatTools            app.chat        Namen, Schemata, Texte für das Modell, Freigabe prüfen
   │
BetaViewResearch             command-deck    nur lesende Anwendungsfälle, Treffer-Kennungen, eigene Reiter
   │
BetaViewSession              command-deck    Warteschlange, aktuelles Dokument, NEU: geltende Suche, geschütztes Öffnen
   │
BetaViewConnection (HTTP)    command-deck    unverändert
```

`SessionPanel` und `SearchPane` hängen wie bisher an `BetaViewSession` und benutzen das geschützte Öffnen.
`CommandDeck.chatScope()` gibt `BetaViewChatTools` als `extra` in `DeckChatTools`, wenn der Bereich BetaView aktiv,
die Sitzung verbunden und das Häkchen gesetzt ist. Gebunden wird beim Senden, wie bei `FtpChatTools`.

## Die Werkzeuge

Die KI sieht nie Servernummern oder Aktionen. Jede Suche einer Frage bekommt eine Kennung (`S1`, `S2`), jeder Treffer
eine daraus abgeleitete (`S1-7`). `BetaViewResearch` hält die Trefferlisten für die Dauer der Frage.

| Werkzeug | Eingabe | Ausgabe |
| --- | --- | --- |
| `betaview_ueberblick` | keine | Verbindung, gespeicherte Suchen, alle Filterfelder mit Bedeutung und erlaubten Werten aus `FilterPatterns`, Zeiträume, Platzhalter `*`, Vorgaben aus `BetaViewDefaults`, bekannte Grenzen |
| `betaview_suchen` | Zeitraum, Form, Extension, Report, Jobname, Ordner, Reiter, Titel, Empfänger, Status, oder Name einer gespeicherten Suche; `ab` | angewandter Filter, Spalten, Treffer mit Kennung, Zahl der gelesenen Zeilen, Hinweis zur Vollständigkeit |
| `betaview_gruppieren` | Kennung einer Suche, Spalten (ohne Angabe die Spalten, die den Listentyp tragen) | je Gruppe: Anzahl, frühester und spätester Zeitstempel, unterschiedliche Empfänger, ein Beispieltreffer mit Kennung |
| `betaview_liste_lesen` | Trefferkennung, Seite, `ab` | Titel, Eigenschaften des Dokuments, Seitenzahl, Text der Seite |
| `betaview_in_liste_suchen` | Trefferkennung, Begriff | Fundstellen der Textsuche des Servers im Dokument |
| `betaview_katalog` | Kennung einer Suche | fragt den Benutzer, startet nach „Katalog aufbauen“ den Auftrag und antwortet sofort |

Begründung des Schnitts:

- **Überblick zuerst** (Angelo). Ein Modell kennt das Vokabular der Installation nicht. `FilterPatterns` enthält es
  schon, mit Bedeutung. Die Regeln des Werkzeugsatzes verlangen den Überblick vor der ersten Suche.
- **Gruppieren rechnet in Java über die ganze gelesene Trefferliste.** Das ist der Weg zu „je Listentyp ein
  Beispiel“, ohne dass tausende Zeilen durch das Modell laufen. Welche Spalten es gibt, sagt erst die Ergebnisseite;
  das Werkzeug nennt sie.
- **Öffnen ist kein eigenes Werkzeug.** `betaview_liste_lesen` öffnet geschützt (Entscheidung 3) und räumt auf
  (Entscheidung 4). Das Modell muss keinen Zustand führen.
- **Eigenschaften kommen mit der ersten Seite.** Empfänger und Herkunft stehen dort und sind für die Frage nach
  Abteilungen entscheidend.
- `describe(...)` zeigt die konkrete Tätigkeit mit Suchbegriff bzw. Listentitel (Vorgabe zur Werkzeug-Anzeige).

## Schritte

Jeder Schritt ist ein eigener PR auf develop mit Tests gegen `FakeBetaViewServer`. Testdaten sind erfunden.

1. **Sitzung.** Geltende Suche und geschütztes Öffnen in `BetaViewSession`, `SessionPanel` stellt um. Die Attrappe
   bekommt mehrere Listentypen über mehrere Tage, Empfänger und Reiter je Sitzung. Tests: Nach einer zweiten Suche
   öffnet ein Treffer der ersten Liste das richtige Dokument; verschwundener Treffer wird gemeldet. Sichtbar im
   latest: nichts Neues, BetaView verhält sich wie vorher.
2. **Werkzeuge.** `BetaViewResearch`, `BetaViewChatTools` mit Überblick, Suchen, Gruppieren, Liste lesen, In Liste
   suchen; Häkchen; Ende-der-Frage-Aufruf in `ChatToolset`; Hinweise im Chat (`chatHints`, `about`). Tests: keine
   schreibende Aktion im Protokoll; eigene Reiter geschlossen, fremde bleiben; Häkchen aus heißt keine Werkzeuge;
   Gruppieren; Vollständigkeitshinweis. Dazu `DeckBetaViewLiveTest` mit echtem Modell gegen die Attrappe: Die Frage
   nach den Listentypen eines Tages und ihren Empfängern wird über die Werkzeuge beantwortet. Sichtbar im latest:
   Häkchen im BetaView-Bereich; mit Häkchen sucht und liest der Chat selbst.
3. **Katalog.** `betaview_katalog`, Auftrag, Artefakt. Je Listentyp ein Steckbrief (wozu die Liste dient, wer sie
   bekommt, welcher Job sie erzeugt, wann sie entsteht, welche Angaben sie trägt) mit Verweis auf das Beispiel, dazu
   eine Übersicht über den Tag. Sichtbar im latest: Rückfrage im Chat, Auftrag unter Aufträge, Artefakt.
4. **Fundstellen und Chat überall.** Antworten verweisen anklickbar auf Liste und Seite und öffnen sie im Deck
   (Epic E). Verweise aus dem Chat in das Deck gibt es im Code noch nicht; der Schritt baut sie für BetaView. Danach
   werden die Werkzeuge im Chat zuschaltbar, auch wenn der BetaView-Reiter nicht sichtbar ist, solange die Sitzung
   verbunden ist (Epic-Abnahme). Erst damit lassen sich Listen und Wissensbank in einer Frage verbinden.

## Grenzen und Limits

| Grenze | Wert | Stand |
| --- | --- | --- |
| Ausgabe je Werkzeugaufruf | aus dem Modellkontext (`ChatRoom`) | abgeleitet, keine feste Zahl |
| Wartezeit je Serveraufruf | `deck.timeouts.betaview-seconds` | einstellbar, vorhanden |
| Eigene Reiter der KI gleichzeitig | 1 | technische Invariante der Aufräumregel |
| Treffer je Ergebnisseite | Grenze des fremden Protokolls, unbekannt | wird ausgewiesen, siehe Risiken |
| Umfang des Katalogs | keine Obergrenze, Fortschritt und Abbruch | Auftrag |

## Risiken und was nur das echte BetaView zeigt

- Ob eine Ergebnisseite alle Treffer zeigt, blättert oder abschneidet. Bis das feststeht, weist die Ausgabe es aus.
- Ob eine Suche allein einen Reiter anlegt. Der Vorher-Nachher-Vergleich deckt beide Fälle ab.
- Ob andere Favoriten andere Filterfelder haben als die von `FilterPatterns` beschriebenen.
- Ob die Textsuche des Servers im Dokument Fundstellen liefert, die sich einer Seite zuordnen lassen.
- Ein Modell kann trotz Überblick ungeschickt filtern. Der Modelltest in Schritt 2 ist die Absicherung; schlägt er
  fehl, werden die Werkzeugtexte verbessert, nicht der Test.

Gegen das echte BetaView kann nur Angelo im latest prüfen. Die App läuft nicht auf dem Entwicklungsrechner.

## Später

- **MCP.** Die Anwendungsfälle liegen in `BetaViewResearch` und brauchen eine angemeldete Sitzung der laufenden App.
  Ein MCP-Zugang ist damit eine weitere dünne Schicht neben `BetaViewChatTools` und kein Umbau.
- **Wissensbank.** Nach Schritt 4 stehen Listenwerkzeuge und Wissenswerkzeuge in derselben Frage zur Verfügung.
- **Agenten-Recherche in der Suchleiste** (ADR 0038, Punkt 7) bleibt ein eigenes Vorhaben.

## Nachtrag vom 03.12.2026: Abnahme von Schritt 1

Zwei Präzisierungen zu Entscheidung 3 aus der Abnahme von PR 2051 (Entscheidung des Architekten):

- **Die wiederhergestellte Liste gilt wieder.** Sucht die Sitzung eine Trefferliste vor dem Öffnen erneut und ist die
  neue Tabelle gleich der gemerkten, gilt danach die gemerkte Liste selbst als die Liste des Servers. Das nächste
  Öffnen aus ihr löst keine weitere Suche aus. Weicht die Tabelle ab, bleibt die neu gesuchte die geltende.
- **Mehrdeutige Treffer werden nicht geraten** (ADR 0036, Punkt 7). Steht an der Nummer nicht mehr dieselbe Zeile,
  nimmt die Sitzung die Zeile über ihre Zellen nur, wenn genau eine passt. Passen mehrere, meldet sie, dass der
  Treffer nicht mehr eindeutig ist und neu gesucht werden muss.

Angenommene Abweichungen: Ein Lesezeichen wird über `open(Bookmark)` geöffnet, die rohe Aktion gibt es nicht mehr.
Das stille Neuladen der gespeicherten Suchen nach dem Wiederherstellen entfällt, weil `HttpBetaViewConnection.run`
das Token direkt vor dem Ausführen frisch aus der Liste holt.

## Nachschärfung vom 04.12.2026: Die Erkundung der Listentypen ist der Kern

Angelo, 04.12.2026, 00:10 bis 00:12 MEZ:

- „Es war ja gerade der Plan, die Suche so zu machen, dass ich nur die relevanten Daten kriege, weil wenn ich viele
  Treffer kriege, dann sind das ja in der Regel identische Datensätze. Es gibt ja nicht so viele verschiedene Typen.“
- „In erster Stufe muss man ja erstmal wissen, welche Typen es überhaupt gibt. Da liegt ja das Hauptproblem. Und dann
  kann man gezielt nach einzelnen Typen suchen.“ Der Vergleich mehrerer Ergebnisse desselben Typs „kommt eigentlich
  erst in zweiter Stufe“.
- Zu einem Werkzeug, das alle Typen ermittelt: „Ich glaube nicht, dass es dieses Werkzeug gibt oder dass man es bauen
  kann. Vielmehr müsste die KI Werkzeuge kriegen, mit dem sie diesen Job erledigen kann.“

Der Plan oben hatte das als Nebensache behandelt (`betaview_gruppieren`, Katalog-Auftrag) und stattdessen nach der
Vollständigkeit großer Trefferlisten gefragt. Das war falsch herum. Dieser Abschnitt ersetzt die Entscheidungen 5
und 9, die Werkzeugtabelle und die Schritte 2 und 3. Die Entscheidungen 1 bis 4 und 6 bis 8 gelten weiter.

### Warum es kein Werkzeug „alle Typen“ geben kann

BetaView kennt keine Abfrage nach Listentypen. Es kennt nur die Suche mit Filtern. Was einen Typ ausmacht (Form,
Report, Jobname, ein Titelmuster oder eine Kombination), steht vorher nicht fest und ist ein Urteil über die Daten.
Die Typen ergeben sich also nur aus vielen kleinen Suchen, deren gleichartige Treffer zusammenfallen. Diese Arbeit
macht die KI. Die Werkzeuge liefern ihr dafür die Bausteine.

### Die Bausteine

| Werkzeug | Zweck in der Erkundung |
| --- | --- |
| `betaview_ueberblick` | Filterfelder mit Bedeutung und erlaubten Werten (`FilterPatterns`), gespeicherte Suchen, Zeiträume bis hinunter zu Stunden und Minuten (`SearchFilter.Period`), Platzhalter `*`. Damit weiß die KI, womit sie den Bestand zerschneiden kann. |
| `betaview_suchen` | Ein Ausschnitt des Bestands. Die Ausgabe ist **verdichtet**: gleichartige Treffer fallen zusammen. Einzelne Zeilen gibt es nur auf Verlangen. |
| `betaview_liste_lesen` | Ein Beispiel eines Typs lesen, um zu verstehen, was die Liste ist. Die Seite geht ganz oder gar nicht. |
| `betaview_in_liste_suchen` | Textsuche des Servers in einem Dokument. |
| Dokumentwerkzeuge des Chats (`DocumentChatTools`, vorhanden) | Die **Typenliste** als Dokument-Artefakt, das die KI anlegt und fortschreibt. |

`betaview_suchen` im Einzelnen:

- Eingabe: die Filter wie bisher, dazu `verdichten_nach` (Spalten) und `zeilen` (einzelne Treffer zeigen, mit `ab`).
- Ausgabe ohne `zeilen`: der angewandte Filter; die Zahl der gelesenen Zeilen; je Spalte die Zahl der verschiedenen
  Werte und die Werte mit ihrer Häufigkeit; die Kombinationen über die Spalten aus `verdichten_nach` mit Anzahl,
  frühestem und spätestem Zeitstempel und einem Beispieltreffer mit Kennung. Fehlt `verdichten_nach`, verdichtet das
  Werkzeug über alle Spalten, deren Wert sich nicht in jeder Zeile unterscheidet, und nennt diese Spalten.
- Immer dabei: der Text, den die Ergebnisseite außerhalb der Tabelle zeigt (Trefferzahl, Blättern). Daran erkennt die
  KI, ob der Ausschnitt ganz gelesen ist. Ist er es nicht, schneidet sie kleiner. Blättern wird nicht gebaut.

### Das Vorgehen, das die Regeln des Werkzeugsatzes der KI vorgeben

1. Überblick holen.
2. Mit einem kleinen Ausschnitt beginnen (enger Zeitraum). Zeigt die Seite mehr Treffer an, als gelesen wurden, den
   Ausschnitt verkleinern: kürzerer Zeitraum oder ein Anfangsstück mit `*` in Form, Jobname, Report oder Titel.
3. Aus der verdichteten Ausgabe ablesen, welche Spalten die Treffer in wenige Gruppen teilen, und danach verdichten.
4. Jeden neuen Typ in die Typenliste schreiben: die Filterwerte, mit denen man genau ihn wiederfindet, ein Beispiel,
   und nach dem Lesen des Beispiels, was die Liste ist und an wen sie geht.
5. Den abgesuchten Ausschnitt in der Typenliste vermerken und den nächsten nehmen. Ein bekannter Typ wird nicht
   erneut gelesen.
6. Am Ende sagen, welche Ausschnitte abgesucht sind und welche nicht. „Alle Typen“ behauptet die KI nur für das, was
   sie abgesucht hat.

Die Typenliste ist ein normales Dokument-Artefakt: Sie überlebt die Frage, der Benutzer sieht und ändert sie, und
eine spätere Frage setzt dort fort, statt von vorn zu beginnen. Ein eigener Speicher entsteht nicht. Zu prüfen im Bau:
ob `DocumentChatTools` im Chat des Command Deck schon angeboten wird; wenn nicht, wird es dort zugeschaltet.

Stufe 2 (Angelo) braucht keine weiteren Werkzeuge: Mit den Filterwerten eines Typs aus der Typenliste gezielt suchen,
mit `zeilen` einzelne Exemplare nehmen, lesen und vergleichen.

### Gestrichen

- **Häkchen** (bisher Entscheidung 5). Angelo hat es nicht verlangt. BetaView bekommt seine Werkzeuge wie FTP, JES
  und NDV, sobald der Bereich aktiv und die Sitzung verbunden ist (Angelo, 23.11.2026: jeder Reiter bringt seine
  Werkzeuge mit). Die Freigabe je Verbindung aus ADR 0036, Punkt 9, bleibt dort für alle Live-Dienste gemeinsam offen.
- **Katalog-Auftrag** und `betaview_katalog` (bisher Entscheidung 9 und Schritt 3). An seine Stelle tritt die
  Typenliste, die die KI im Chat selbst fortschreibt.
- **`betaview_gruppieren`** als eigenes Werkzeug. Das Verdichten gehört in die Suche.

### Schritte neu

1. Sitzung: erledigt (PR 2051).
2. Werkzeuge und Erkundung. Abnahme über den Modelltest: Der erfundene Bestand der Attrappe hat mehr Listentypen, als
   eine breite Suche auf einer Ergebnisseite zeigt, und die Attrappe nennt außerhalb der Tabelle, wie viele Treffer es
   gibt. Ein echtes Modell muss durch Zerschneiden alle Typen finden, in die Typenliste schreiben und die abgesuchten
   Ausschnitte nennen. Sichtbar im latest: Im BetaView-Bereich erkundet der Chat auf Verlangen die Listentypen und
   legt die Typenliste als Artefakt an.
3. Stufe 2 als Modelltest: gezielt nach einem Typ der Typenliste suchen und zwei Exemplare vergleichen.
4. Fundstellen und Chat überall, wie oben.
