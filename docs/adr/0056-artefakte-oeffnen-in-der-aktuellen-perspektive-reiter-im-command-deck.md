# ADR 0056: Artefakte öffnen in der aktuellen Perspektive, Reiter durchgängig im Command Deck

- Status: **Angenommen und umgesetzt** (04.12.2026, gebauter Stand im Nachtrag am Ende). Angelo hat den Fehler am 04.12.2026 um 11:51 MEZ gemeldet und die Richtung
  vorgegeben. Was nicht sein Wortlaut ist, steht in Abschnitt 7 als Entscheidung des Architekten.
- Quelle, Angelos Nachricht vom 04.12.2026, 11:51 MEZ: „Ich habe gerade einen Bug im Zusammenhang mit den Artefakten
  beobachtet. Wenn der Chat das Schreibtool verwendet und ein neues Dokument erstellt, dann sagt er ja einen Link und
  ein Dokument, da kann ich draufklicken und dann wechselt er irgendwie automatisch in den Space Harvester. Ich war
  vorher im Command Deck in der E-Akte, habe da was geschrieben. Wenn ich dann halt die Artefakte öffne, dann wechselt
  er hier in den Space Harvester. Das ist natürlich Quatsch. Also die Artefakte müssen natürlich dann auch genauso
  unter dem Command Deck, unter der E-Akte zu sehen sein. Also die müssen da eben als neuer Tab geöffnet werden.
  Vermutlich haben wir auch das Problem, dass wir im Command Deck noch nicht durchgängig Tabs verwenden. Das haben wir
  wahrscheinlich zu Anfang falsch geplant, also müssen wir wahrscheinlich in der E-Akte auch noch Tabs ergänzen. Also
  dass wir durchgängig Tabs verwenden überall. Sonst ist das wahrscheinlich nicht alles kompatibel miteinander, unser
  System.“
- Bezüge: [ADR 0053](0053-suche-und-artefakte-als-normale-reiter.md) (Artefakt als Reiter mit Leseansicht, Anhängen,
  Info und Podcast), [ADR 0047](0047-artefakte-des-projekts.md) (globale Artefakte gehören dem Projekt),
  [ADR 0045](0045-schreibumgebung-im-chat.md) (wo die Artefakte des Chats erscheinen),
  [ADR 0027](0027-beobachter-statt-abfragen.md).
- Frühere Festlegungen, die bleiben: Reiterregeln vom 02.12.2026 (Stecknadel; angepinnt oder „In neuem Reiter
  öffnen“ wird nie überschrieben; genau ein wiederverwendbarer Reiter); nicht alles im Speicher halten
  (Angelo 03.12.2026, 17:16 MEZ); vorhandene Bausteine wiederverwenden; Funktionierendes ohne Fehler nicht anfassen;
  nichts ohne Klick.
- Tickets: Die Suche in space-harvester nach Reitern im Command Deck und nach Artefakt-Reitern am 04.12.2026 ergab
  kein Ticket, das hier etwas festlegt.

## Ausgangslage (develop 613bcf14, 04.12.2026, am Code geprüft)

### Warum der Verweis die Perspektive wechselt

1. Ein Artefakt-Verweis im Chat ruft `ChatPanel.ArtifactHost.open(artifactId)`.
2. Es gibt genau einen solchen Ort: `ReaderArtifacts`. `ContentView` setzt ihn am Chat der Leseansicht
   (`detail.chat().artifactHost(artifactHost)`). Das ist derselbe Chat, der in allen Perspektiven in der rechten
   Seitenleiste steht.
3. `ReaderArtifacts.open` ruft erst `reveal.run()` und dann `tabs.openArtifact(projectId, id)`.
4. `reveal` ist in `MainWindow` verdrahtet: `content.onArtifactsWanted(() -> show(AppContext.Section.CONTENT))`.
5. `MainWindow.show` wechselt für jeden Bereich des Space Harvesters in dessen Perspektive, sobald eine andere offen
   ist: `perspectives.select(Perspectives.HARVESTER)`. Der Kommentar dort sagt es ausdrücklich: „Ein Bereich des
   Space Harvesters (auch über einen Link im Chat) führt in dessen Perspektive zurück“.

Der Wechsel ist also kein Zufall, sondern so gebaut: Artefakte haben nur einen Platz, die Reiterzeile `ReaderTabs` in
der Mitte der Perspektive Space Harvester (ADR 0053). Das Command Deck hat keinen Platz für sie.

### Wo das Command Deck heute Reiter hat und wo nicht

