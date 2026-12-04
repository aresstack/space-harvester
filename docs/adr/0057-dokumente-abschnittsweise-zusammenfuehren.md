# ADR 0057: Zwei Dokumente abschnittsweise zusammenführen

- Status: **Angenommen und umgesetzt** (04.12.2026, gebauter Stand im Nachtrag am Ende). Was nicht Angelos Wortlaut ist, steht in Abschnitt 8 als Entscheidung des
  Architekten.
- Quellen:
  - Angelos Nachricht vom 04.12.2026, 14:05 MEZ: „Gut wäre natürlich auch so eine Art Merge-Tool, dass man irgendwie
    ein Dokument zusammenfügen kann, also beziehungsweise die KI 2 Dokumente zusammenfügen kann. Weil wenn ich das
    zusammenfügen lasse, befürchte ich, dass sie Inhalte vergisst. Deswegen wäre es wahrscheinlich besser, das
    abschnittsweise irgendwie zu machen.“
  - Angelos Antwort vom 04.12.2026, 14:06 MEZ auf die Frage, ob die Ausgangsdokumente bleiben: „Ja, also ich würde
    schon sagen, dass, nur noch das gemeinsame Dokument dann bestehen bleibt, weil sonst wird's einfach zu
    unübersichtlich.“
- Bezüge: [ADR 0045](0045-schreibumgebung-im-chat.md) (Schreibwerkzeuge, Dokument in Abschnitten),
  [ADR 0047](0047-artefakte-des-projekts.md) (Artefakte gehören dem Projekt, Papierkorb),
  [ADR 0053](0053-suche-und-artefakte-als-normale-reiter.md) (Ablage als Baum, Anhänge),
  [ADR 0055](0055-chat-wertet-suchtreffer-parallel-aus.md) (Unteraufträge, Grenze „Parallele Agenten (intern)“).
