# ADR 0055: Der Chat wertet Suchtreffer je Quelle parallel aus

- Status: beschlossen, Bau freigegeben (Angelo, 04.12.2026, 03:19 bis 03:22 MEZ)
- Datum: 04.12.2026
- Bezug: [ADR 0033](0033-wissen-des-chats-per-verweis-und-werkzeug.md) (Nachtrag 13: Unteragenten und „Parallele
  Agenten (intern)“), [ADR 0031](0031-thematische-update-zusammenfassung.md) und
  [ADR 0034](0034-favoriten-ordner-als-sammlungen.md) (Zusammenfassen), PR 2045 (paralleles Lesen beim
  Zusammenfassen)

## Die Aufgabe

Angelo, 04.12.2026, 03:19 bis 03:22 MEZ:

- „Wenn ich was suche, habe ich das Gefühl, das dauert extrem lange und ich habe das Gefühl, der macht alles
  nacheinander. […] Wir haben an so vielen Stellen parallele KI-Aufrufe gemacht. Warum können wir das nicht im Chat
  machen?“
- „Außerdem habe ich das Gefühl, dass bei den Zusammenfassungen von Seiten oder beim Podcast die Inhalte viel besser
  zusammengefasst werden als im Chat. […] Ich glaube, da hat jeder Thread nur eine Quelle und fasst die zusammen. […]
  Könnte man dieses Prinzip nicht im Grunde übernehmen für den Chat?“
- „Wenn er nur eine Quelle findet, dann kann er die selber lesen. […] Meistens sind es eher 2, das heißt, das wird
  sowieso schon parallel. Und außerdem sollte man […] einstellen können, die maximale Anzahl, weil eventuell kann man
  ja nicht mehrere parallel. […] 1 würde natürlich bedeuten, dass er tatsächlich keine neuen Threads verwendet. […]
  Du kannst es aber per Default auch einfach auf 32 stellen.“

## Wie es heute arbeitet (im Code belegt)

**Zusammenfassen und Podcast.** `ThematicSummarizer` teilt die Seiten in Teile, jeder Teil ist eine eigene Anfrage
mit einer einzigen Aufgabe, bis `ai.parallel` Anfragen laufen zugleich, danach wird stufenweise zusammengeführt. Seit
PR 2045 werden auch die Seiten selbst parallel gelesen. Der Podcast erzählt diese Zusammenfassung. Angelos Eindruck
stimmt also im Kern: Jede Anfrage sieht nur ihren Teil und hat nur eine Aufgabe.

**Chat.** Ein einziges Modell führt die ganze Recherche über Werkzeugrunden (`ChatTurn.round` und `runTools`):

1. Die Suchwerkzeuge `im_bereich_suchen` und `wissensquellen_durchsuchen` (`ChatTools.search`, `appSearch`) liefern
   je Treffer nur eine Zeile „Kennung | Titel | Quelle“. Den Inhalt kennt das Modell danach noch nicht.
2. In beiden läuft zuerst die Suche der Suchleiste ganz durch (`barResults`), erst danach beginnt die progressive
   Suche (`ranked`), die bis zu ihrem Ende wartet, längstens `SEARCH_SECONDS` (60).
3. Zum Lesen hat das Modell zwei Wege. `seite_lesen` holt den Volltext in die Anfrage des Chat-Modells. Die Rollen
   verlangen genau das („lies die vielversprechendsten Treffer im Volltext mit seite_lesen“, `AGENT_PROMPT` und
   `AGENT_APP_SEARCH_PROMPT`). Liest das Modell je Runde eine Seite, kostet jede Seite eine eigene Runde, und jede
   Runde schickt den ganzen gewachsenen Verlauf samt aller schon gelesenen Volltexte neu.