Jeder Bereich außer der Übersicht hat oben eine Kopfzeile (`DeckBars.head`) mit einem Reiter (`ClosableTab`) je
Verbindung und dem Knopf „Neue Verbindung“. Darunter zeigt ein Kartenstapel die gewählte Verbindung. Alle acht
Bereiche sind gleich gebaut: Reiterzeile `pills` mit einer Knopfgruppe, Mitte `center`, eigene Fußleisten-Werkzeuge je
Karte.

| Bereich | Reiter für Inhalte innerhalb der Verbindung |
|---|---|
| Dateien | ja, ein Reiter je offenem Dokument in der Kopfzeile (`FilesWorkspace`) |
| FTP, Datasets | ja, ein Reiter je offenem Member (`FtpDatasetsView`) |
| BetaView | ja, ein Reiter je offenem Dokument (`DocumentPane`) |
| SQL Lab | ja, die Entwürfe in einer `TabStrip` (`SqlLabEditorPane`) |
| **E-Akte** | **nein**, links der Baum, rechts genau ein Dokument (`EakteBrowser`) |
| NDV | nein, ein Quelltext im Editor (`NdvBrowser`) |
| FTP, JES-Jobs | nein, ein Job (`FtpJobsView`) |
| OpenMetadata | nein, ein Objekt (`OpenMetadataView`) |
| Terminal | keine Inhalte außer dem Bildschirm der Sitzung |

Angelos Vermutung zur E-Akte stimmt also. Dasselbe gilt für NDV, JES-Jobs und OpenMetadata.

### Was schon da ist und wiederverwendet wird

- `ArtifactPage` hält Leseansicht, Anhänge, Info und Fußleiste eines Artefakts und hängt nicht an der Leseansicht:
  Der Konstruktor braucht nur den Artefaktspeicher, eine Statusmeldung und den Exportordner. `PageDetailPanel` legt
  nur ihre Karten in seinen Stapel.
- `ClosableTab` ist der eine Reiter der App (mit Schließen, Mittelklick und wahlweise Stecknadel), `TabStrip` die
  Reiterzeile, die `ReaderTabs` und das SQL Lab schon teilen.
- Die Podcast-Ansicht eines Artefakts (`WritingPodcastView`) ist dagegen in `PageDetailPanel` verdrahtet.
- Dass die Perspektive etwas am Chat umstellt, gibt es schon: `MainWindow.perspectiveChanged` setzt im Command Deck
  den Werkzeugbereich des Chats (`toolScope`).

## Entscheidung

### 1. Ein Artefakt öffnet dort, wo der Nutzer gerade ist

Der Chat fragt nicht mehr fest die Leseansicht, sondern den Ort der aktuellen Perspektive. Es gibt einen Verteiler
hinter `ChatPanel.ArtifactHost`:

- `open` und `focus` gehen an den Ort der Perspektive, die gerade offen ist.
- `chat` (anderer Chat offen) und `changed` (die KI hat ein Artefakt angelegt oder geändert) gehen an alle Orte.
- In der Perspektive Space Harvester bleibt alles, wie es ist (`ReaderArtifacts`, `ReaderTabs`).
- Im Command Deck öffnet das Artefakt als Reiter im gerade gezeigten Bereich. Die Perspektive wechselt nicht.
- Stehen die Einstellungen über dem Command Deck, gehen sie zu und der Reiter öffnet im Bereich darunter.
- Eine Perspektive, die noch keinen Ort hat, verhält sich bis zu ihrem Schritt wie heute.

### 2. Der Platz im Command Deck: die Kopfzeile des Bereichs

Der Artefakt-Reiter steht in der Kopfzeile des Bereichs, rechts neben den Verbindungen und vor „Neue Verbindung“, so
wie im Bereich Dateien die Dokumentreiter stehen. Gründe:

- Die Kopfzeile gibt es in jedem Bereich und auch ohne Verbindung. Ein Verweis im Chat funktioniert damit überall.
- Ein Artefakt gehört dem Projekt und nicht einer Verbindung (ADR 0047). Es bleibt stehen, wenn die Verbindung
  wechselt oder schließt.
- Alle Bereiche sind an dieser Stelle gleich gebaut. Ein gemeinsamer Baustein reicht für alle.

Regeln:

- Je Artefakt ein eigener Reiter, wie bei den Dokumenten im Bereich Dateien. Dasselbe Artefakt steht in einem Bereich
  nie zweimal: Ein weiterer Klick holt seinen Reiter nach vorn.
- Der Reiter gehört dem Bereich, in dem er geöffnet wurde. Ein Wechsel des Bereichs lässt ihn dort stehen.
- Die Übersicht des Command Deck hat keine Kopfzeile. Sie bekommt dieselbe Zeile, sichtbar nur, solange dort ein
  Artefakt-Reiter offen ist.
