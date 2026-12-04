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

## Was BetaView anbietet

Angelo, 04.12.2026, 00:17 MEZ: Herauszufinden, wie BetaView funktioniert und was es anbietet, ist Aufgabe des
Architekten. Quellen sind die Herstellerunterlagen des Listenarchivs in der Ausgabe von Software AG („Adabas Audit
Data Retrieval“ mit „Beta Browser“, die Hostoberfläche desselben Produkts) und der Protokollcode aus MainframeMate.

Belegt aus den Unterlagen:

- **Ein Listentyp ist im Produkt selbst festgelegt: Form, Extension und Report.** Eine Liste wird über
  `form.extension.report` benannt, bei einer Liste ohne Report ist Report leer. Dazu gibt es je Typ viele
  Generationen mit Einlesedatum und Uhrzeit. Die vielen gleichartigen Treffer sind also Generationen desselben Typs.
- Die Trefferliste zeigt je Generation Datum, Uhrzeit, Form, Extension, Report, Status, Notiz, dazu Jobname und
  Seitenzahl. Sie ist nach Datum absteigend sortiert, die neueste Generation steht oben.
- Die Auswahl verlangt immer einen Zeitraum: die letzten Stunden oder Tage, oder Anfang und Ende mit Datum und
  Uhrzeit. Form, Extension, Report und Jobname nehmen Masken: `*` für beliebig viele Zeichen, `%` für genau eines.
  Weitere Kriterien: Ordner, Zeichenfolge im Titel, Notizen, Liste oder Report, online, archiviert.
- Ein vollständiges Verzeichnis aller Typen gibt es im Produkt: die Tabelle der Listen- und Reportdefinitionen. Sie
  ist eine Verwaltungsfunktion der Hostoberfläche mit eigener Berechtigung.
- Rechte hängen an Funktion und `form.extension.report`. Ein Benutzer erreicht nur, wofür er berechtigt ist.
- Eine Obergrenze für die Zahl der Treffer nennen die Unterlagen nicht.

Belegt aus dem Protokollcode (Weboberfläche, wie MainframeMate sie benutzt): Auswahlmaske eines Favoriten mit den
Feldern Form, Extension, Report, Jobname, Ordner, Reiter, Titel, Empfänger, Zeitraum und Status; Ergebnisliste;
gespeicherte Suchen; Lesezeichen; Dokument mit Seiten, Eigenschaften, Notizen und Textsuche; offene Reiter. Die
vordefinierten Filter aus MainframeMate (`FilterPatterns`, dort gegen den echten Server erprobt) belegen, dass die
Weboberfläche `*` am Anfang und am Ende eines Werts annimmt und ebenso `%`. Sie zeigen auch das Namensschema der
Installation: Die Extension trägt Stelle und Listenart, der Report Liste und Kategorie.

Nicht belegt: ob die Weboberfläche die Tabelle der Listendefinitionen anbietet (im Protokollcode kommt sie nicht
vor); was sie bei sehr vielen Treffern tut; was die Unterlagen unter Empfänger verstehen (das
Wort kommt in den gelesenen Seiten nicht vor). Deshalb liest `betaview_ueberblick` die Auswahlmaske vom echten Server
und gibt wieder, welche Felder und Auswahlwerte sie tatsächlich hat, statt nur die im Programm hinterlegten zu nennen.

## Der Gedanke

Die Weboberfläche hat, soweit belegt, keine Abfrage „welche Listentypen gibt es“. Sie hat die Suche mit Filtern, und
eine Suche liefert Generationen, keine Typen. Was ein Typ ist, steht aber fest: die Kombination aus Form, Extension
und Report. Die Aufgabe der ersten Stufe ist damit genau umrissen: alle verschiedenen Kombinationen finden, die in
einem Zeitraum vorkommen.

Das geht nur so: viele kleine Suchen, bei denen die Generationen eines Typs zusammenfallen, und ein Gedächtnis
dafür, was schon gefunden und was schon abgesucht ist. Das Steuern macht die KI. Das Zählen, Zusammenfassen und
Merken nimmt ihr das Programm ab. Daraus folgen genau drei Bausteine:

1. eine Suche, die **verdichtet** antwortet statt Zeile für Zeile,
2. Mittel, den Bestand **in Ausschnitte zu zerschneiden**,
3. eine **Typenliste**, die über die einzelne Frage hinaus bestehen bleibt.