4. Der zweite Weg ist das Prinzip, das Angelo meint, und es ist seit dem 24.11.2026 im Chat vorhanden
   (ADR 0033, Nachtrag 13): `treffer_auswerten`. Je Kennung liest ein Unteragent die Seite ganz oder gar nicht
   (`ChatTurn.evaluateOne`, Angelos Regel vom 02.12.2026), gibt sie für die KI frei, vergibt die Quellennummer und
   liefert in einer eigenen gestreamten Anfrage nur ihren Beitrag zur Frage. Höchstens „Parallele Agenten (intern)“
   laufen zugleich; der Wert steht im Dreieck-Menü der Chat-Leiste, Vorgabe 32 (`ChatPanel.AGENTS_DEFAULT`).
5. Dieser Weg ist freiwillig. Die Rolle sagt nur „nutze das, wenn eine Suche mehrere vielversprechende Treffer
   liefert“ (`AGENT_EVALUATE_PROMPT`). Ob es geschieht, entscheidet das Modell.
6. Mehrere Werkzeugaufrufe laufen nur dann gleichzeitig, wenn das Modell sie in einer Runde schickt
   (`runTools`). Jeder Aufruf von `treffer_auswerten` und jede Runde legt dabei einen eigenen Pool an; die Grenze
   gilt also je Aufruf, nicht je Frage.
7. Die Websuche macht es dagegen fest: `browser_open_many` wertet jede geladene Seite ohne Zutun des Modells mit
   einem Unteragenten aus (`pageEvaluator`, `ChatTurn.evaluatePage`).

**Nicht belegt.** Wie oft das Modell auf Angelos KI-Server `treffer_auswerten` tatsächlich aufruft und welcher
Anteil der Wartezeit auf die Suche, auf die Modellrunden und auf das Lesen entfällt. Das zeigt nur ein Lauf mit
echtem Modell. Der Plan hängt davon nicht ab: Er nimmt dem Modell die Entscheidung ab.

## Entscheidung

Soweit nicht anders genannt, sind es Entscheidungen des Architekten.

1. **Die Suchwerkzeuge werten ihre Treffer selbst aus.** `im_bereich_suchen` und `wissensquellen_durchsuchen`
   übergeben ihre Treffer direkt an die vorhandene Auswertung (`evaluateOne`), so wie es die Websuche schon tut. Das
   Modell bekommt je Treffer die Zeile wie bisher und darunter den Beitrag der Seite zur Frage samt Quellennummer.
2. **Eine Quelle liest der Chat selbst, ab zwei Quellen je Quelle ein Teilauftrag** (Angelo). Liefert ein
   Suchaufruf genau einen neuen Treffer, bleibt es bei der Zeile, und das Modell liest die Seite mit `seite_lesen`.
3. **Die Grenze ist „Parallele Agenten (intern)“, Vorgabe 32** (Angelo: einstellbar, Standard 32). Der Wert ist
   vorhanden und bleibt, wo Angelo ihn am 24.11.2026 hingelegt hat: im Dreieck-Menü der Chat-Leiste. Es entsteht
   kein zweiter Regler.
4. **Der Wert 1 heißt: keine Teilaufträge** (Angelo). Die Suchwerkzeuge liefern dann nur Zeilen, das Modell liest
   selbst, und `treffer_auswerten` samt seinem Satz in der Rolle entfällt, weil es bei 1 nichts gleichzeitig tun
   kann.
5. **Die Grenze gilt je Frage.** Alle Teilaufträge einer Frage teilen sich einen Pool in `ChatTurn`, auch wenn das
   Modell mehrere Suchen in einer Runde schickt. Sonst liefen bei drei Suchen dreimal so viele Anfragen wie
   eingestellt, und Angelos Grund für die Grenze („eventuell kann man ja nicht mehrere parallel“) wäre verfehlt.
6. **Je Suchaufruf höchstens eine Welle.** Ausgewertet werden die Treffer in der Reihenfolge der Liste, höchstens
   so viele, wie gleichzeitig laufen dürfen. Weitere Treffer bleiben Zeilen mit dem Vermerk „nicht ausgewertet“; das
   Modell kann sie mit `treffer_auswerten` nachholen. So kostet ein Suchaufruf höchstens die Dauer einer
   Auswertung mehr, und es braucht keine neue feste Zahl.