- Steht ein Artefakt-Reiter vorn, bleibt die zuletzt gewählte Verbindung die Verbindung des Chats. Die Werkzeuge des
  Bereichs gelten weiter. Der Nutzer kann also mit dem Dokument vor Augen weiter über die E-Akte schreiben.
- `changed` schaltet nicht um (ADR 0047 §5). Ein offener Reiter zeigt den neuen Stand, sonst erscheint wie heute die
  Statusmeldung „angelegt“ oder „geändert“.
- Wird das Artefakt gelöscht, schließt sein Reiter. Wird es umbenannt, ändert sich die Beschriftung.
- Reiter merken nur Projekt, Kennung und Titel. Die Ansicht selbst gibt es je Bereich höchstens einmal und erst ab
  dem ersten Öffnen.

### 3. Was der Reiter zeigt

Dieselben Karten wie in der Leseansicht, aus `ArtifactPage`: Lesen, Anhänge, Info, dazu ihre Fußleiste in der
Fußleiste des Command Deck. Umgeschaltet wird über einen Umschalter in der Leiste unter dem Inhalt, so wie die E-Akte
„Vorschau | Text | Extraktion | Exporte“ umschaltet. `ArtifactPage` wird dafür für das Command Deck erreichbar gemacht
und nicht nachgebaut.

Die Podcast-Ansicht des Artefakts kommt in Schritt 4 dazu. Sie ist in `PageDetailPanel` verdrahtet und wird in die
gemeinsame Artefakt-Ansicht verschoben, damit beide Orte dieselbe nutzen. Bis dahin gibt es den Podcast eines
Artefakts nur in der Perspektive Space Harvester.

### 4. E-Akte: Dokumentreiter

Rechts über dem Dokument bekommt jede E-Akte-Sitzung eine Reiterzeile (`TabStrip` mit `ClosableTab`). Der Baum links
bleibt. Es gelten Angelos Reiterregeln vom 02.12.2026, weil auch hier ein Baum neben einer Reiterzeile steht:

- Ein Klick im Baum öffnet im einen wiederverwendbaren Reiter.
- Die Stecknadel oder „In neuem Reiter öffnen“ im Kontextmenü macht daraus einen Reiter, der stehen bleibt.
- Ein Dokument, das schon in einem Reiter steht, kommt nach vorn.
- Die Sicht „Vorschau | Text | Extraktion | Exporte“ gilt je Reiter.

Speicher: Nur der vordere Reiter hält einen Viewer. Ein Reiter im Hintergrund merkt Kennung (`DAV:href`), Namen und
Sicht, keine Dokumentbytes und keinen Viewer. Kommt er nach vorn, wird das Dokument auf dem Weg gezeigt, den der
Baum heute schon nimmt.

Die Regeln sitzen in einem kleinen Baustein des Command Deck, den Schritt 5 wiederverwendet. `ReaderTabs` wird dafür
nicht angefasst.

### 5. Übrige Bereiche

NDV, JES-Jobs und OpenMetadata bekommen dieselbe Reiterzeile mit denselben Regeln wie die E-Akte, je Bereich ein
eigener kleiner PR. Dateien, FTP-Datasets, BetaView und SQL Lab haben Reiter und bleiben, wie sie sind. Das Terminal
braucht keine Inhaltsreiter.

### 6. Proving Ground und Mission Control

Der Proving Ground hat heute keine Reiterzeile (links der Baum des Testprojekts, rechts die Schritte des Testfalls).
Er bekommt über der rechten Seite dieselbe Artefakt-Zeile wie die Übersicht des Command Deck, sichtbar nur, solange
ein Artefakt-Reiter offen ist. Mission Control ist noch ein Platzhalter und bekommt den Ort, wenn die Perspektive
gebaut wird.

### 7. Entscheidungen des Architekten, nicht Angelos Wortlaut

- Der Platz in der Kopfzeile des Bereichs (Abschnitt 2) und dass der Reiter dem Bereich gehört.
- Je Artefakt ein eigener Reiter im Command Deck, ohne wiederverwendbaren Reiter.
- Die Reiterregeln vom 02.12.2026 auch für die Dokumentreiter der E-Akte und der übrigen Bereiche.
- Die Reihenfolge der Schritte und dass der Podcast im Command Deck ein eigener Schritt ist.
- Aussehen des Reiters wie die Artefakt-Reiter der Leseansicht, Platz wie die Dokumentreiter im Bereich Dateien.

## Was nicht dazugehört