## Die Werkzeuge

| Werkzeug | Wozu die KI es braucht |
| --- | --- |
| `betaview_ueberblick` | Wissen, womit sich der Bestand zerschneiden lässt: die Felder und Auswahlwerte der Auswahlmaske, vom Server gelesen, dazu die im Programm hinterlegten Bedeutungen (`FilterPatterns`), gespeicherte Suchen, Zeiträume bis hinunter zu Stunden und Minuten (`SearchFilter.Period`), die Masken `*` und `%`, und dass ein Typ aus Form, Extension und Report besteht. |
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
  mit Kennung. Fehlt `verdichten_nach`, verdichtet das Werkzeug nach Form, Extension und Report, also nach dem Typ.
  Hat die Ergebnisliste diese Spalten nicht, verdichtet es über alle Spalten, deren Wert sich nicht in jeder Zeile
  unterscheidet, und nennt sie,
- der Text, den die Ergebnisseite außerhalb der Tabelle zeigt (Trefferzahl, Blättern).

Tausend Generationen eines Typs sind so eine Zeile, mit Anzahl, Zeitspanne und Jobname. Die Spaltenwerte zeigen der
KI, womit sie weiter schneiden kann, etwa die Anfangsstücke der Extension. Am Text außerhalb der Tabelle sieht sie, ob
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
   Anfangsstück mit `*` in Extension, Form, Report oder Jobname.
4. Die Ausgabe ist nach Form, Extension und Report verdichtet: Jede Zeile ist ein Typ mit seinen Generationen.
5. Jeden Typ, der noch nicht in der Typenliste steht, eintragen und seine neueste Generation als Beispiel lesen.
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

- Ob die Ergebnisliste der Weboberfläche die Spalten Form, Extension und Report führt wie die Hostoberfläche. Fehlen
  sie, verdichtet das Werkzeug über die Spalten, die kommen, und sagt das.
- Was die Ergebnisseite außerhalb der Tabelle über die Trefferzahl sagt. Das Werkzeug gibt den Text weiter, wie er ist.
- Welche Felder und Auswahlwerte die Auswahlmaske wirklich hat. `betaview_ueberblick` liest sie vom Server.
- Ob die Weboberfläche die Tabelle der Listendefinitionen anbietet. Wenn ja, ist sie der kürzeste Weg zur
  vollständigen Typenliste und wird als eigenes Lesewerkzeug nachgezogen.

Gegen das echte BetaView kann nur Angelo im latest prüfen. Die App läuft nicht auf dem Entwicklungsrechner.

## Nachtrag vom 04.12.2026: Bau und Abnahme der Schritte 2 und 3

Gebaut im BetaView-Baustrang (Schritt 2: PR 2054, Schritt 3: PR 2061), abgenommen vom Architekten. Die Tests mit
echtem Modell liefen mit gemma4:12b über Ollama (Kontextlänge 32768) gegen die Attrappe mit erfundenem Bestand.

### Was sich gegenüber der Entscheidung geändert hat

Alle Änderungen entstanden aus Fehlläufen des Modelltests. Der Grundsatz blieb: Ein Mangel wird in der Ausgabe
behoben, die das Modell an dieser Stelle ohnehin liest, nicht durch weitere Regelsätze.

- **Vollständigkeit wird nie stillschweigend bejaht.** Die Suche sagt „NICHT GANZ GELESEN“, wenn die Seite mehr
  Treffer nennt, als sie zeigt, oder ein Blättern anbietet, und sie sagt ausdrücklich, wenn die Seite dazu nichts
  zeigt.
- **Die Ausgabe führt durch die Erkundung.** Nach jedem Tag nennt sie die noch offenen Tage („NOCH OFFEN“), danach
  die Beispiele, die noch zu lesen sind („NOCH ZU LESEN“), je Typ mit Job und Uhrzeit. Das ausführliche Vorgehen
  steht im Überblick, die Regeln der Systemnachricht sind kurz.
- **Zeitraum.** Ohne Angabe gilt `letzte_7_tage`, und die Ausgabe nennt den gesuchten Zeitraum. Eine ungültige
  Angabe wird mit den gültigen Formen abgelehnt; vorher wurde sie stillschweigend zu 7 oder 60 Tagen. `letzte_N_tage`,
  `letzte_N_stunden` und `letzte_N_minuten` gelten für jedes N ab 1. Der Überblick
  nennt das heutige Datum; vorher erfand das Modell Daten.
