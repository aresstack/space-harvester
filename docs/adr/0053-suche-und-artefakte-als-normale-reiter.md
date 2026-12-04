# ADR 0053: Suche und Artefakte als normale Reiter, Podcast aus einem Artefakt, Ablage als Baum

- Status: **Angenommen** (03.12.2026). Angelo hat die Idee am 03.12.2026 um 20:13 MEZ beschrieben und um 22:05 MEZ
  einen Plan dafür verlangt. Was nicht sein Wortlaut ist, steht in Abschnitt 6 als Entscheidung des Architekten.
- Quelle, Angelos Nachricht vom 03.12.2026, 20:13 MEZ, in Auszügen:
  - Suche: „Wir haben jetzt für die Suche schon eigene Tabs. Aber wir haben einen eigenen Suchbereich. […] Das ist
    eigentlich unnötig […]. Wir könnten die Suchergebnisse einfach direkt als Tabs anzeigen. […] Und das ist eine
    reine Anzeige. Weil gesucht wird nur oben über die Leiste. Und die Leiste erzeugt jedes Mal einen neuen Tab. Das
    heißt, wir müssen eigentlich keinen extra Suchbereich haben. Sondern können das einfach als regulären Tab in der
    normalen Ansicht anzeigen.“
  - Artefakte: „Dasselbe können wir mit den Artefakten machen. Dann würden die Artefakte auch eine Leseansicht
    kriegen und man könnte sie umschalten in die Podcast-Ansicht und könnten vielleicht sogar Anhänge kriegen und
    Infos. […] Dann könnten wir nämlich an ein Dokument sogar Bilder anhängen oder so als Anhänge.“
  - Ablage: „Der Chat erstellt das einfach, wie er will, so wie es jetzt ist. Und der User kann dann zum Beispiel die
    Bilder, die erstellt wurden, einfach dann da dran mit per Drag and Drop darunter schieben […]. Und er kann
    vielleicht neue Ordner erstellen, um das selber zu sortieren. Das heißt, für den Chat ist es einfach nur so eine
    S3-Geschichte, einfach nur eine flache Hierarchie. Aber der User kann sich das, wie er will, als Baumstruktur
    organisieren, genau wie die Favoriten“.
  - Podcast: „dann kriegt er zum Beispiel meinen Flyer […], der ist dann standardmäßig in der Leseansicht geöffnet,
    wenn ich ihn öffne. Als einfacher Tab neben allen anderen Tabs […]. Und dann kann ich da auch umschalten zu der
    Podcast-Ansicht und dann würde mir quasi daraus aus meinem Dokument, aus meinem Artefakt ein Podcast erstellt
    werden.“
- Bezüge: [ADR 0047](0047-artefakte-des-projekts.md) (wird in §5 „Ordnen“, §6 Punkt 6 und 7 und im Satz „Offene
  Reiter merkt sich weiter der Chat“ geändert), [ADR 0034](0034-favoriten-ordner-als-sammlungen.md) (Ordnerbaum),
  [ADR 0044](0044-buch-als-ueberblick-eines-ordners.md) (Podcast aus dem Buch), [ADR 0027](0027-beobachter-statt-abfragen.md).
- Frühere Festlegungen, die bleiben: Reiterregeln vom 02.12.2026 (Stecknadel, genau ein wiederverwendbarer Reiter,
  Reiter aus Links); jede Suche bekommt einen eigenen Reiter und wird nie überschrieben (02.12.2026); die Wippe
  „Wissensquellen | Artefakte“ und der Schalter „Nach Art gruppieren“ (27.11.2026); nichts ohne Klick; EIN Play-Knopf.

## Ausgangslage (develop, 03.12.2026, am Code geprüft)

