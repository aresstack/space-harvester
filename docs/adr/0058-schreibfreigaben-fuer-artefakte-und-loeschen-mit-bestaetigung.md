# ADR 0058: Schreibfreigaben für Artefakte und Löschen nur mit Bestätigung

- Status: **Angenommen und umgesetzt** (04.12.2026, gebauter Stand im Nachtrag am Ende). Was nicht Angelos Wortlaut ist, steht in Abschnitt 8 als Entscheidung des
  Architekten.
- Quellen:
  - Angelos Nachricht vom 04.12.2026, 14:16 MEZ: „der Normalfall ist, dass er ein Dokument ändert. […] Der Sinn ist ja
    gerade, dass wir ein langes Dokument erstellen können, was fortlaufend geändert wird.“
  - Angelos Nachricht vom 04.12.2026, 14:19 MEZ: „Dazu braucht es aber irgendwelche Regeln, wann er ein neues Dokument
    anlegt und wann er eins wiederverwendet. Sonst fängt er an, ständig meine alten Dokumente zu überschreiben, was er
    auch nicht soll. Insofern wäre es irgendwie sinnvoll, an dem Dokument sich zu merken, wer dieses Dokument erstellt
    hat, beziehungsweise auch neue Chats, vielleicht irgendwie eine Liste mit Freigaben zu machen. Vielleicht sollten
    wir da so ein Freigabekonzept machen, der das Dokument erstellt hat, für den ist das Dokument automatisch
    freigegeben. Wenn hingegen neuer Chat was ändern will, dann muss er erst in die Freigabe aufgenommen werden. Das
    heißt, da würde wie bei der Websuche kurz so ein Freigabe-Button oder sowas erscheinen. Da könnte ich dann
    vielleicht auch sagen, einmal erlauben oder immer erlauben. Für immer erlauben wird der Chat mit seiner Chat-ID,
    die wir ja haben, fest hinzugefügt. Für das Lesen brauchen wir, glaube ich, keine besonderen Einschränkungen. Es
    geht nur um das Schreiben. Wobei man das natürlich vorsehen könnte, dass Freigaben untergliedert sind, so wie man
    das von Dateisystemen kennt.“
  - Angelos Antwort vom 04.12.2026, 14:21 MEZ auf die Frage nach vorhandenen Dokumenten ohne Ersteller: „Die haben
    einfach gar keine Freigabe und wissen nicht, wer sie erstellt hat. Ist auch egal. […] der Chat, der darauf
    zugreifen will, der wird dann nicht direkt darauf zugreifen können, sondern wird halt eben die Freigabe erscheinen
    und ich muss dann einmal freigeben. […] Die Frage ist auch, ob wir für das Löschen das nicht auch besonders machen,
    dass dann eine Abfrage kommt, dass wir also ein Tool anbieten, dass der die löschen darf, weil ich habe ja
    teilweise Doppelte, die müssen ja wieder entfernt werden. Und dass dann jedes Mal auf jeden Fall so ein roter
    Button erscheint, dass ich das Löschen erlaube. Da würde ich sagen, gibt es keine Freigabe für, sondern das geht
    nur manuell. Also keine Generalerlaubnis, dass jemand Dateien löschen darf. […] man muss jedes Mal separat
    bestätigen.“
- Bezüge: [ADR 0045](0045-schreibumgebung-im-chat.md) (Schreibwerkzeuge),
  [ADR 0047](0047-artefakte-des-projekts.md) (Artefakte gehören dem Projekt, Papierkorb),
  [ADR 0053](0053-suche-und-artefakte-als-normale-reiter.md) (Ablage als Baum),
  [ADR 0057](0057-dokumente-abschnittsweise-zusammenfuehren.md) (Zusammenführen entfernt die Quelle).
