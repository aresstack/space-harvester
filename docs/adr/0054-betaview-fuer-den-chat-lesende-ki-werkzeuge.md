# ADR 0054: BetaView für den Chat – die KI erkundet die Listentypen

- Status: beschlossen, Bau freigegeben (Angelo, 03.12.2026, 23:35 MEZ)
- Datum: 04.12.2026. Diese Fassung ersetzt die erste vom 03.12.2026 vollständig. Angelo hat sie am 04.12.2026 um
  00:15 MEZ verworfen: Sie plante Absicherung und behandelte die eigentliche Aufgabe als Nebensache.
- Bezug: Epic #1461 (Abschnitte E und F), [ADR 0036](0036-gemeinsame-systemzugriffsarchitektur.md) (Punkte 9, 10,
  12, 13), [ADR 0033](0033-wissen-des-chats-per-verweis-und-werkzeug.md) (`ChatToolset`),
  [ADR 0047](0047-artefakte-des-projekts.md) (Artefakte)

## Die Aufgabe

Angelo, 03.12.2026, 23:22 bis 23:30 MEZ, und 04.12.2026, 00:10 bis 00:12 MEZ:

- BetaView archiviert die Listen des Mainframes. Sie sind nah an der Fachlogik und gingen an Empfänger, die sie
  geprüft haben. Aus den Listen soll die KI ableiten, was an einem Tag passiert, wie der Ablauf ist und welche
  Fachbereiche es gibt. Zuerst nur aus den Listen, die Wissensbank kommt später dazu.
- „Es gibt ja nicht so viele verschiedene Typen.“ Von jedem Typ gibt es aber sehr viele Exemplare: „Wenn ich viele
  Treffer kriege, dann sind das ja in der Regel identische Datensätze.“ Die Suche muss so gebaut sein, „dass ich nur
  die relevanten Daten kriege“.
- „In erster Stufe muss man ja erstmal wissen, welche Typen es überhaupt gibt. Da liegt ja das Hauptproblem. Und dann
  kann man gezielt nach einzelnen Typen suchen.“ Mehrere Ergebnisse desselben Typs zu vergleichen, „kommt eigentlich
  erst in zweiter Stufe“.
- Ein Werkzeug, das alle Typen ermittelt: „Ich glaube nicht, dass es dieses Werkzeug gibt oder dass man es bauen
  kann. Vielmehr müsste die KI Werkzeuge kriegen, mit dem sie diesen Job erledigen kann.“
- Die KI muss sich zuerst einen Überblick verschaffen, welche Dateien und Filter es gibt.
- „Die KI soll natürlich nichts bearbeiten. Sie soll nur lesen, aber sie soll auf jeden Fall suchen dürfen und sich
  die Ergebnisse dann auch angucken dürfen.“
- Der Server führt je Benutzer offene Reiter, die sich aufstauen. Die KI achtet darauf, oder der Benutzer schließt.

## Der Gedanke

BetaView kennt keine Abfrage „welche Listentypen gibt es“. Es kennt nur die Suche mit Filtern, und eine Suche liefert
Exemplare, keine Typen. Was einen Typ ausmacht (Form, Report, Jobname, ein Titelmuster oder eine Kombination), steht
vorher nicht fest. Es ist ein Urteil über die Daten.

Die Typen ergeben sich deshalb nur so: viele kleine Suchen, bei denen gleichartige Treffer zusammenfallen, und ein
Gedächtnis dafür, was schon gefunden und was schon abgesucht ist. Das Urteilen und Steuern macht die KI. Das Zählen,
Zusammenfassen und Merken nimmt ihr das Programm ab. Daraus folgen genau drei Bausteine:

1. eine Suche, die **verdichtet** antwortet statt Zeile für Zeile,
2. Mittel, den Bestand **in Ausschnitte zu zerschneiden**,
3. eine **Typenliste**, die über die einzelne Frage hinaus bestehen bleibt.

## Die Werkzeuge

| Werkzeug | Wozu die KI es braucht |
| --- | --- |
| `betaview_ueberblick` | Wissen, womit sich der Bestand zerschneiden lässt: alle Filterfelder mit Bedeutung und erlaubten Werten (`FilterPatterns`, das Vokabular der Installation), gespeicherte Suchen, Zeiträume bis hinunter zu Stunden und Minuten (`SearchFilter.Period`), der Platzhalter `*`. |
| `betaview_suchen` | Einen Ausschnitt ansehen, verdichtet. |
| `betaview_liste_lesen` | Ein Exemplar lesen, um zu verstehen, was die Liste ist und an wen sie geht. |
| `betaview_in_liste_suchen` | In einem Exemplar gezielt nach einem Begriff suchen (Textsuche des Servers). |
| Dokumentwerkzeuge des Chats (`DocumentChatTools`, vorhanden) | Die Typenliste anlegen und fortschreiben. |