| Teil | Klasse | Heute |
|---|---|---|
| Reiter der Mitte | `ui.content.ReaderTabs` | Seiten und Quellenseiten; Stand je Reiter `PageDetailPanel.TabState`, Ort `PageDetailPanel.Place` |
| Reiterzeile | `ui.controls.TabStrip`, `ClosableTab` | von Leseansicht und Suche genutzt |
| Suche | `ui.SearchView` mit `ui.SearchTabs<Parked>` | eigener Bereich `AppContext.Section.SEARCH`, eigene Reiterzeile, Stand je Reiter `SearchView.Parked` (`parked()`, `showParked`) |
| Artefakte | `ui.content.ArtifactTabs`, `ArtifactView` | eigene Mitte (`ContentView.ARTIFACT_MIDDLE`), die der Wippe folgt; offene Reiter je Chat (`ChatArtifactStore.openTabs`) |
| Liste links | `ui.ArtifactList` | flache `JList` je Projekt, Schalter „Nach Art gruppieren“ |
| Ansichten oben | `PageDetailPanel` mit `PillTabs` | Leseansicht, Podcast-Ansicht, Anhänge, Info, Export; je Art des Orts eine Karte (Seite, Quellenseite, Bereich) |
| Podcast aus Markdown | `PagePodcasts.Book`, `Workspace.bookPodcast*`, `PodcastControl.Source`, `AreaSummaryView.renderBook` | Erklär-Podcast aus dem Buch eines Ordners, erzählte Teile gelb, nie Erzähltes grau |
| Ordnerbaum | `ui.FavoritesView` auf `FolderTree<E>`, Ablage `Favorites` (`favorites.json`) | Ordner, Ziehen mit Einfügemarke, „Verschieben nach …“, F2, Entf |

## Entscheidung

### 1. Eine Reiterzeile, drei Arten von Reitern
In der Mitte gibt es nur noch die Reiterzeile von `ReaderTabs`. Sie trägt Seiten, Artefakte und Suchen
nebeneinander. Es entsteht keine zweite Reiterlogik, kein zweiter Podcast-Ablauf und kein zweiter Baum; vorhandener
Code wird verschoben.

- **Seite** (wie heute): Stecknadel, genau ein wiederverwendbarer Reiter.
- **Artefakt**: verhält sich wie eine Seite, mit allen Reiterregeln. Technisch eine dritte Art von
  `PageDetailPanel.Place` neben Seite und Quellenseite. Der Ort trägt Projekt und Kennung, damit ein Reiter sein
  Artefakt auch nach einem Projektwechsel zeigt (`ChatArtifactStore.readInProject`).
- **Suche**: nie wiederverwendbar, nie überschrieben, ohne Stecknadel. Ihr Stand ist `SearchView.Parked`.

### 2. Artefakt als Reiter mit denselben Ansichten wie eine Seite
`PageDetailPanel` bekommt für den Artefakt-Ort eine eigene Karte, so wie es heute Quellenseite und Bereich als Karten
hat. Die Karten liegen in einer neuen Klasse `ArtifactPage`, damit `PageDetailPanel` nicht weiter wächst. Die
Symbolleiste oben ist dieselbe wie bei der Seite.

- **Leseansicht** (Standard beim Öffnen): die vorhandene `ArtifactView` unverändert (Abschnitte, Bearbeiten,
  Zitieren, Zeichnen, Auflagen des Buchs).
- **Podcast-Ansicht**: siehe Abschnitt 3.
- **Anhänge**: die Grafiken, die das Dokument einbettet (`GraphicReferences`), zum Öffnen als Reiter. Ab Schritt 4
  dazu die Artefakte, die im Baum unter dem Dokument hängen.
- **Info**: Art, Titel, Kennung, Stand, Auflagen, angelegt, geändert, erzeugender Chat.
- **Untere Leiste**: Rückgängig, Löschen und die Ausgabeformate, verschoben aus `ArtifactTabs`.
- Die eigene Artefakt-Mitte entfällt. `ArtifactTabs` behält nur die Export-Reiter unter „Export“.
- Die Wippe links schaltet nur noch die Seitenleiste um, nicht mehr die Mitte. Ein Klick in der Liste öffnet im
  wiederverwendbaren Reiter, Mittelklick und „In neuem Reiter öffnen“ in einem angepinnten. Steht das Artefakt schon
  in einem Reiter, kommt dieser nach vorn.