7. **Keine Seite wird in einer Frage zweimal ausgewertet.** Der Suchagent sucht in mehreren Runden mit wechselnden
   Begriffen, die Treffer überschneiden sich. `ChatTurn` merkt sich je Seite und Fragetext den Beitrag, auch während
   er noch entsteht. Ein schon ausgewerteter Treffer steht in der neuen Liste nur mit seiner Quellennummer.
8. **Worauf geprüft wird.** Beide Suchwerkzeuge bekommen das optionale Argument `frage`, wortgleich zu
   `treffer_auswerten`: leer gilt die Frage des Nutzers. So kann das Modell bei einer Nachfrage im Gespräch eine
   Frage mitgeben, die für sich allein verständlich ist.
9. **Was bleibt, wie es ist.** Eine Seite geht ganz oder gar nicht an den Teilauftrag; passt sie nicht, steht das
   in der Liste, und das Modell liest sie selbst. Freigegeben wird nur, was an das Modell ging. Stopp bricht alle
   Teilaufträge ab. Fehler des KI-Dienstes wiederholt `RetryingAiChat` wie bei jeder Anfrage. `seite_lesen` bleibt
   der Weg zum Volltext und wird nicht auf Teilaufträge umgeleitet: Wer nach der Auswertung eine Seite liest, will
   die Einzelheiten.
10. **Anzeige.** Solange Teilaufträge laufen, zeigt die Blase über den vorhandenen Weg (`ToolProgress`) die
    konkrete Tätigkeit: „Wertet n Treffer aus, i von n fertig“.
11. **Die Rollen sagen, was jetzt gilt.** `AGENT_PROMPT`, `AGENT_APP_SEARCH_PROMPT` und die Beschreibungen der
    Suchwerkzeuge nennen, dass die Treffer schon ausgewertet zurückkommen und `seite_lesen` für Einzelheiten und für
    nicht ausgewertete Seiten da ist.
12. **Suchleiste und progressive Suche laufen gleichzeitig** (Beleg und Umbau des Baustrangs): Beide hängen nur an
    der Anfrage. Stopp bricht alle laufenden Suchen einer Runde ab, nicht nur die zuletzt gestartete.

## Was sich dadurch ändert

- Nach einer Suche kennt das Modell den Inhalt der Treffer, ohne dafür eigene Runden zu brauchen. Die Volltexte
  liegen nicht mehr im Verlauf des Chat-Modells, sondern nur ihr Beitrag zur Frage. Jede Seite wird von einer Anfrage
  gelesen, die nur diese Seite und nur diese Frage kennt. Das ist das Prinzip der Zusammenfassungen.
- Es gehen mehr Seiten an das Modell als bisher, weil nicht mehr das Modell nach dem Titel auswählt. Entsprechend
  werden mehr Seiten für die KI freigegeben, und der KI-Dienst bekommt mehr Anfragen. Wem das zu viel ist oder wessen
  Dienst nicht gleichzeitig arbeitet, stellt den Wert herunter.

## Was nicht dazugehört

- Die Trefferliste, die bei offener Suche mit der Seiten-Pille mitgeht, wird nicht vorab ausgewertet. Sie kann
  sehr lang sein und gehört nicht zu jeder Frage; `treffer_auswerten` bleibt dafür.
- Die Werkzeugsätze des Command Deck (FTP, JES, NDV, BetaView) bedienen eine sichtbare Ansicht und bleiben
  nacheinander.
- Die Wartezeit der progressiven Suche selbst (`SEARCH_SECONDS`) wird nicht angefasst.

## Schritte