- Seitenverweise im Chat (Quellen aus Confluence, Jira, SharePoint) führen weiter in die Perspektive Space Harvester.
  Eine Wiki-Seite hat im Command Deck keinen Platz, und dazu ist nichts verlangt.
- Die vorhandenen Reiter in Dateien, FTP-Datasets, BetaView und SQL Lab werden nicht umgebaut.
- `ReaderTabs` und die Leseansicht bleiben unverändert, bis auf das Verschieben der Podcast-Verdrahtung in Schritt 4.
- Keine neue Einstellung, kein neues Fenster, keine Liste der Artefakte im Command Deck.

## Schritte

Jeder Schritt ist ein eigener PR auf develop und für sich im latest prüfbar.

1. **Artefakt-Reiter im Command Deck** (behebt den gemeldeten Fehler): Verteiler hinter `ArtifactHost`, Ort des
   Command Deck, gemeinsamer Baustein für die Kopfzeile aller Bereiche samt Übersicht, Karten Lesen, Anhänge, Info
   mit Fußleiste.
2. **E-Akte: Dokumentreiter** nach Abschnitt 4.
3. **Proving Ground: Artefakt-Reiter** nach Abschnitt 6.
4. **Podcast-Ansicht des Artefakts an allen Orten:** Verdrahtung aus `PageDetailPanel` in die gemeinsame
   Artefakt-Ansicht verschieben.
5. **NDV, JES-Jobs, OpenMetadata:** Reiterzeile nach dem Muster der E-Akte, je Bereich ein PR.

### Tests je Schritt (nur erfundene Daten)

1. Verweis im Command Deck öffnet einen Reiter im gezeigten Bereich und wechselt die Perspektive nicht. Derselbe
   Verweis zweimal ergibt einen Reiter. In der Perspektive Space Harvester öffnet er wie bisher. Löschen schließt den
   Reiter, Umbenennen ändert die Beschriftung. Die Verbindung des Chats bleibt, wenn der Artefakt-Reiter vorn steht.
2. Klick im Baum nutzt den wiederverwendbaren Reiter, ein angepinnter wird nie überschrieben, ein offenes Dokument
   kommt nach vorn, die Sicht gilt je Reiter, ein Reiter im Hintergrund hält keinen Viewer.
3. Verweis im Proving Ground öffnet dort, die Zeile ist ohne Reiter unsichtbar.
4. Die Podcast-Ansicht zeigt in beiden Perspektiven denselben Stand für dasselbe Artefakt, eine Grafik hat keine.
5. Wie Schritt 2, je Bereich.

### Was nach jedem Schritt im latest zu sehen ist

1. Im Command Deck in der E-Akte den Chat ein Dokument schreiben lassen und den Verweis anklicken: Das Dokument
   öffnet als Reiter oben in der E-Akte, die Perspektive bleibt.
2. In der E-Akte mehrere Dokumente als Reiter nebeneinander, mit Stecknadel.
3. Dasselbe wie 1 im Proving Ground.
4. Im Artefakt-Reiter des Command Deck die Podcast-Ansicht.
5. Reiter in NDV, JES-Jobs und OpenMetadata.

## Risiken

- **Zwei Stellen mit denselben Reiterregeln** (`ReaderTabs` und der Baustein des Command Deck). Bewusst so, weil
  `ReaderTabs` eng mit dem Zustand der Leseansicht verwoben ist und ohne Fehler nicht angefasst wird. Beide nutzen
  dieselben Bedienelemente (`TabStrip`, `ClosableTab`).
- **Größe von `EakteBrowser`** (rund 1800 Zeilen): Die Dokumentreiter sind der größte Schritt. Zustände, die heute je
  Sitzung gelten (Sicht, Verlauf Zurück und Vor), müssen je Reiter sauber getrennt werden.
- **Fußleiste des Command Deck:** Ihre Werkzeuge hängen an der gezeigten Karte. Steht ein Artefakt-Reiter vorn, zeigt
  sie die Werkzeuge des Artefakts und keine der Verbindung.

## Nachtrag: gebauter Stand (04.12.2026)

Alle fünf Schritte liegen auf develop. Der Architekt hat jeden PR am Diff abgenommen. Dieser Nachtrag hält fest, was
gebaut wurde und wo der Bau vom Plan abweicht.

### Schritte und PRs

| Schritt | Inhalt | PR |
|---|---|---|
| 1 | Artefakt-Reiter im Command Deck, Verteiler | 2090 |
| 2 | E-Akte: Dokumentreiter | 2094 |
| 3 | Proving Ground: Artefakt-Reiter | 2096 |
| 4 | Podcast-Ansicht des Artefakts an allen Orten | 2099 |
| 5 | NDV | 2101 |
| 5 | JES-Jobs | 2104 |
| 5 | OpenMetadata | 2107 |