### `betaview_suchen`

Eingabe: Zeitraum, Form, Extension, Report, Jobname, Ordner, Reiter, Titel, Empfänger, Status oder eine gespeicherte
Suche; dazu `verdichten_nach` (Spalten) und `zeilen` (einzelne Treffer, mit `ab`).

Ausgabe ohne `zeilen`:

- der angewandte Filter und die Zahl der gelesenen Zeilen,
- je Spalte: wie viele verschiedene Werte, und die Werte mit ihrer Häufigkeit,
- die Gruppen über die Spalten aus `verdichten_nach`: Anzahl, frühester und spätester Zeitstempel, ein Beispieltreffer
  mit Kennung. Fehlt `verdichten_nach`, verdichtet das Werkzeug über alle Spalten, deren Wert sich nicht in jeder
  Zeile unterscheidet, und nennt sie,
- der Text, den die Ergebnisseite außerhalb der Tabelle zeigt (Trefferzahl, Blättern).

Tausend gleichartige Datensätze sind so eine Zeile. An den Spaltenwerten sieht die KI, welche Spalten den Bestand in
wenige Gruppen teilen, also Kandidaten für das Merkmal eines Typs sind. Am Text außerhalb der Tabelle sieht sie, ob
der Ausschnitt ganz gelesen ist. Ist er es nicht, schneidet sie kleiner. Blättern durch große Trefferlisten wird
nicht gebaut, weil es dem Ziel widerspricht.

Mit `zeilen` kommen die einzelnen Treffer eines Ausschnitts, für die zweite Stufe.

Die KI sieht nie Servernummern. Jede Suche einer Frage hat eine Kennung (`S1`), jeder Treffer eine daraus abgeleitete
(`S1-7`).

### `betaview_liste_lesen`

Eingabe: Trefferkennung, Seite. Ausgabe: Titel, Eigenschaften des Dokuments (dort stehen Empfänger und Herkunft),
Seitenzahl, Text der Seite. Eine Seite geht ganz oder gar nicht an das Modell (Angelo: Seiten nie kürzen).

### Die Typenliste

Ein Dokument-Artefakt, das die KI mit den vorhandenen Dokumentwerkzeugen führt. Je Typ ein Abschnitt:

- die Filterwerte, mit denen man genau diesen Typ wiederfindet,
- ein Beispiel (Titel, Zeitstempel),
- nach dem Lesen: was die Liste ist, welcher Job sie erzeugt, an wen sie geht, wann sie entsteht.

Dazu ein Abschnitt „Abgesuchte Ausschnitte“. Die Liste überlebt die Frage, der Benutzer sieht und ändert sie, und
eine spätere Frage setzt dort fort, statt von vorn zu beginnen. Ein eigener Speicher entsteht nicht. Im Bau zu
prüfen: ob `DocumentChatTools` im Chat des Command Deck schon angeboten wird; sonst wird es dort zugeschaltet.

## Das Vorgehen der KI

Die Regeln des Werkzeugsatzes geben es dem Modell vor.

**Stufe 1: Typen finden.**

1. Überblick holen. Gibt es schon eine Typenliste, sie lesen und dort fortsetzen.
2. Mit einem kleinen Ausschnitt beginnen (enger Zeitraum).
3. Zeigt die Seite mehr Treffer an, als gelesen wurden: kleiner schneiden, mit kürzerem Zeitraum oder einem
   Anfangsstück mit `*` in Form, Jobname, Report oder Titel.
4. Aus den Spaltenwerten ablesen, welche Spalten die Treffer in wenige Gruppen teilen, und danach verdichten.
5. Jede Gruppe, die noch nicht in der Typenliste steht, ist ein Kandidat. Ein Beispiel lesen, dann als Typ eintragen.
   Ein bekannter Typ wird nicht erneut gelesen.
6. Den Ausschnitt als abgesucht vermerken, den nächsten nehmen.
7. Am Ende sagen, welche Ausschnitte abgesucht sind und welche nicht. „Alle Typen“ behauptet die KI nur für das,
   was sie abgesucht hat.

**Stufe 2: einen Typ untersuchen.** Mit den Filterwerten eines Typs aus der Typenliste gezielt suchen, mit `zeilen`
einzelne Exemplare nehmen, lesen und vergleichen. Dafür braucht es kein weiteres Werkzeug.