- Frühere Festlegungen, die bleiben: Das Modell bekommt ein Dokument nie als Ganzes (ADR 0045 §3); KI-Aufrufe immer
  gestreamt; nichts wird gekürzt an das Modell gegeben; keine festen Budgets; etablierte Bausteine statt Eigenbau;
  neue Zahlenfelder in gespeicherten Records machen alte Dateien unlesbar (#1737).
- Tickets: Die Suche in space-harvester am 04.12.2026 ergab kein Ticket zum Zusammenführen von Dokumenten.

## Ausgangslage (develop, 04.12.2026, am Code geprüft)

- Die Schreibwerkzeuge des Chats sind `DocumentChatTools` in der App, nicht Writing4j. Ein Dokument ist dort eine
  flache Liste von Abschnitten mit festen Kennungen (`SectionDocument`: `a1`, `a2`, …). Es gibt `dokument_gliederung`,
  `abschnitt_lesen`, `abschnitt_ersetzen`, `abschnitt_einfuegen`, `abschnitt_loeschen` und weitere, aber kein Werkzeug,
  das zwei Dokumente verbindet.
- Heute müsste das Modell selbst beide Gliederungen lesen, jeden Abschnitt lesen und alles neu schreiben. Ob es dabei
  einen Abschnitt oder einen Satz auslässt, prüft niemand. Angelos Sorge ist also berechtigt.
- Jede Änderung eines Dokuments hängt eine Revision an, nichts wird überschrieben, „Rückgängig“ führt auf den Stand
  davor (`ChatArtifact.Revision`, `ChatArtifactStore.edit` und `undo`).
- Löschen legt ein Artefakt in den Papierkorb. Es steht durchgestrichen in der Liste und ist bis zum nächsten Start
  der App wiederherstellbar (`ChatArtifactStore.delete` und `restore`).
- Ein Werkzeug kann ein Modell über einen Anschluss rufen, den der Chat-Turn stellt. So zeichnet `grafik_zeichnen`
  (`ModelChatTools.Diagrams`). Für Unteraufträge gibt es im Chat-Turn `askSubAgent` (gestreamt), den gemeinsamen
  Vorrat `subAgentPool` mit der Grenze „Parallele Agenten (intern)“ und die Prüfung, ob eine Anfrage ganz in das
  Modell passt (`ChatRoom.left`, `ModelBudget.fit`).
- Writing4j ist die Bibliothek, die Bücher aus Quellen schreibt. Für diese Aufgabe bringt sie zwei fertige Bausteine
  mit, beide ohne Modellaufruf: die Satztrennung `SentenceSegmenter` und `RepeatCheck`. `RepeatCheck.memory(texte)`
  merkt sich die Sätze eines Texts, `repeats(satz)` sagt, ob ein Satz dort schon steht: Ein gemerkter Satz enthält
  mindestens den eingestellten Anteil seiner Inhaltswörter (nach Wortstamm) und jede Zahl, die er nennt. Die App
  hängt schon von `writing4j-core` ab.

## Entscheidung

### 1. Ein Werkzeug, das die Arbeit führt

Neues Schreibwerkzeug `dokumente_zusammenfuehren` mit `ziel` (bleibt bestehen), `quelle` (wird eingearbeitet und danach
entfernt) und wahlweise `titel` (neuer Titel des Ziels). Nicht das Modell entscheidet, welche Abschnitte es liest und
schreibt, sondern das Werkzeug geht alle Abschnitte beider Dokumente der Reihe nach durch. Das Modell bekommt nur die
Teilaufgaben, bei denen wirklich Text zu verbinden ist.

Nur Dokumente des Projekts, keine Bücher und keine Grafiken. Ziel und Quelle müssen verschieden sein.

### 2. Zuordnung: jeder Abschnitt der Quelle genau einmal

Ein Modellaufruf bekommt nur die beiden Gliederungen (Kennung, Ebene, Überschrift, Wortzahl, wie
`dokument_gliederung`), keinen Text. Er antwortet je Abschnitt der Quelle mit einer Zeile: entweder gehört er zu einem
Abschnitt des Ziels, oder er wird ein eigener Abschnitt hinter einem Abschnitt des Ziels.

Das Werkzeug prüft die Antwort: Jede Kennung der Quelle kommt genau einmal vor, jede genannte Kennung des Ziels gibt
es. Stimmt das nicht, bekommt das Modell einmal die Fehler genannt. Stimmt es danach immer noch nicht, werden die
nicht zugeordneten Abschnitte der Quelle unverändert und in ihrer Reihenfolge ans Ende gestellt. So fehlt nie ein
Abschnitt, auch wenn die Zuordnung misslingt.

### 3. Übernehmen ohne Modell, verbinden mit Modell

- Ein Abschnitt des Ziels ohne Partner bleibt unberührt.
- Ein Abschnitt der Quelle ohne Partner wird wörtlich eingefügt, mit seiner Überschrift, ohne Modell.
- Ist bei einem Paar eine Seite leer oder sind beide Texte gleich, wird ohne Modell übernommen.
- Nur bei einem Paar mit zwei verschiedenen Texten schreibt ein Unterauftrag den gemeinsamen Text. Er bekommt genau
  diese Abschnitte, ganz. Passen sie nicht vollständig in eine Anfrage, gibt es keinen Modellaufruf und beide Texte
  stehen unverändert untereinander.

Die Unteraufträge laufen über den vorhandenen Vorrat mit der Grenze „Parallele Agenten (intern)“. Beim Wert 1 laufen
sie nacheinander, das Ergebnis ist dasselbe.

### 4. Der Beleg, dass nichts verloren geht

Nach jedem Unterauftrag prüft das Werkzeug ohne Modell, ob jede Aussage beider Ausgangstexte im gemeinsamen Text
steht:

- Tabellenzeilen, Listenpunkte, Codeblöcke und Verweise auf eingebundene Grafiken müssen wörtlich darin stehen.
- Sätze stehen wörtlich darin, oder `RepeatCheck` findet sie: genug gemeinsame Inhaltswörter und jede Zahl des Satzes.
  Die Grenzen sind die Einstellungen von Writing4j, keine neuen Zahlen.

Fehlt etwas, bekommt der Unterauftrag einmal die fehlenden Aussagen wörtlich genannt. Fehlt danach immer noch etwas,
verwirft das Werkzeug den Text des Modells und stellt beide Ausgangstexte unverändert untereinander.

Damit gilt für jeden Abschnitt eines von dreien: unberührt, wörtlich übernommen, oder verbunden und geprüft. Ein
Zustand „verbunden, aber etwas fehlt“ kann nicht gespeichert werden.

### 5. Ein Schritt, der sich zurücknehmen lässt

- Das Ergebnis wird als eine einzige Revision des Ziels geschrieben. Die berührten Abschnitte sind wie bei jeder
  Änderung der KI markiert. „Rückgängig“ stellt das Ziel wieder her, wie es vorher war.
- Erst nach dem Schreiben geht die Quelle in den Papierkorb (Angelo: nur das gemeinsame Dokument bleibt). Sie ist dort
  bis zum nächsten Start wiederherstellbar.
- Geändert am 04.12.2026 durch [ADR 0058](0058-schreibfreigaben-fuer-artefakte-und-loeschen-mit-bestaetigung.md),
  Abschnitt 5 (Angelo, 14:21 MEZ: jedes Löschen durch die KI braucht eine eigene Bestätigung mit rotem Knopf): Vor dem
  Papierkorb erscheint die rote Bestätigung. Lehnt der Nutzer ab, bleibt die Quelle mit ihren Anhängen erhalten, das
  zusammengeführte Ziel bleibt. Für das Ändern des Ziels gilt die Schreibfreigabe aus ADR 0058, Abschnitt 3.
- Bricht der Nutzer ab oder scheitert ein Aufruf, wird nichts geschrieben und nichts gelöscht.
- In der Ordnung des Nutzers (`ArtifactShelf`) bleibt das Ziel, wo es ist. Die Anhänge der Quelle wandern unter das
  Ziel, sobald die Quelle gelöscht ist. Eingebundene Grafiken bleiben gültig, weil die Prüfung nach Abschnitt 4 ihre
  Verweise wörtlich verlangt.

### 6. Was der Nutzer sieht

- Während der Arbeit zeigt die Werkzeug-Anzeige des Chats den Stand, etwa „Führt zusammen, Abschnitt 3 von 7“.
- Die Antwort des Werkzeugs an das Modell ist der Bericht: je Abschnitt der Quelle eine Zeile, wohin er kam und wie
  (übernommen, verbunden mit n von n Aussagen belegt, untereinander gestellt), dazu die Summen und der Satz, dass die
  Quelle im Papierkorb liegt. Das Modell gibt die Summen in ein bis zwei Sätzen weiter.
- Die Summen stehen als Notiz an der Revision (vorhandenes Feld `note`) und in der Info-Karte des Dokuments in einer
  Zeile „Zusammengeführt“. So ist der Beleg auch später noch da.

### 7. Was nicht dazugehört

- Mehr als zwei Dokumente in einem Aufruf. Drei Dokumente sind zwei Aufrufe.
- Bücher, Grafiken und Wiki-Seiten als Quelle.
- Eine Prüfung durch ein zweites Modell oder über Einbettungen. Die Prüfung bleibt rechnerisch und nachvollziehbar.
- Ein Knopf oder Dialog. Das Werkzeug wird im Chat verlangt, bei eingeschaltetem „Schreiben“.
- Verweise in alten Chat-Antworten auf die entfernte Quelle werden nicht umgeschrieben.
- Änderungen an Writing4j. Die Kopie unter `libs/` bleibt unverändert.

### 8. Entscheidungen des Architekten, nicht Angelos Wortlaut

- Die Quelle wird in das Ziel eingearbeitet, statt ein drittes Dokument anzulegen. Das Ziel behält Kennung, Verlauf,
  Platz in der Ordnung, Anhänge und Podcast, und es bleibt wie verlangt nur ein Dokument.
- „Entfernt“ heißt Papierkorb, wie jedes Löschen eines Artefakts.
- Die Zuordnung über einen Aufruf nur mit den Gliederungen, mit Prüfung und dem Anhängen als Rückfall.
- Der Beleg über `RepeatCheck` und der Rückfall „beide Texte untereinander“.
- Der Bericht in der Antwort des Werkzeugs, an der Revision und in der Info-Karte.

## Grenzen, die man kennen muss

- Die Prüfung ist rechnerisch. Formuliert das Modell einen Satz stark um, erkennt sie ihn nicht wieder. Dann stehen
  beide Texte untereinander, obwohl nichts fehlte. Das ist die sichere Seite.
- Umgekehrt kann ein Satz als belegt gelten, wenn seine Wörter und Zahlen im gemeinsamen Text in einem Satz stehen,
  die Aussage aber abgeschwächt wurde. Das ist selten, aber nicht ausgeschlossen. „Rückgängig“ und der Papierkorb
  bleiben dafür da.
- Der Papierkorb hält nur bis zum nächsten Start der App.
- Zwei Dokumente ohne Überschriften sind je ein einziger Abschnitt. Dann gibt es genau einen Unterauftrag über beide
  Texte, und nur die Prüfung nach Abschnitt 4 schützt.

## Schritte

Ein PR auf develop. Die Teile bauen aufeinander auf und sind einzeln nicht nutzbar.

1. Reine Logik ohne Modell und ohne Oberfläche: Zuordnung prüfen, Zielgliederung bauen, Aussagen prüfen, Rückfälle.
2. Das Werkzeug in `DocumentChatTools` mit dem Anschluss an die Unteraufträge des Chat-Turns, eine Revision,
   Papierkorb, Anhänge umhängen, Anzeige des Stands.
3. Notiz an der Revision und Zeile „Zusammengeführt“ in der Info-Karte.
4. Ein echter Lauf mit einem Modell an zwei erfundenen Dokumenten, mit den Zahlen aus dem Bericht.

### Tests (nur erfundene Daten)

- Zuordnung: fehlende, doppelte und unbekannte Kennung führen zur Nachfrage und danach zum Anhängen. Kein Abschnitt
  der Quelle fehlt im Ergebnis.
- Abschnitte ohne Partner stehen Zeichen für Zeichen gleich im Ergebnis, ohne Modellaufruf.
- Ein Unterauftrag, der einen Satz auslässt, wird einmal nachgefragt. Lässt er ihn wieder aus, stehen beide Texte
  untereinander.
- Eine fehlende Zahl gilt als fehlende Aussage. Tabellenzeile, Listenpunkt und Codeblock müssen wörtlich bleiben.
- Passt ein Paar nicht in eine Anfrage, gibt es keinen Modellaufruf.
- Genau eine neue Revision am Ziel, „Rückgängig“ stellt den alten Stand her. Die Quelle liegt erst nach dem Schreiben
  und nach der roten Bestätigung (ADR 0058) im Papierkorb. Abbruch oder Fehler ändern nichts.
- Die Anhänge der Quelle stehen nach dem Löschen unter dem Ziel. Ohne Bestätigung bleiben Quelle und Anhänge, wo sie
  sind.
- Wert 1 bei „Parallele Agenten (intern)“ ergibt dasselbe Ergebnis wie ein höherer Wert.
- Bücher, Grafiken und zweimal dasselbe Dokument werden mit einer klaren Meldung abgelehnt.

### Was danach im latest zu sehen ist

Im Chat bei eingeschaltetem „Schreiben“ zwei Dokumente zusammenführen lassen: Das Ziel enthält beide Inhalte, die
geänderten Abschnitte sind markiert, die Antwort nennt, wie viele Abschnitte übernommen und verbunden wurden, das
zweite Dokument steht durchgestrichen in der Liste, und die Info-Karte zeigt die Zeile „Zusammengeführt“.

## Risiken

- **Kleine Modelle und die Zuordnung.** Die Antwort ist bewusst eine Zeile je Abschnitt. Scheitert sie trotzdem,
  greift das Anhängen. Die Lehre aus ADR 0054 gilt: zuerst die Ausgabe des Werkzeugs prüfen, nicht Regelsätze
  ergänzen.
- **Dauer.** Viele Paare bedeuten viele Aufrufe. Die Anzeige des Stands und die vorhandene Grenze der Unteraufträge
  sind dafür da, eine eigene Grenze gibt es nicht.
- **Zu viele Rückfälle.** Formuliert ein Modell gern um, stehen viele Abschnitte untereinander. Der echte Lauf in
  Schritt 4 zeigt, wie oft das vorkommt. Erst danach wird entschieden, ob die Anweisung an den Unterauftrag
  nachgeschärft werden muss.

## Nachtrag: gebauter Stand (04.12.2026)

Gebaut und auf develop mit PR 2108, Nachbesserung aus der Abnahme mit PR 2115. Der Architekt hat beide am Code
abgenommen. Den echten Lauf mit einem lokalen Modell an zwei erfundenen Dokumenten hat der Bau-Strang gemeldet: drei
Paare verbunden und alle Aussagen belegt, ein Abschnitt wörtlich übernommen, keiner untereinander gestellt.

- Bausteine: `chat/artifact/DocumentMerge` (Zuordnung, Beleg, Zusammensetzen, ohne Speicher und Oberfläche),
  das Werkzeug in `DocumentChatTools` mit den Anschlüssen `SubTasks` (Unteraufträge des Chat-Turns) und
  `DeleteConsent` (rote Bestätigung nach ADR 0058).
- Die Quelle wird nur gelöscht, wenn sie noch den Stand hat, der eingearbeitet wurde. Wurde sie während des
  Zusammenführens geändert, bleibt sie, und der Bericht sagt das.
- Entscheidungen des Architekten bei der Abnahme zum Platz in der Gliederung:
  - „nach aX“ setzt einen neuen Abschnitt hinter aX und hinter alle direkt folgenden Abschnitte, die tiefer liegen
    als der neue. Unterabschnitte des Ziels bleiben so unter ihrem Elternabschnitt.
  - „vorne“ heißt bei einem Ziel mit Titelzeile (erster Abschnitt auf Ebene 1 und der einzige dort) direkt unter dem
    Titel. Eine Einleitung ohne Überschrift wird dann Text unter dem Titel. Ohne Titelzeile bleibt es bei ganz vorn.
- Die Titelzeile der Quelle (oberste Überschrift ohne Text, gleich dem Titel der Quelle) geht im Titel des Ziels auf
  und wird kein eigener Abschnitt. Der Titel der Quelle steht in der Notiz der Revision.
- Die Zeile „Zusammengeführt“ der Info-Karte folgt „Rückgängig“: Nach dem Zurücknehmen verschwindet sie.