- Offene Reiter gehören dem Fenster, nicht mehr dem Chat. Ein Chatwechsel schließt und öffnet keine Reiter.
  `ChatArtifactStore.openTabs/rememberTabs` werden für die Mitte nicht mehr gelesen; die Dateien bleiben liegen.
- `ChatPanel.ArtifactHost` wird von den Reitern bedient: `open` bringt den Reiter nach vorn, `focus` ist das Artefakt
  im vorderen Reiter, `changed` aktualisiert einen offenen Reiter. Ist das Artefakt nicht offen, öffnet sich nichts
  von selbst: Verweis in der Antwort, Zahl an „Artefakte“ und Statuszeile bleiben wie in ADR 0047 §6 Punkt 8.
- Verlauf: Ein Artefakt-Ort steht im Verlauf wie eine Seite. Ein gelöschtes Artefakt wird bei Zurück/Vor
  übersprungen.

### 3. Podcast aus einem Artefakt
- Der vorhandene Ablauf für das Buch wird verallgemeinert, nicht kopiert: `PagePodcasts.Book` wird zu einem
  Schriftstück mit Ablagebereich, Kennung, Titel und Markdown; das Buch ist ein Fall davon und behält seinen
  Schlüssel (`book:` + Ordner), damit vorhandene Buch-Podcasts gültig bleiben. Dokumente bekommen den Bereich
  `artifact:` mit Projekt und Kennung.
- Die Podcast-Quelle des Buchs (`PodcastControl.Source<Book>` aus `AreaSummaryView.Actions`) und die Darstellung in
  erzählten Teilen (`renderBook`, gelb und grau über `SummaryReport`) werden in eine eigene Klasse verschoben und von
  Bereich und Artefakt gemeinsam genutzt.
- Ein Buch-Artefakt nutzt den Podcast seines Ordners (derselbe Schlüssel), es entsteht kein zweiter.
- Der Podcast eines Artefakts ist ein lokales Artefakt im Sinn von ADR 0047 §3: nicht versioniert, neu erzeugen
  überschreibt. Ändert sich das Dokument, gilt er als veraltet (vorhandener Vergleich der Eingabe in
  `PagePodcasts.podcast`). Wird das Artefakt endgültig gelöscht, wird sein Podcast gelöscht
  (`Workspace.deletePagePodcast`).
- Erzeugt wird nur auf Klick auf den einen Play-Knopf; der KI-Aufruf streamt wie bisher.
- Eine Grafik hat keinen Sprechtext. Ihre Podcast-Ansicht ist nicht wählbar.

### 4. Suche als Reiter, der Suchbereich entfällt
- `ReaderTabs` bekommt neben dem Seitenstand einen zweiten Stand für Suchreiter und nimmt dafür `park`/`show` so
  entgegen, wie `SearchTabs` es heute tut. `SearchTabs` entfällt; seine Regeln und Tests ziehen um.
- `SearchView` bleibt eine Instanz und wird nicht umgebaut. Ihre Fläche zieht in die Mitte von `ContentView`
  (`middleDeck`, an die Stelle der frei gewordenen Artefakt-Mitte). Steht ein Suchreiter vorn, zeigt die Mitte die
  Trefferliste; die Symbolleiste der Seite ist dann wie heute bei der Artefakt-Mitte ausgeblendet.
- Gesucht wird nur über die Leiste oben; jede Suche öffnet einen neuen Suchreiter vorn. „+“ öffnet einen leeren
  Seitenreiter. Einen leeren Suchreiter gibt es nicht mehr.
- Ein Klick auf einen Treffer öffnet die Seite im wiederverwendbaren Seitenreiter, Mittelklick in einem angepinnten.
  Der Suchreiter bleibt stehen.