- Frühere Festlegungen, die bleiben: vorhandene Komponenten wiederverwenden; keine Zeitlimits als Lösung; neue
  Zahlenfelder in gespeicherten Records machen alte Dateien unlesbar (#1737); die Ausgabe der Werkzeuge lenkt das
  Modell, nicht zusätzliche Regelsätze (Lehre aus ADR 0054).
- Tickets: Die Suche in space-harvester am 04.12.2026 ergab kein Ticket zu Freigaben oder zum Löschen von Artefakten
  durch die KI.

## Ausgangslage (develop, 04.12.2026, am Code geprüft)

- Artefakte gehören dem Projekt, nicht dem Chat (ADR 0047). `ChatArtifactStore.list(folder, chatId)` liefert deshalb
  alle Artefakte des Projekts. `DocumentChatTools.rules()` und `dokumente_auflisten` zeigen sie dem Modell trotzdem
  unter „Dokumente dieses Chats“, ohne Hinweis, wer sie angelegt hat.
- Jeder Chat des Projekts kann heute jedes Dokument und jede Grafik des Projekts ändern. Es gibt keine Prüfung.
- Der Ersteller steht schon am Artefakt: `ChatArtifact.chatId()`, gesetzt in `ChatArtifactStore.create`. Ältere
  Artefakte und Bücher haben dort nichts (`ChatArtifactStoreTest` liest Dateien ohne dieses Feld).
- Die Schreibwerkzeuge erreichen auch Bücher (Kennung B…): `store.edit` nimmt jede Kennung des Projekts.
- `dokument_anlegen` legt ohne Rückmeldung ein zweites Dokument mit demselben Titel an.
- Die KI kann kein Artefakt löschen. Löschen gibt es nur in der Ansicht (`ArtifactPage.deleteShown`,
  `ChatArtifactStore.delete`): Das Artefakt liegt dann bis zum nächsten Start im Papierkorb.
- Die Rückfrage der Websuche ist da und wiederverwendbar: `ChatPanel.showApproval` zeigt eine gelbe Blase im Verlauf
  mit „Einmal erlauben“, „Immer erlauben“, wo angeboten „Immer verbieten“, und „Abbrechen“. `TurnListener.askApproval`
  bindet sie an die laufende Antwort, Stopp oder Verlassen des Chats beenden offene Fragen als abgebrochen. Eine
  Variante mit zwei eigenen Beschriftungen gibt es auch (`askConsent`, „Indexieren“ / „Nicht jetzt“). Ein roter Knopf
  ist vorhanden (`Comic.danger`).
- Die Schreibwerkzeuge werden je Antwort neu erzeugt (`ChatPanel`, `turn.writing(new DocumentChatTools(…))`). Alle
  Werkzeugsätze (E-Akte, Command Deck, BetaView) reichen dieselbe Instanz weiter (`ChatToolset.documents`). Eine Prüfung
  in `DocumentChatTools` gilt also überall.

## Entscheidung

### 1. Regeln, wann der Chat ein Dokument wiederverwendet und wann er ein neues anlegt

In dieser Reihenfolge:

1. Hat der Nutzer ein Dokument geöffnet, gelten Änderungen diesem Dokument (so arbeitet `DocumentChatTools.document`
   schon, wenn das Modell keine Kennung nennt).
2. Sonst nimmt der Chat ein Dokument, das er ändern darf: eines, das er selbst angelegt hat, oder eines, für das er
   dauerhaft freigegeben ist.
3. Ein anderes Dokument des Projekts ändert er nur, wenn der Nutzer es nennt oder geöffnet hat. Dann erscheint die
   Freigabe nach Abschnitt 3.
4. Ein neues Dokument legt er nur an, wenn der Nutzer ausdrücklich eines verlangt oder kein Dokument nach 1 bis 3
   passt.

Diese Regeln stehen nicht als weitere Sätze in der Systemnachricht, sondern in dem, was die Werkzeuge ausgeben:

- Die Liste für das Modell hat zwei Gruppen: „Von diesem Chat angelegt oder für ihn freigegeben“ und „Andere Dokumente
  des Projekts (Lesen frei, vor dem Ändern fragt die App den Benutzer)“. Die Überschrift „Dokumente dieses Chats“ für
  alle entfällt.
- `dokument_anlegen` mit dem Titel eines Dokuments, das der Chat ändern darf, legt nichts an. Die Antwort nennt das
  vorhandene Dokument mit Gliederung und sagt, dass es zu ändern ist. Ein zweites mit gleichem Titel gibt es nur, wenn
  der Nutzer das ausdrücklich verlangt hat (eigener Schalter im Aufruf).

Den Teil „wiederverwenden statt neu anlegen“ baut der Strang, der dieses Verhalten gerade behebt. Er stellt die Frage
„darf dieser Chat das Dokument ändern?“ an genau einer Stelle. Abschnitt 2 erweitert nur diese Stelle.

### 2. Was am Artefakt steht

- Der Ersteller bleibt das vorhandene Feld `chatId`. Der Chat, der ein Artefakt angelegt hat, darf es ohne Frage
  ändern (Angelo).
- Neu ist eine Liste der dauerhaften Freigaben am Artefakt. Ein Eintrag besteht aus der Kennung des Chats und dem
  Recht. Es gibt heute genau ein Recht: Schreiben.
- Die Liste ist ein Verweisfeld, kein Zahlenfeld. Fehlt sie in einer älteren Datei, ist sie leer. Derselbe Leser liest
  heute schon Dateien ohne `chatId`. Ein Test belegt das mit einer Datei im alten Format.
- Die Liste bleibt bei jeder Änderung, beim Umbenennen, beim Umzug in ein anderes Projekt und bei „Rückgängig“
  erhalten.
- Ein Artefakt ohne Ersteller hat keine Freigabe. Jeder Chat, der es ändern will, bekommt die Frage (Angelo). Es gibt
  keine Umstellung alter Dateien.
- Lesen ist frei, für jeden Chat und jedes Artefakt (Angelo). Was der Nutzer selbst in der Ansicht ändert, fragt nie.

### 3. Die Freigabe vor dem Ändern

- Vor jedem ändernden Aufruf prüft `DocumentChatTools` an einer Stelle, ob der Chat das Artefakt ändern darf. Das gilt
  für alle Werkzeuge, die ein vorhandenes Dokument oder eine vorhandene Grafik ändern, auch für das Einbinden einer
  Grafik in ein Dokument und für das Zusammenführen (Ziel). Anlegen und Lesen fragen nie.
- Darf der Chat nicht, erscheint die vorhandene gelbe Blase im Verlauf: Titel „Bestätigung nötig“, darunter in einem
  Satz, welches Dokument dieser Chat ändern möchte (Kennung, Titel) und woher es stammt (Name des Ersteller-Chats oder
  „ohne Ersteller“). Knöpfe: „Einmal erlauben“, „Immer erlauben“, „Abbrechen“. „Immer verbieten“ wird nicht angeboten.
- „Immer erlauben“ trägt den Chat mit seiner Kennung in die Liste am Artefakt ein (Angelo). Danach fragt dieser Chat
  bei diesem Artefakt nicht mehr.
- „Einmal erlauben“ gilt für dieses Artefakt bis zum Ende der laufenden Antwort. Die nächste Frage des Nutzers fragt
  wieder.
- „Abbrechen“ ändert nichts und gilt ebenfalls für die laufende Antwort, damit mehrere Aufrufe nicht mehrfach fragen.
  Das Werkzeug meldet dem Modell: nicht geändert, der Benutzer hat es nicht erlaubt, kein Ersatzdokument anlegen, dem
  Benutzer in einem Satz sagen, dass nichts geändert wurde.
- Mehrere Aufrufe derselben Antwort für dasselbe Artefakt, auch gleichzeitige, führen zu genau einer Frage. Die
  weiteren warten auf die Antwort.
- Die Frage wartet ohne Zeitlimit, wie die Rückfrage „Indexieren“. Stopp beendet sie. Ist der Chat nicht mehr zu
  sehen, wird nicht geändert, wie bei der Websuche.

### 4. Löschen durch die KI: nur mit roter Bestätigung

- Neues Werkzeug `artefakt_loeschen` mit der Kennung eines Dokuments oder einer Grafik. Es gehört zu den
  Schreibwerkzeugen und ist nur bei eingeschaltetem „Schreiben“ da.
- Jeder Aufruf fragt, ohne Ausnahme: auch beim eigenen Dokument, auch mit dauerhafter Schreibfreigabe, auch beim
  zweiten Dokument derselben Antwort. Es gibt kein „Immer erlauben“ und nichts wird gemerkt (Angelo).
- Die Blase heißt „Löschen bestätigen“ und nennt Kennung, Titel, Art, Umfang, Datum der letzten Änderung und den
  Ersteller-Chat, damit sich Doppelte mit gleichem Titel unterscheiden lassen. Ist eine Grafik in Dokumenten
  eingebunden, nennt die Blase diese Dokumente. Knöpfe: „Löschen“ in Rot und „Abbrechen“.
- Bestätigt der Nutzer, geht das Artefakt über dieselbe Methode wie der Knopf der Ansicht in den Papierkorb
  (`ChatArtifactStore.delete`) und ist bis zum nächsten Start wiederherstellbar. Das Werkzeug meldet das dem Modell so.
- Lehnt er ab, wird nichts gelöscht, und das Werkzeug meldet das.
- Bücher löscht das Werkzeug nicht. Es nennt den Grund.
- Die rote Blase ist die vorhandene Blase mit rotem Hauptknopf, keine zweite Bauart.

### 5. Folge für ADR 0057 (Zusammenführen)

- Das Zusammenführen ändert das Ziel. Dafür gilt Abschnitt 3.
- Das Entfernen der Quelle ist ein Löschen. Nach dem Schreiben des Ziels und dem Bericht erscheint die rote Blase nach
  Abschnitt 4 mit dem Zusatz, dass die Quelle vollständig im Ziel steht. Erst nach „Löschen“ geht die Quelle in den
  Papierkorb, und erst dann wandern ihre Anhänge unter das Ziel.
- Lehnt der Nutzer ab, bleibt die Quelle mit ihren Anhängen erhalten. Das zusammengeführte Ziel bleibt. Der Bericht
  sagt, dass die Quelle noch da ist.
- ADR 0057 Abschnitt 5 ist entsprechend geändert.

### 6. Sichtbar und zurücknehmbar

- Die Info-Karte des Artefakts bekommt eine Zeile „Schreibfreigabe“ mit den Namen der dauerhaft freigegebenen Chats.
  Jeder Name hat „Entfernen“. Danach fragt dieser Chat wieder.
- Freigaben für Chats, die es nicht mehr gibt, zeigt die Zeile nicht.

### 7. Was nicht dazugehört

- Rechte für das Lesen.
- Freigaben an Ordnern oder vererbte Freigaben. Vorgesehen ist nur zweierlei: Ein Eintrag der Liste trägt sein Recht,
  und die Prüfung steht an einer Stelle. Eine spätere Gliederung wie im Dateisystem, nach Rechten oder nach Ordnern
  der Ablage, ändert dann diese eine Stelle und nicht das Format der Dateien.
- Eine dauerhafte Erlaubnis zum Löschen, in welcher Form auch immer.
- Eine Einstellung, die Freigaben abschaltet.
- Eine Umstellung vorhandener Artefakte.
- Endgültiges Löschen. Der Papierkorb bleibt, wie er ist.

### 8. Entscheidungen des Architekten, nicht Angelos Wortlaut

- Die Reihenfolge in Abschnitt 1 und die zwei Gruppen in der Liste für das Modell.
- Die Freigabe gilt für Grafiken genauso wie für Dokumente, weil dieselben Werkzeuge beide ändern und das Überschreiben
  dort dieselbe Folge hat.
- „Einmal erlauben“ gilt für die laufende Antwort, nicht für einen einzelnen Aufruf. Ein Dokument zu füllen sind viele
  Aufrufe, je Abschnitt einer.
- Kein „Immer verbieten“. Angelo hat „einmal“ und „immer erlauben“ genannt.
- Die Zeile „Schreibfreigabe“ mit „Entfernen“. Ohne sie ließe sich ein versehentliches „Immer erlauben“ nicht
  zurücknehmen.
- „Untergliedert wie im Dateisystem“ ist als Rechte je Eintrag gelesen (Lesen, Schreiben). Die Lesart „über Ordner der
  Ablage“ bleibt genauso möglich, siehe Abschnitt 7.
- Beim Zusammenführen kommt die rote Bestätigung nach dem Schreiben des Ziels. So liegt der Bericht vor, bevor die
  Quelle entfernt wird.
- Bücher sind vom Löschen durch die KI ausgenommen. Sie entstehen nicht im Chat.

## Grenzen, die man kennen muss

- Ältere Dokumente haben keinen Ersteller. Bei ihnen fragt jeder Chat beim ersten Ändern. Mit „Immer erlauben“ ist das
  je Chat und Dokument einmalig.
- Dokumente, die mehrere Chats fortschreiben, etwa die Typenliste der BetaView-KI, fragen in jedem neuen Chat einmal.
- Der Papierkorb hält nur bis zum nächsten Start der App.
- Eine Freigabe hängt an der Kennung des Chats. Ein neuer Chat zum selben Thema ist ein anderer Chat.

## Schritte

1. Rote Bestätigung und Werkzeug `artefakt_loeschen` (Abschnitt 4). Zuerst, weil das Zusammenführen sie braucht. Baut
   der Strang zum Zusammenführen sie früher, verwendet dieser Schritt sie; gebaut wird sie einmal.
2. Freigabeliste am Artefakt, Prüfung, gelbe Blase, Meldungen der Werkzeuge (Abschnitte 2 und 3). Die zwei Gruppen der
   Liste und die Meldung von `dokument_anlegen` (Abschnitt 1) kommen aus dem Strang, der das Wiederverwenden behebt.
3. Zeile „Schreibfreigabe“ in der Info-Karte (Abschnitt 6).
4. Echter Lauf mit einem Modell an erfundenen Dokumenten: Chat A legt an, Chat B soll ändern (einmal, immer,
   abbrechen), danach zwei Doppelte löschen.

Der Strang zum Zusammenführen baut Abschnitt 5.

### Tests (nur erfundene Daten)

- Ablage: Datei im alten Format ohne Liste wird gelesen; die Liste übersteht Ändern, Umbenennen, Umzug und
  „Rückgängig“.
- Werkzeuge, Ändern: eigenes Dokument ohne Frage; fremdes und eines ohne Ersteller mit Frage; mehrere und
  gleichzeitige Aufrufe einer Antwort nur eine Frage; „Einmal“ fragt in der nächsten Antwort wieder; „Immer“ fragt nie
  mehr und steht in der Datei; „Abbrechen“ ändert nichts und meldet es; Grafik-Werkzeuge und das Einbinden genauso;
  Lesen und Anlegen fragen nie.
- Werkzeuge, Löschen: jede Kennung eine eigene Frage, auch beim eigenen und beim freigegebenen Dokument; Ablehnen löscht
  nichts; Bestätigen legt in den Papierkorb; Buch wird abgelehnt.
- Ansicht: gelbe Blase mit genau den drei Knöpfen; rote Blase mit rotem Knopf; Stopp beendet offene Fragen; Zeile
  „Schreibfreigabe“ zeigt und entfernt.
- Zusammenführen: Ablehnen lässt die Quelle und ihre Anhänge stehen, das Ziel bleibt zusammengeführt.

### Was danach im latest zu sehen ist

- Bittet man in einem neuen Chat darum, ein Dokument eines anderen Chats zu ändern, erscheint die gelbe Blase mit
  „Einmal erlauben“, „Immer erlauben“ und „Abbrechen“.
- Nach „Immer erlauben“ steht der Chat in der Info-Karte des Dokuments unter „Schreibfreigabe“ und lässt sich dort
  entfernen.
- Bittet man den Chat, doppelte Dokumente zu löschen, erscheint je Dokument eine Blase mit rotem Knopf „Löschen“. Das
  Gelöschte steht durchgestrichen in der Liste „Artefakte“ und ist bis zum nächsten Start wiederherstellbar.

## Risiken

- Zu viele Fragen bei alten Dokumenten. Gegenmittel ist „Immer erlauben“; eine Sammelfreigabe ist nicht verlangt und
  nicht geplant.
- Das Modell legt nach „Abbrechen“ eine Kopie an. Dagegen stehen die Meldung des Werkzeugs und die Prüfung auf
  gleichen Titel in `dokument_anlegen`. Der echte Lauf in Schritt 4 prüft genau diesen Fall.
- Zwei Stränge ändern `DocumentChatTools` gleichzeitig (Wiederverwenden, Zusammenführen, dieser ADR). Die Aufteilung
  steht in den Schritten; wer später kommt, übernimmt develop vor dem PR.

## Nachtrag: gebauter Stand (04.12.2026)

Gebaut und auf develop mit PR 2111. Die zwei Gruppen der Liste und die Meldung von `dokument_anlegen` (Abschnitt 1)
kamen mit PR 2110, die rote Bestätigung und ihr Anschluss an das Zusammenführen (Abschnitt 5) mit PR 2108. Der Architekt
hat PR 2111 am Code abgenommen, nicht in der laufenden App. Den echten Lauf mit einem lokalen Modell an erfundenen
Dokumenten hat der Bau-Strang gemeldet: „Einmal erlauben“ ändert ohne Eintrag, „Abbrechen“ ändert nichts und legt kein
Ersatzdokument an, „Immer erlauben“ trägt den Chat ein, danach kommt keine Frage mehr, und zwei doppelte Dokumente
bekamen je eine eigene rote Frage.

- Bausteine:
  - Am Artefakt: `ChatArtifact.grants` als Liste von `Grant(chatId, Right)`, heute nur `Right.WRITE`;
    `ChatArtifactStore.grant` und `revoke`. Eine Freigabe ist keine Revision; die offene Info-Karte erfährt sie über
    die Meldung des Speichers.
  - Die eine Stelle für die Frage „darf dieser Chat ohne Rückfrage ändern“ ist `DocumentChatTools.own()` (Ersteller
    oder dauerhaft freigegeben). `refusal()` steht vor jedem ändernden Weg: `edit` (alle Abschnittswerkzeuge und das
    Einbinden einer Grafik), `changeGraphic` und das Ziel von `dokumente_zusammenfuehren`.
  - Die Rückfrage: Anschluss `WriteConsent` mit den Antworten `Permission.ONCE`, `ALWAYS`, `NO`; `ChatTurn` wartet
    ohne Zeitlimit; die Ansicht zeigt die vorhandene gelbe Blase der Websuche ohne „Immer verbieten“.
  - Löschen: Werkzeug `artefakt_loeschen` über den Anschluss `DeleteConsent`, den auch das Zusammenführen verwendet.
  - Info-Karte: Zeile „Schreibfreigabe“ in `ArtifactPage`, je Chat mit „Entfernen“.
- Die Werkzeuge entstehen je Antwort neu. Daran hängt „eine Frage je Artefakt und Antwort“: Gleichzeitige Aufrufe für
  dasselbe Artefakt warten auf dieselbe Antwort, die nächste Antwort fragt wieder.
- So gebaut und bei der Abnahme bestätigt, im Text oben nicht ausgeschrieben:
  - `artefakt_loeschen` gibt es nur, wenn im Chat „Schreiben“ eingeschaltet ist. Ohne „Schreiben“ hat das Modell nur
    die lesenden Werkzeuge.
  - Gelöscht wird nur der Stand, den die rote Blase gezeigt hat. Hat inzwischen jemand geschrieben, bleibt das
    Artefakt, und das Modell soll den Benutzer fragen.
  - Lässt sich „Immer erlauben“ nicht speichern, gilt die Erlaubnis für die laufende Antwort; die nächste fragt wieder.
  - Die Blasen nennen die Herkunft: „aus dem Chat „…““, „ohne Ersteller (vor der Freigabe angelegt)“ oder „aus einem
    Chat, den es nicht mehr gibt“.
  - Stopp, Wechsel des Chats und Löschen des Chats beenden offene Fragen als nicht erlaubt. Ohne Fläche für die
    Rückfrage wird nichts Fremdes geändert und nichts gelöscht.
  - Freigaben für Chats, die es nicht mehr gibt, bleiben in der Datei stehen, die Info-Karte zeigt sie nicht.
- Bei der Abnahme nachgefordert, ohne Änderung am Verhalten: die Tests der Ansicht aus der Testliste (die drei Knöpfe
  der gelben Blase mit ihren Antworten, der rote Knopf, Stopp beendet offene Fragen), ein Test für das Zusammenführen in
  ein fremdes Ziel, die Einzahl in der roten Blase („1 Abschnitt“) und das sichere Abschließen der einen Frage je
  Artefakt, falls das Eintragen der Freigabe scheitert.