1. **Bau** im Strang „Chat-Suche parallel ausführen“: gemeinsamer Pool und Merker in `ChatTurn`, Übergabe der
   Treffer aus den Suchwerkzeugen (über `withSubAgents`, als Trefferliste und nicht aus dem Text gelesen), Argument
   `frage`, Rollen, Anzeige, Punkt 12. Tests mit einem KI-Ersatz: ein Treffer ohne Teilauftrag, ab zwei Treffern je
   Treffer einer, Grenze je Frage auch bei mehreren Suchen einer Runde, Wert 1 ohne Teilaufträge und ohne
   `treffer_auswerten`, keine zweite Auswertung derselben Seite, zu große Seite nur als Vermerk, Stopp.
2. **Abnahme mit echtem Modell** (Architekt nimmt ab): erfundene Wissensquelle, deren Antwort Angaben aus
   mindestens drei Seiten braucht. Die Antwort nennt alle Angaben mit Quellennummern; gemeldet werden die Zahl der
   Runden des Chat-Modells und die Dauer, einmal mit dem Wert 1 und einmal mit 32.

## Nachtrag vom 04.12.2026: Bau und Abnahme

Gebaut in PR 2071 und PR 2074 (Strang „Chat-Suche parallel ausführen“), ohne Abweichung von der Entscheidung. Zwei
Punkte kamen bei der Abnahme hinzu, beides Entscheidungen des Architekten:

13. **Die Trefferliste hält sich an den Platz der Anfrage.** Die erste Fassung der Entscheidung ließ offen, was
    geschieht, wenn die Beiträge einer Welle nicht in die Anfrage des Chat-Modells passen. Wie jedes Werkzeug richtet
    sich die Liste nach `ChatRoom.chars()`: Zeilen und Vermerke gehen immer mit, Beiträge in der Reihenfolge der
    Treffer nur ganz und solange sie passen. Die übrigen tragen den Vermerk, dass sie ausgewertet sind und mit
    `treffer_auswerten` abgerufen werden; der Merker liefert sie dann ohne neue KI-Anfrage. Ein Beitrag wird nie
    gekürzt.
14. **Der Merker behält nur Gelungenes.** Gemerkt bleiben ein Beitrag und der Vermerk, dass eine Seite nicht ganz in
    eine eigene Anfrage passt. Eine gescheiterte oder abgebrochene Auswertung und ein Vermerk ohne KI-Anfrage (nicht
    verfügbar, nicht gespeichert, Freigabe gescheitert) bleiben nicht; eine spätere Suche derselben Frage behandelt
    die Seite wieder als neu.

**Lauf mit echtem Modell** (`ChatSearchParallelLiveTest`, gemma4:12b über Ollama, Kontextlänge 32768, erfundene
Quelle mit drei Seiten, deren Angaben die Antwort alle braucht; je Wert ein Lauf):

| „Parallele Agenten (intern)“ | Runden des Chat-Modells | Teilaufträge | Dauer | Antwort |
|---|---|---|---|---|
| 1 | 14 | 0 | 122 s | unvollständig, die Leitung fehlt |
| 32 | 4 | 4 | 84 s | alle drei Angaben mit Quellennummern |

Das belegt, dass der Weg trägt. Es ist je Wert ein einzelner Lauf mit einem kleinen lokalen Modell und sagt nichts
über die Wartezeiten auf einem anderen KI-Dienst. Die Zahl der Teilaufträge ist höher als die der Seiten, die die
Antwort braucht, weil jeder Treffer der Welle ausgewertet wird.

Ein zweiter Lauf mit Werkzeugprotokoll hat die Ursache beim Wert 1 belegt: Das Modell hat die langen Kennungen
der Treffer beim Abschreiben verfälscht, `seite_lesen` hat die unbekannten Kennungen zu Recht abgelehnt. In diesem
Lauf brauchte der Wert 1 elf Runden und 159 s, der Wert 32 zwei Runden mit vier Teilaufträgen. Mit Teilaufträgen
muss das Modell die Kennungen nach der Suche nicht mehr abschreiben.