- `AppContext.Section.SEARCH` verliert Fläche und Knopf. Alles, was heute an „Suche ist vorn“ hängt, hängt danach an
  „ein Suchreiter ist vorn“: Bereich der Suche aus der Auswahl links und umgekehrt, Trefferliste für den Chat mit
  der Seiten-Pille, Aktionen, Statuszeile und Vorschau-Pfeil der Suche, Verlauf (`WorkspaceLocation.Search`).
  Zurück/Vor zu einer Suche bringt den Reiter nach vorn, der sie zeigt (`Parked.shows`), sonst öffnet sie in einem
  neuen Suchreiter.
- Die Konstante `SEARCH` bleibt bestehen, solange Tastenkürzel-Nummern und gespeicherter Zustand an der Reihenfolge
  hängen. Ihr Kürzel setzt den Fokus in die Suchleiste oben.

### 5. Ablage als Baum, für den Chat flach
- Die Artefakte bleiben flach in `ChatArtifactStore`. Der Record `ChatArtifact` bekommt kein Feld (#1737). Die
  Werkzeuge der KI sehen keine Ordner.
- Die Ordnung des Benutzers steht in einer eigenen Datei je Projekt neben den Artefakten (`artifact-tree.json`),
  verwaltet von einer neuen Klasse `ArtifactShelf` nach dem Muster von `Favorites`: Ordner mit Namen und Kindern,
  Einträge mit der Kennung eines Artefakts und Kindern.
- Ein Artefakt ohne Eintrag steht oben in der obersten Ebene, neueste zuerst. So erscheint alles, was der Chat
  anlegt, ohne dass der Baum geschrieben wird.
- Die Seitenleiste zeigt den Baum über `FolderTree<E>`, denselben Baustein wie die Favoriten: Ziehen mit
  Einfügemarke, „Verschieben nach …“, F2, Entf, „Neuer Ordner“ im `SideFoot`. Neu am Baustein ist nur, dass ein
  Eintrag (ein Dokument) Kinder tragen darf.
- Ein Artefakt unter einem Dokument ist dessen Anhang und steht im Reiter „Anhänge“ des Dokuments. Der Text des
  Dokuments ändert sich dadurch nicht.
- Ordner löschen fragt bei Inhalt nach und löscht nur den Ordner; die Artefakte darin rücken eine Ebene hoch.
  Artefakt löschen bleibt wie heute; seine Kinder rücken hoch.
- Zieht ein Chat mit seinen Artefakten in ein anderes Projekt (`moveToProject`), ziehen die Einträge mit den neuen
  Kennungen mit; Ordner werden nicht mitgenommen.
- Der Schalter „Nach Art gruppieren“ bleibt. An: die Liste nach Art wie heute. Aus: der Baum (bisher: eine Liste,
  neueste zuerst). Der Filter der Seitenleiste filtert in beiden nach dem Titel.

### 6. Entscheidungen des Architekten, nicht Angelos Wortlaut
1. Artefakt als Art von `Place` in `PageDetailPanel`, Suche als eigener Stand in `ReaderTabs` (Abschnitt 1). Grund:
   Das Artefakt braucht dieselbe Symbolleiste wie die Seite, und die hängt an `PageDetailPanel`; die Suche braucht
   sie nicht.
2. Offene Reiter gehören dem Fenster (Abschnitt 2). Mit einer gemeinsamen Reiterzeile kann ein Chatwechsel keine
   Reiter mehr austauschen.
3. Die KI öffnet von selbst keinen Reiter (Abschnitt 2); das setzt ADR 0047 §6 Punkt 8 fort.
4. Ein Buch-Artefakt teilt den Podcast seines Ordners; der Podcast eines Artefakts ist lokal und wird
   überschrieben (Abschnitt 3).
5. Kein leerer Suchreiter, kein Knopf „Suche“ mehr (Abschnitt 4). Angelo: „gesucht wird nur oben über die Leiste“.
6. Eigene Datei für den Baum, Unsortiertes oben, Löschen eines Ordners löscht nie Artefakte, „Nach Art gruppieren“
   schaltet zwischen Liste und Baum (Abschnitt 5).
7. Symbole der Reiterarten, Wortlaute von Tooltips und leeren Zuständen und die Felder der Info-Karte legt der
   UX-Strang fest. Bilder mit erfundenem Inhalt gehen vor jedem Merge an ihn.

Nicht Teil dieses ADR: Ziehen aus dem Artefakt-Baum in den Chat, Bilder aus Dateien als Anhang hochladen, ein
Podcast über mehrere Suchtreffer ohne Schriftstück dazwischen. Der individuelle Podcast entsteht über das
Schriftstück: im Chat suchen, schreiben lassen, als Reiter öffnen, Podcast-Ansicht.

## Umsetzung

Ein Strang baut alle Schritte nacheinander, weil sie dieselben Klassen ändern (`ReaderTabs`, `ContentView`,
`MainWindow`, `Explorer`). Jeder Schritt ist ein PR auf develop und wird bei grünem Lauf gemergt.

| Schritt | Inhalt | Geänderte Klassen | Hängt ab von |
|---|---|---|---|
| 1 | Artefakt als Reiter mit Leseansicht, Anhängen, Info, unterer Leiste; Artefakt-Mitte entfällt | `PageDetailPanel.Place`/`TabState`, neu `ArtifactPage`, `ReaderTabs`, `ContentView`, `ArtifactTabs`, `ChatPanel.ArtifactHost`, `Explorer`, `ArtifactList`, `MainWindow`, `WorkspaceLocation` | nichts |
| 2 | Podcast-Ansicht des Artefakts | Core: `PagePodcasts` (Schriftstück statt nur Buch); App: `Workspace`, neu gemeinsame Podcast-Quelle und Teile-Darstellung aus `AreaSummaryView`, `ArtifactPage`, `LocalArtifacts` | 1 |
| 3a | Suchreiter in der gemeinsamen Reiterzeile, Trefferliste in der Mitte | `ReaderTabs`, `SearchView`, `SearchTabs` (entfällt), `ContentView`, `MainWindow` | 1 |
| 3b | Knopf und Fläche des Suchbereichs entfernen, Kürzel auf die Suchleiste | `MainWindow`, `AppContext`, `ContentView`, Chat (`searchFront`) | 3a |
| 4 | Ablage-Baum mit Ordnern und Drag & Drop, Anhänge aus dem Baum | neu `ArtifactShelf`, `FolderTree`, `Explorer`, `ArtifactList`, `ArtifactPage`, `ChatArtifactStore.moveToProject` (nur Meldung der neuen Kennungen) | 1 |

Schritt 1 und 2 sind getrennt, damit der Umzug der Reiter ohne Core-Änderung gemergt werden kann; Schritt 2 folgt
sofort, weil er Angelo den Podcast bringt.

### Tests je Schritt
1. `ReaderTabs`: Artefakt öffnen, wiederfinden, anpinnen, Hintergrund, Projektwechsel; `ContentViewTest`,
   `ArtifactTabsTest`, `ExplorerArtifactsTest` angepasst; Chatwechsel lässt Reiter stehen.
2. Core: Schlüssel des Buchs unverändert, Schlüssel des Dokuments je Projekt und Kennung, veraltet nach Änderung.
   App: Podcast-Ansicht mit Ersatz-Quelle, Grafik ohne Podcast-Ansicht, Löschen räumt den Podcast ab.
3. Die Tests von `SearchTabs` ziehen zu `ReaderTabs`; Suche überschreibt keinen Reiter; Treffer öffnet Seitenreiter;
   Bereichskopplung, Chat-Trefferliste und Verlauf mit Suchreiter vorn.
4. `ArtifactShelf`: Laden, Unsortiertes, Verschieben, Ordner löschen, unbekannte Kennungen, Umzug; Baum in der
   Seitenleiste mit Ziehen unter ein Dokument; Reiter „Anhänge“.

### Was nach jedem Schritt im latest zu sehen ist
1. Links „Artefakte“, ein Schriftstück anklicken: Es steht als Reiter neben den Seiten in der Leseansicht, mit
   Anhänge und Info oben. Die Wippe schaltet die Mitte nicht mehr um.
2. Im Artefakt-Reiter auf Podcast-Ansicht schalten und Play drücken: Der Podcast entsteht aus dem Schriftstück, der
   erzählte Teil ist gelb.
3. Oben suchen: Die Treffer stehen als Reiter neben Seiten und Artefakten. Den Knopf und den Bereich „Suche“ gibt es
   nicht mehr.
4. Links „Artefakte“: Ordner anlegen, Artefakte hineinziehen, eine Grafik unter ein Schriftstück ziehen; sie steht
   dann in dessen Reiter „Anhänge“.

## Risiken

- **Umfang von `PageDetailPanel` und `MainWindow`.** Beide sind groß und tragen viele Kopplungen. Deshalb eigene
  Klasse `ArtifactPage`, getrennte Schritte 3a und 3b, und in 3a bleibt `SearchView` unverändert.
- **Kopplungen an „Suche ist vorn“** (Bereich links, Chat, Verlauf, Statuszeile). In 3a wird nur die Bedingung
  ersetzt, nicht das Verhalten. Jede Kopplung bekommt einen Test, bevor in 3b Knopf und Fläche wegfallen.
- **Reiterregeln vom 02.12.2026.** Artefakte dürfen die Regeln für Seiten nicht verändern, Suchen dürfen nie den
  wiederverwendbaren Reiter belegen. Abgesichert über die vorhandenen und die umgezogenen Tests.
- **Vorhandene Buch-Podcasts.** Ändert sich ihr Schlüssel oder ihre Eingabe, gelten sie als veraltet. Der Test in
  Schritt 2 hält beides fest.
- **`FolderTree` mit Kindern unter Einträgen.** Die Favoriten dürfen sich dadurch nicht ändern; die Erweiterung ist
  eine Eigenschaft des Modells, Standard wie bisher.
- **Gespeicherter Zustand.** Zuletzt gezeigter Bereich „Suche“ und je Chat gemerkte Artefakt-Reiter aus alten
  Profilen müssen ohne Fehler gelesen und ignoriert werden.
- **Andere Stränge.** Seiten-Pille und Anhänge im Chat sowie Drag & Drop Baum → Chat ändern `ChatPanel` und
  `Explorer`. Der Bau-Strang holt develop vor jedem Schritt und meldet Überschneidungen dem Architekten.

## Nachtrag (04.12.2026, nach dem Bau)

- **Ein PR statt drei für 3a, 3b und 4.** Die Schritte stehen gemeinsam in PR 2053, ein Commit je Schritt. Grund:
  Angelo wartete auf den Umbau, und der App-Testlauf war wegen eines Speicherlecks rot. So war nur ein CI-Lauf nötig.
  Der Architekt hat zugestimmt.
- **Vorübergehend leerer Suchreiter (nur 3a).** Zwischen 3a und 3b legte ein Aufruf des Bereichs „Suche“ ohne
  Suchreiter einen leeren Suchreiter „Suche“ an, den die nächste Suche übernahm. Mit 3b ist das entfallen: Ohne
  Suchreiter bleibt die Seitenansicht, und das Suchfeld bekommt den Fokus.
- **Laufende Suche und Reiterwahl (`SearchTabHost`).** Die Suchansicht gibt es einmal. Ihr Stand gehört dem
  zuletzt vorderen Suchreiter und läuft weiter, wenn ein Seitenreiter nach vorn kommt. Ein Wechsel auf einen anderen
  Suchreiter parkt den Stand des bisherigen und zeigt den gemerkten des neuen. Eine neue Suche öffnet immer einen
  neuen Suchreiter. Sie überschreibt nie den wiederverwendbaren Seitenreiter und nie einen Suchreiter mit Treffern.
- **Speicherleck.** App-weite Zuhörerlisten (`AppTimeouts`, `TerminalSettings`, `ToolSymbols`,
  `SystemFunctionsStore`, `NdvAccessRules`, `ArtifactShelf`) hielten jedes Hauptfenster fest. Ihre Zuhörer halten
  den Empfänger jetzt nur schwach (`WeakListeners`). Die Schreibmarke der Seitenansicht blinkt nur noch mit Fokus.