- **Ein Typ, viele Generationen.** Trifft eine Suche genau einen Typ, zeigt sie seine Generationen als Zeilen
  (Datum, Uhrzeit, Job, Kennung) statt einer Gruppe mit einem Beispiel, und sie sagt, dass die Trefferliste den
  Inhalt nicht zeigt. Vorher lag die zweite Generation nur hinter `zeilen=true`, und das Modell verglich zweimal
  dasselbe Exemplar.
- **Exemplar-Kopfzeile.** Jede Seite von `betaview_liste_lesen` beginnt mit Datum, Uhrzeit, Form, Extension,
  Report, Job und Seitenzahl des Exemplars. Vorher sahen zwei Generationen im Verlauf gleich aus.
- **Typenliste.** Die Überschrift eines Typs ist `form.extension.report`, so wie die Verdichtung ihn am
  Zeilenanfang nennt; den Titel trägt das Modell nach dem Lesen darunter ein. Ein ganzer Typname im Feld Form wird
  auf Form, Extension und Report verteilt, und die Ausgabe nennt die verwendeten Filter. Gibt es die Typenliste
  schon, beginnt der Überblick mit dem Hinweis darauf und lässt die Beispielmuster der Installation weg.
- **`betaview_liste_lesen` hat kein `ab`**; lange Listen werden seitenweise gelesen.

### Änderungen an gemeinsamen Teilen

- `ChatToolset.questionEnded()`: `ChatTurn.finish` meldet den Werkzeugen das Ende der Frage; BetaView schließt
  dann die Reiter, die während der Frage entstanden sind.
- `ChatToolset.documents(DocumentChatTools)`: Werkzeuge einer Perspektive erfahren die Dokumente des Chats, wenn
  die Schreibumgebung an ist.
- `ChatToolset.unfinished()`: Will das Modell antworten, solange ein Werkzeugsatz offene Arbeit meldet, bekommt es
  den Hinweis einmal je Stand zurück. BetaView meldet nur dann etwas, wenn das Modell in dieser Frage die
  Typenliste selbst angelegt oder geändert hat. Eine unvollständige Suche allein löst nichts aus (Bedingung des
  Architekten, Lehre aus der Schreib-Erinnerung, PR 2044).
- `abschnitt_lesen` ohne `abschnitt` liest das ganze Dokument; mit `abschnitt` unverändert.
- `ChatTurn` prüft bei Ollama je Runde, ob die Anfrage in die Kontextlänge passt, lagert ältere Inhalte als Bezug
  aus oder scheitert mit der nötigen Kontextlänge, statt still zu kürzen. Vorgabe der App für die Kontextlänge:
  8192 (`AiServiceSettings.DEFAULT_CONTEXT_TOKENS`).

### Ergebnis der Modelltests

| Test | Ergebnis auf dem Endstand |
|---|---|
| Tagesablauf und Empfänger allein aus der Typenliste | dreimal grün |
| Zwei Generationen eines Typs vergleichen | viermal grün seit der Zeilenausgabe bei einem Typ |
| Erkundung, kleines Szenario (4 Typen, 3 Tage) | einmal vollständig grün, einmal an einer Zeitraumform gescheitert, die seitdem gilt |
| Erkundung, großes Szenario (12 Typen, 7 Tage) | grün in Lauf 10 auf dem Stand von PR 2054; auf dem Endstand nicht bis zum Ende lauffähig, weil Ollama auf dem Testrechner nach 16 bis 27 Anfragen am Arbeitsspeicher abstürzt |

### Grenzen

- Die Erkundung braucht rund 32.000 Token Kontext; mit der Vorgabe 8192 passt sie nicht.
- gemma4:12b arbeitet die Erkundung nicht verlässlich zu Ende: Es bricht mit einer Ankündigung ab oder trägt Typen
  als „noch nicht gelesen“ ein. Die Typenliste sagt dann, was fehlt; geraten wird nicht.
- gpt-oss:20b lieferte über Ollama eine leere Antwort; mit einem größeren Modell ist nichts belegt.
- Gegen das echte BetaView ist weiterhin nichts geprüft (Abschnitt „Was nur das echte BetaView zeigt“).