### Bausteine

- `ui/content/ArtifactPlaces`: der Verteiler hinter `ChatPanel.ArtifactHost`. `open` und `focus` gehen an den Ort der
  offenen Perspektive, `chat` und `changed` an alle.
- `ui/content/ArtifactPane`: die öffentliche Fassade um `ArtifactPage` mit den Sichten Leseansicht, Anhänge, Info und
  seit Schritt 4 Podcast-Ansicht (bei Grafiken ausgeblendet).
- `ui/content/ArtifactPodcast`: die Podcast-Verdrahtung, aus `PageDetailPanel` verschoben.
- `ui/deck/DeckArtifacts` und `ui/deck/DeckArtifactTabs`: der Ort des Command Deck und die Artefakt-Reiter in der
  Kopfzeile eines Bereichs (`DeckBars.HeadTabs`).
- `ui/deck/ArtifactRow`: die Zeile nur für Artefakte, genutzt von der Übersicht (`DeckHome`) und vom Proving Ground.
- `ui/deck/DeckContentTabs`: die Reiterregeln vom 02.12.2026 für Inhalte eines Bereichs, über `TabStrip` und
  `ClosableTab`. Ein Reiter merkt sich nur einen Schlüssel; den Inhalt zeigt der vorhandene Weg des Bereichs.

### Schlüssel der Inhaltsreiter je Bereich

| Bereich | Feld | Schlüssel |
|---|---|---|
| E-Akte | `EakteBrowser.docTabs` | Dokument oder Mappe |
| NDV | `NdvBrowser.sourceTabs` | Ablagepfad Bibliothek/Name.Endung, bei einer Bibliothek ihr Name |
| JES-Jobs | `FtpJobsView.jobTabs` | Kennung des Jobs |
| OpenMetadata | `OpenMetadataView.objectTabs` | voll qualifizierter Name, bei Spalten Tabelle, `#` und Spaltenpfad |

### Entscheidungen des Architekten bei der Abnahme

- **Auch eine Mappe der E-Akte steht im Reiter.** Der wiederverwendbare Reiter folgt der Wahl im Baum, gleich ob
  Dokument oder Mappe. Abschnitt 4 sprach nur von Dokumenten.
- **Fester Reiter für die eigene Fläche.** Abschnitt 2 und Abschnitt 6 hatten eine Lücke: Eine Zeile, in der nur
  Artefakt-Reiter stehen (Übersicht, Proving Ground), bot keinen Weg zurück zur eigenen Fläche. Sie hat jetzt links
  einen festen, nicht schließbaren Reiter („Übersicht“ im Command Deck, „Testprojekt“ im Proving Ground). Er ist nur
  zu sehen, solange ein Artefakt-Reiter offen ist.
- **Proving Ground:** Eine Wahl im Baum holt die eigene Fläche nach vorn (`ArtifactRow.showArea`). Die Suche mit der
  Lupe sucht im vorderen Artefakt, wenn eines vorn steht (`ArtifactRow.shownArtifact`).
- **Rückfall auf die Leseansicht.** Ein Ort meldet über `ArtifactPlaces.Place.available()`, ob er gerade ein Artefakt
  zeigen kann. Kann er es nicht, öffnet der Verweis wie bisher in der Perspektive Space Harvester.

### Verhalten, das man kennen muss

- NDV: Ein Reiter eines Objekts stellt beim Nach-vorn-Kommen auch seine Bibliothek wieder her.
- JES-Jobs: Wird ein Job gelöscht, verschwindet sein Reiter.
- OpenMetadata: Eine noch nicht gelesene Tabelle bekommt ihren Reiter erst, wenn sie gelesen ist. Ein leerer Reiter
  nimmt die Auswahl im Baum zurück, eine spät gelesene Tabelle holt dann nichts nach vorn. Steht das Objekt eines
  Reiters nach „Neu lesen“ nicht mehr im Baum, sagt die Statuszeile, dass es im Baum neu zu öffnen ist.
- Reiter im Hintergrund halten in keinem Bereich einen Viewer oder Inhalt (RAM-Regel).

### Unverändert

Was unter „Was nicht dazugehört“ steht, ist nicht gebaut: Seitenverweise im Chat führen weiter in die Perspektive
Space Harvester, die vorhandenen Reiter in Dateien, FTP-Datasets, BetaView und SQL Lab sowie `ReaderTabs` sind nicht
angefasst. Mission Control bekommt seinen Ort, wenn die Perspektive gebaut wird.