**Danach: Ablauf und Fachbereiche.** Die Typenliste trägt je Typ Job, Zeitpunkt und Empfänger. Aus ihr beantwortet
der Chat die Fragen nach dem Tagesablauf und den Fachbereichen, ohne erneut zu suchen.

## Was dafür unter der Haube nötig ist

Kurz, weil es Mittel und nicht Zweck ist. Quelle ist jeweils der Code auf develop.

- **Nur lesen.** Die KI erreicht BetaView über eine Fassade `BetaViewResearch` im Modul `command-deck`, die nur
  Suchen, Öffnen zum Lesen, Seite, Eigenschaften und Textsuche anbietet. Lesezeichen, Suche speichern, alle Reiter
  schließen, Herunterladen und Drucken kommen in ihr nicht vor. Ein Test belegt das am Anfrageprotokoll der Attrappe.
- **Gemeinsame Anmeldung.** Eine zweite Anmeldung für die KI gibt es nicht, weil das Kennwort nach dem Anmelden
  verworfen wird. Treffer sind beim Server Nummern in der zuletzt gesuchten Liste. Damit die vielen Suchen der KI
  die Trefferlisten des Benutzers nicht entwerten, öffnet `BetaViewSession` einen Treffer nur über Liste und Zeile
  und sucht die Liste vorher erneut, wenn inzwischen eine andere gilt. Das ist gebaut (PR 2051): Bei unveränderter
  Tabelle gilt die alte Liste wieder; steht der Treffer nicht mehr an seiner Nummer, wird er über seine Zellen nur
  genommen, wenn genau eine Zeile passt.
- **Reiter.** Die KI vergleicht die Reiter des Servers vor und nach ihrer Aktion. Was neu ist, gehört ihr. Sie hält
  höchstens einen eigenen und schließt ihn vor dem nächsten Dokument und am Ende der Frage, auch bei Stopp. Fremde
  Reiter schließt sie nie.
- **Keine festen Grenzen.** Die Ausgabe je Aufruf bemisst sich über `DeckChatTools.page(...)` und `ChatRoom`.
  Wartezeit ist `deck.timeouts.betaview-seconds`.
- **Einbindung wie bei FTP, JES und NDV.** `CommandDeck.chatScope()` gibt die Werkzeuge mit, wenn der Bereich
  BetaView aktiv und die Sitzung verbunden ist. Ein Häkchen gibt es nicht; die Freigabe je Verbindung aus ADR 0036,
  Punkt 9, bleibt dort für alle Live-Dienste gemeinsam offen. Einen Katalog-Auftrag gibt es nicht.

## Schritte

1. **Sitzung.** Geschütztes Öffnen. Erledigt, PR 2051.
2. **Erkundung.** Die Werkzeuge, die Regeln mit dem Vorgehen, die Typenliste. Abnahme ist ein Test mit echtem
   Modell: Der erfundene Bestand der Attrappe hat mehr Listentypen, als eine breite Suche auf einer Ergebnisseite
   zeigt, und die Attrappe nennt außerhalb der Tabelle die Trefferzahl. Das Modell muss durch Zerschneiden alle
   Typen finden, in die Typenliste schreiben und die abgesuchten Ausschnitte nennen. Scheitert der Test, werden die
   Werkzeugtexte verbessert, nicht der Test. Sichtbar im latest: Im BetaView-Bereich erkundet der Chat auf Verlangen
   die Listentypen und legt die Typenliste als Artefakt an.
3. **Stufe 2 und Ablauf.** Zwei weitere Modelltests auf derselben Grundlage: zwei Exemplare eines Typs vergleichen;
   aus der Typenliste den Tagesablauf und die Empfänger nennen.
4. **Später.** Anklickbare Fundstellen aus dem Chat in das Deck (gibt es im Code noch nicht), Werkzeuge auch ohne
   sichtbaren BetaView-Reiter, Verbindung mit der Wissensbank, MCP-Zugang als dünne Schicht über `BetaViewResearch`.

## Was nur das echte BetaView zeigt

- Welche Spalten die Ergebnisliste hat und welche davon einen Typ tragen. Das Werkzeug setzt nichts davon voraus,
  es zeigt die Spalten, die kommen.
- Was die Ergebnisseite außerhalb der Tabelle über die Trefferzahl sagt. Das Werkzeug gibt den Text weiter, wie er ist.
- Ob andere Favoriten andere Filterfelder haben als die in `FilterPatterns` beschriebenen.

Gegen das echte BetaView kann nur Angelo im latest prüfen. Die App läuft nicht auf dem Entwicklungsrechner.
