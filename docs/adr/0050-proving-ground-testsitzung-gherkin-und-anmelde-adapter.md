# ADR 0050: Proving Ground – Testsitzung, Gherkin mit Java-Schritten und Webseiten-Bibliothek mit Anmelde-Adapter

- Status: **Angenommen** (28.11.2026). Angelo hat am 28.11.2026 um 23:06 MEZ auf der Entscheidungskarte „Ja, Gherkin
  plus Java-Schritte“ gewählt. Damit gilt der Plan; zuerst laufen die zwei Prüfungen (Schritt 0a und 0b) und die
  Schritte 1 bis 3 (Abschnitt 10). Was nicht Angelos Wortlaut ist, steht in Abschnitt 11 als Entscheidung des
  Architekten.
- Quellen (Angelos Nachrichten vom 28.11.2026, Zeiten in MEZ):
  - 22:45: „Also ich finde, dass dieser JUnit-Test als Java-Code tatsächlich ein zentrales Feature ist, weil nämlich
    der Fachbereich, der die Sachen beauftragt, dann die Software testen kann, dabei diese Tests ausführen kann und
    dann wiederum […] die Tests an die Programmierer geben kann und sagen kann, die sollen das fest einbauen als
    Test.“ Und: „Deswegen würde ich das eigentlich gerne, diesen Java-Code zentral auch anzeigen irgendwie. Und ich
    würde das sogar diesem When vorziehen. […] Und ich würde diesen Java-Code eigentlich fast ungefragt immer
    anzeigen. Auch in einer kleinen Java-Editor. Wir haben ja schon dieses Text-Area haben wir sowieso schon drin für
    COBOL und NSP.“
  - 22:46: „Das heißt, man könnte sogar die Testklassen direkt als Java-Code ausführen.“ Und: „Das heißt, ich könnte
    die ganzen Tests tatsächlich in Java schreiben.“
  - 22:48: „mit Java könnte man auch noch Cucumber dazu nehmen, weil Cucumber wird ja im Endeffekt auch auf JUnit
    gemappt. Das heißt, man könnte tatsächlich anfangen, die ganzen Sachen als Fachbereich verständlichen Code
    beziehungsweise als für Manager taugliche Beschreibungen zu formulieren und das am Ende dann doch als Java-Code
    ausführen.“
  - 22:49: „Ich weiß tatsächlich nicht, ob wir das so machen müssen, dass der Code ab dann eine Quelle wird oder ob
    sich das nicht ändert, wenn wir das jetzt auf Cucumber umstellen sollten, weil dann müssen nachher nur noch die
    Steps implementiert werden in Java.“
  - 22:51: „wenn quasi der Chat dann die Rolle des Managers übernimmt, was zu testen ist, und der Chat quasi die
    Testfälle schreibt, also die Abnahmekriterien, […] und der Programmierer das dann nachher noch irgendwie füllt
    mit Java-Code, so kenne ich das eigentlich“. Und: „Bevor wir das überhaupt irgendwas ändern, brauchen wir einen
    Plan.“
  - 22:52: „Interessant wäre es ja auch, wenn ich dem Chat ermögliche, die zu testende Seite selber zu besuchen. Wir
    haben ja schon diese Websuche, dieses Webtool mit dem Globus“.
  - 22:54: „Die Anmeldung läuft ja über KeyPass, die sollte eigentlich automatisiert laufen an dem Chat vorbei.“
  - 22:55: „Wenn man diesen Anmeldecode außerdem wieder zur Laufzeit kompiliert, könnte man sich jederzeit so einen
    neuen Adapter schreiben, der die Anmeldung übernimmt.“ Und: „stellen wir das so vor, dass man eine Bibliothek für
    Webseiten bekommt. Man trägt die Webseite an und hinterlegt da den Anmeldeadapter.“
  - 22:56: „Wichtig ist, dass die KI in verschiedenen Rollen unterwegs sein kann, weil die Rolle darüber
    entscheidet, welche Benutzerdaten verwendet werden zur Anmeldung. Das muss der Adapter auch können.“
  - 22:57: „Die KI geht einfach auf die Seite, als ob es eine öffentliche oder offene Seite wäre. Sie muss nur die
    Rolle angeben und die Rolle bestimmt, welche Berechtigung sie kriegt.“ Und: „Wenn der Test keine verschiedenen
    Rollen erfordert, dann kann man halt sagen, es gibt eine Default-Rolle und dann ist das immer ein bestimmter
    Benutzer.“
  - 23:02 (Leitbild): „Deswegen wäre es halt richtig cool, wenn wir ein Produkt kriegen, was die ganze Zeit über
    aufzeichnet. […] Also die nehmen halt diesen Browser, zeichnen die ganze Zeit über auf und eine KI würde
    selbstständig erkennen, was ein Test ist und wann der beendet ist oder so. […] man baut zusätzliche Buttons ein
    für die KI, dass man der KI irgendwas mitteilt, was getestet wurde, was das Abnahmekriterium ist oder so, aber
    möglichst niederschwellig […]. Und wir haben ja sowieso schon die Spracheingabe implementiert. Das heißt, man
    könnte jetzt halt überlegen, dass der Tester nebenbei einfach irgendwas brabbelt und beim Testen einfach erzählt.
    […] Dass man halt auch immer aufzeichnet, wann was passiert ist und wann was gesagt wurde.“
  - 23:07: Die Knöpfe für die Rückmeldung möchte er als Erweiterung direkt im ferngesteuerten Browser: „eine Extension
    […], die dann halt im Browser direkt angezeigt wird und wo man direkt klicken kann, bestanden, nicht bestanden und
    so weiter.“
  - 23:08: „der Playwright Recorder injiziert ja schon seine Knöpfe in den Browser. Da könnten wir uns natürlich auch
    dranhängen vielleicht. […] Weil ich halt nicht so der Fan bin von diesen JavaScript-Injektionen. Die können halt
    teilweise das Ergebnis verfälschen. Also ich würde das halt eher minimieren und wenn es geht, halt eine richtige
    Extension dafür verwenden, die halt den Webseiteninhalt nicht verändert.“
- Tickets und frühere Festlegungen:
  - [#1153](https://github.com/aresstack/space-harvester/issues/1153) (Angelo, 22.11.2026) ist die Vorgabe für Proving
    Ground. Daraus gilt hier weiter: Playwright4j als Unterbau; der selbst geschriebene WD4J-Unterbau wird nicht
    übernommen, WD4J ist fachliche Referenz; die Ausführung läuft ohne Oberfläche; für den Chat „perspektivenabhängige
    lesende Tools für aktuelle Testfälle, Schritte und Testergebnisse“, und „KI-Änderungen bzw. Testausführung später
    nur mit eindeutiger Benutzeraktion/Freigabe“. „Vollständige KI-gesteuerte Testgenerierung“ war nicht Teil der
    ersten Lieferung und „kann später eigene Tickets erhalten“; dieses ADR ist der Plan dafür.
  - aresstack/research4j #1 (Angelo, 26.11.2026): installierter Firefox mit eigenem, dauerhaftem Profil der App und
    Zugriffsregeln des Hauses. Schritt 4 muss dazu passen.
  - [docs/PROVING_GROUND.md](../PROVING_GROUND.md): Aufnahme über Playwrights Recorder, Wiedergabe über Playwrights
    eigenen Java-Code, Testmodell aus WD4J.
  - Weitere Tickets zu Cucumber, Gherkin, JUnit-Export, Anmelde-Adaptern oder Rollen gibt es am 28.11.2026 in
    space-harvester, mainframemate, askai, enterprise-ai-client, research4j und playwright4j nicht.
- Bezüge: [ADR 0027](0027-beobachter-statt-abfragen.md) (kein Polling),
  [ADR 0049](0049-mission-control-auf-flowable-cmmn.md) (etablierte Bibliotheken statt Eigenbau, nur Java).

## 1. Entscheidung in einem Satz

Ein Testfall ist ein lesbarer Text in **Gherkin** (Angenommen, Wenn, Dann), und **Java steht nur in den Schritten
dahinter**; ausgeführt wird mit **Cucumber-JVM**. Beides sind Quellen, keines wird aus dem anderen erzeugt. Das
Leitbild ist die **Testsitzung, die immer aufzeichnet** und aus der die KI Testfälle vorschlägt. Die Anmeldung läuft
über eine **Webseiten-Bibliothek mit Rollen und Anmelde-Adapter**, gemeinsam für Tests und Chat und für die KI
unsichtbar.

## 2. Leitbild: die Testsitzung

1. Der Tester wählt Webseite und Rolle und startet mit einem Klick eine Testsitzung. Die Anmeldung macht der Adapter
   (Abschnitt 6); sie ist kein Teil der Aufnahme.
2. Er testet wie immer. Jede Aktion landet mit Zeitstempel in einem **Sitzungsprotokoll**, dazu der Zustand der Seite
   bei jeder Aktion (Playwrights ARIA-Schnappschuss, den `store.TestCaseFile` heute beim Speichern verwirft).
3. Rückmeldung gibt er nebenbei und freiwillig: „bestanden“ und „nicht bestanden“ mit Grund, die Prüfungen des
   Recorders (sichtbar, Text, Wert) und gesprochene Bemerkungen über die vorhandene Spracheingabe. Alles trägt
   Zeitstempel derselben Uhr.
4. Auf Klick wertet die KI die Sitzung aus: Sie zerlegt sie in Testfälle, schreibt je einen Gherkin-Entwurf, ordnet
   die aufgenommenen Aktionen den Zeilen zu und schlägt die Prüfung vor.
5. Ein Mensch übernimmt Entwürfe per Klick. Übernommene Testfälle sind gewöhnliche Testfälle nach Abschnitt 3.

Das Sitzungsprotokoll ist **Rohmaterial**, keine Quelle. Es bleibt liegen, damit eine Sitzung neu ausgewertet werden
kann; die Tests selbst liegen als Gherkin plus Java-Schritte vor.

Die KI liefert **nur Entwürfe**. Zwei Grenzen sind fachlich und werden nicht wegautomatisiert:

- **Abnahmekriterium:** Aus Klicks allein ist es nicht erkennbar, weil der Tester das Ergebnis nur ansieht. Die KI
  stützt sich auf Knöpfe, Bemerkungen, Prüfungen des Recorders und den Seitenzustand. Fehlt das alles, markiert sie
  „Prüfung fehlt“ und erfindet keine Prüfung.
- **Wiederholbarkeit:** Ein Testfall aus der Mitte einer Sitzung hängt oft an Daten, die früher in der Sitzung
  entstanden sind. Die KI markiert solche Abhängigkeiten; behoben werden sie mit Angenommen-Schritten und Variablen
  durch einen Menschen.

## 3. Quelle der Wahrheit

1. **Der Text (`.feature`) sagt, was geprüft wird.** Ihn schreiben Fachbereich, Tester oder der Chat.
2. **Der Schritt (Step-Definition in Java) sagt, wie.** Er entsteht durch Aufnehmen oder von Hand. Es sind gewöhnliche
   Step-Definitionen von cucumber-java; derselbe Code läuft in der App und beim Entwickler.
3. **Eine Gherkin-Zeile ist ein fachlicher Schritt** aus mehreren aufgenommenen Aktionen, nicht eine Zeile je Klick.
4. **Aufnehmen ist ein Eingabeweg.** Ein aufgenommener Schritt bleibt über die Schritt-Tabelle bearbeitbar (Playwrights
   Aktionen als JSONL wie heute), bis jemand sein Java von Hand ändert. Ab dann ist das Java die Quelle **dieses
   Schritts**; die anderen Schritte berührt das nicht. Das ist Angelos Wahl vom 28.11.2026, 22:49 MEZ („Code wird ab
   dann die Quelle“), angewandt auf den Schritt statt auf den ganzen Testfall.
5. **Heutige Testfälle bleiben lauffähig, nichts wird neu aufgenommen.** Ein heutiger Testfall wird zu einem Schritt,
   so wie heute schon ein Testfall „Anmelden“ als Vorbedingung dient. Vorbedingungen werden zu Angenommen-Zeilen.
6. **Freie JUnit-Klassen bleiben daneben erlaubt.** Wer einen Test ganz in Java schreibt (Schritt 1), bekommt eine
   eigene Testklasse im Projekt. Sie läuft wie heute der JUnit-Export und ist kein Gherkin-Testfall.
7. **Vorgabe ist Deutsch** (`# language: de`), je Datei umstellbar. Gherkin 43 kennt „Funktionalität“, „Szenario“,
   „Angenommen“, „Wenn“, „Dann“, „Und“, „Aber“, „Grundlage“ und „Vorbedingungen“.

## 4. Bedienung

Die Feinheiten legt der UX-Manager fest. Fest stehen: In der Mitte steht der Gherkin-Text des Testfalls, darunter
immer sichtbar der Java-Code der gewählten Zeile im vorhandenen Editor (`app.ui.deck.editor`, Sprache Java gibt es in
`EditorLanguage` schon), bearbeitbar und ausführbar. Zeilen ohne Schritt sind als „noch nicht umgesetzt“ markiert.
Aufnehmen füllt die gewählte Zeile. Die Schritt-Tabelle mit Hooks und Vorbedingungen ist nachrangig. Bis Schritt 5
steht an der Stelle des Gherkin-Texts nichts, und der Editor zeigt den Java-Code des gewählten Testfalls.

## 5. Ein Übersetzer für Java zur Laufzeit

Testschritte, freie JUnit-Klassen und Anmelde-Adapter werden von **einem** Übersetzer übersetzt: dem, den Proving
Ground schon hat (`player.InMemoryCompiler` mit `player.LoaderClassPath`, javac im selben Prozess). Er wird dafür aus
dem Paket `player` herausgezogen und nicht verdoppelt.

- MainframeMates `de.bund.zrb.InMemoryJavaCompiler` wird dafür nicht 1:1 übernommen: Er nimmt den Klassenpfad aus
  `java.class.path`; in der ausgelieferten App liegen die Bibliotheken im App-Paket, wofür `LoaderClassPath` da ist.
- JShell (`de.bund.zrb.runtime.JShellExpressionCompiler`) ruft `JShell.create()` auf und führt den Code damit in einem
  eigenen Prozess aus. Dort fehlen der offene Browser und die Werte aus KeePass. Ganze Tests laufen deshalb nicht
  über JShell; für „eine Zeile ausprobieren“ kann es später dazukommen.
- Aus MainframeMate werden bei Bedarf die eigenen Ausdrücke als Java (`de.bund.zrb.runtime`,
  `ui/settings/ExpressionEditorPanel`) für eigene `{{funktion()}}` übernommen; das ist ein eigener späterer Auftrag.

## 6. Webseiten-Bibliothek, Rollen und Anmelde-Adapter

Eine Webseite wird einmal eingetragen; Tests und Chat benutzen denselben Eintrag.

| Feld | Inhalt |
|---|---|
| Name | wie die Webseite im Haus heißt |
| Rollen | Name der Rolle und ihr KeePass-Eintrag; eine ist die Standardrolle |
| Adresse | aus dem URL-Feld des KeePass-Eintrags; keine Adresse im Code, im Projekt oder in Vorgabewerten |
| Anmeldung erkennen | Weiterleitung auf die Anmeldeseite (Adress-Präfixe, Statuscodes), dazu die Erkennung des Chat-Browsers |
| Anmelde-Adapter | einer der drei Wege unten |
| Chat darf sich anmelden | Häkchen, Vorgabe aus |
| Aufzeichnungen dürfen an die KI | Häkchen, Vorgabe aus |

**Rollen** sind die heutigen Benutzer von Proving Ground (`model.TestUser`: Name, KeePass-Eintrag, Beschreibung;
`TestProject.defaultUser`; `run.UserSessions`: eigener Browserkontext je Benutzer; `app.proving.KeePassTestCredentials`).
Sie ziehen in die Bibliothek um; ein Testprojekt verweist auf seine Webseite. Nichts entsteht doppelt.

**Drei Wege zum Adapter.** Alle enden als Java auf Playwrights `Page` und werden vom Übersetzer aus Abschnitt 5
zur Laufzeit übersetzt; ein neuer Adapter braucht keinen neuen Build.

1. Über Felder, ohne Code: Selektoren für Benutzername, Passwort, Einmalcode und Absenden.
2. Aufnehmen: die Anmeldung einmal aufnehmen, wie der heutige Testfall „Anmelden“.
3. Eigenes Java nach der Schnittstelle `LoginStrategy` (anmelden mit Seite und Benutzer).

**Was aus `Miguel0888/WD4J` umzieht** (verschieben, nicht neu bauen): `tools/LoginStrategy` und
`tools/DefaultLoginStrategy` (dort angelegt, aber nirgends angeschlossen), der Anmeldeteil von `tools/LoginTool`, die
Felder aus `config/LoginConfig` und die Logik von `auth/LoginRedirectSentry` (einmal je Seitenaufruf, Sperre gegen
doppeltes Auslösen, kein Zurücknavigieren). Dabei ändert sich dreierlei: Passwort und Einmalcode kommen aus KeePass
statt aus der Benutzerdatei von WD4J; die Einstellung hängt an der Webseite statt am Benutzer; die Ereignisse kommen
von Playwright statt vom WD4J-Unterbau, den #1153 ausschließt.

**Was die KI sieht:** Sie ruft die Seite auf, als wäre sie offen, und gibt höchstens die Rolle an. Sie bekommt die
Namen der Rollen, nie Benutzername, Passwort oder Einmalcode. Space Harvester erkennt die Anmeldeseite, führt den
Adapter aus und gibt der KI erst die Seite danach. Ohne Angabe gilt die Standardrolle.

## 7. Der Chat

- Proving Ground bekommt einen eigenen Werkzeugsatz (`app.chat.ChatToolset`, Muster `artifact.DocumentChatTools`):
  Testfälle, Schritte und letzte Ergebnisse lesen; vorhandene Schritte auflisten, damit der Chat vorhandene
  Formulierungen wiederverwendet; einen Gherkin-Entwurf schreiben.
- Ein Entwurf wird erst durch einen Klick des Benutzers übernommen (#1153).
- Grundlage sind die Wissenswerkzeuge des Bereichs (Seiten, Tickets) mit unveränderter KI-Freigabe und die
  Browser-Werkzeuge mit dem Globus (`BrowserMcpTools` in research4j), ergänzt um Rolle und Anmeldung nach Abschnitt 6.
- Die Rückfrage vor ändernden Browser-Aktionen je Website (`app.chat.browser.ChangeApprovals`) bleibt.
- Später, je als eigener Auftrag: Der Chat führt Tests mit Freigabe aus; der Chat schlägt das Java eines Schritts vor.

## 8. Testsitzung im Einzelnen

- **Protokoll:** eine Folge von Einträgen mit Zeitstempel: Aktion (Playwrights `ActionInContext` samt `code` und
  Seitenzustand), Rückmeldung (bestanden, nicht bestanden, Grund), Bemerkung (Text mit Anfang und Ende).
- **Platzhalter ohne KI:** Passwortfelder ersetzt der Recorder schon. Neu werden der getippte Benutzername und der
  getippte Einmalcode erkannt, indem das Getippte mit den gültigen Werten der Rolle verglichen wird, und durch
  `{{user.login}}` und `{{otp()}}` ersetzt.
- **Knöpfe für die Rückmeldung:** Angelos Vorgabe ist, Eingriffe in die Seite so gering wie möglich zu halten, weil
  eingespritztes JavaScript das Ergebnis verfälschen kann. Die Reihenfolge ist deshalb:
  1. eine echte Erweiterung im ferngesteuerten Browser, die den Seiteninhalt nicht verändert. Ob sie sich dort
     installieren lässt, prüft der Strang der Websuche am Code.
  2. nur wenn das nicht geht: zusätzliche Knöpfe an der Werkzeugleiste, die Playwrights Recorder ohnehin in die Seite
     setzt.

  Unabhängig davon gibt es dieselben Knöpfe in der Werkzeugleiste von Proving Ground (Entscheidung des Architekten):
  Sie verändern die Seite gar nicht und funktionieren auch, wenn der Administrator Erweiterungen sperrt. Für die
  Rückmeldung wird kein weiteres Skript in die Seite gesetzt.
- **Sprache:** Das Mikrofon läuft nur nach ausdrücklichem Klick und sichtbar. Gespeichert wird nur der Text mit
  Zeitstempel, kein Ton.
- **Daten an die KI:** Das Protokoll enthält getippte Texte und Seiteninhalte der Testanwendung. Es geht nur an die
  KI, wenn es für die Webseite erlaubt ist (Abschnitt 6). Passwörter und Einmalcodes gehen nie mit.
- **Auswertung:** immer auf Klick, immer mit Streaming, ohne feste Grenzen für Runden oder Länge.

## 9. Cucumber-JVM als Quellkopie

Stand ist Cucumber-JVM 8.1.0. `cucumber-java` braucht `cucumber-core`; dieser verlangt fest: `cucumber-gherkin`,
`cucumber-gherkin-messages`, `cucumber-plugin`, `datatable`, `docstring` (alle aus dem Cucumber-JVM-Projekt), dazu aus
eigenen Projekten `gherkin`, `messages`, `messages-ndjson`, `cucumber-expressions`, `tag-expressions`,
`ci-environment`, `html-formatter`, `junit-xml-formatter`, `testng-xml-formatter`, `pretty-formatter`,
`teamcity-formatter`, `usage-formatter`, `cucumber-json-formatter`, sowie `jspecify` und `apiguardian-api`. Das sind
gut 20 Module, und jedes kommt nach der geltenden Regel als unveränderte Quellkopie unter `libs/`.

- `cucumber-java` erzeugt seine Sprach-Annotationen beim Bau mit einem eigenen Generator
  (`io.cucumber.java.codegen.GenerateI18n`); der Gradle-Bau muss das nachstellen.
- Die App startet Cucumber direkt, so wie sie heute den JUnit-Export ohne JUnit-Laufzeit startet.
  `cucumber-junit-platform-engine` brauchen nur die Entwickler im Export.
- Annahme, nicht geprüft: `html-formatter` bringt eine fertige Webseite mit, die außerhalb von Java entsteht.

Deshalb ist Schritt 0a eine Machbarkeitsprüfung mit dem Ergebnis Ja oder Nein. **Cucumber wird nicht nachgebaut.**
Bei Nein geht genau eine Frage an Angelo.

## 10. Reihenfolge

| Schritt | Was | Braucht |
|---|---|---|
| 0a | Machbarkeit: Cucumber-JVM als unveränderte Quellkopie, nur mit Java und Gradle; ein deutsches `.feature` läuft in einem Test mit einer zur Laufzeit übersetzten Schritt-Klasse | nichts |
| 0b | Versuch: Die echten Modelle werten eine erfundene Sitzung aus; Ergebnis sind Beispiele und ein Ja oder Nein | nichts |
| 1 | Java-Editor in der Mitte: Java des gewählten Testfalls immer sichtbar, bearbeitbar, ausführbar; freie JUnit-Klassen | nichts |
| 2 | Webseiten-Bibliothek mit Rollen und Anmelde-Adapter; Tests melden sich darüber an | nichts |
| 3 | Testsitzung: durchgehende Aufnahme, Protokoll, Rückmeldung, Bemerkungen, Platzhalter; Testfälle von Hand herausschneiden | Schritt 2 |
| 4 | Chat-Browser mit Rolle und unsichtbarer Anmeldung (Anschlussstelle zuerst in research4j, dann Sync) | Schritt 2 |
| 5 | Gherkin in Proving Ground; heutige Testfälle laufen als Schritte weiter | 0a mit Ja, Schritt 1 |
| 6 | Export als Cucumber-Paket (`.feature`, Java-Schritte, Startklasse für JUnit 5); der JUnit-Export bleibt | Schritt 5 |
| 7 | Chat-Werkzeuge für Proving Ground | Schritt 5; für das Durchklicken Schritt 4 |
| 8 | Die KI wertet die Testsitzung aus | Schritt 3, 5 und 7; 0b mit Ja |

## 11. Entscheidungen des Architekten

Diese Punkte sind nicht Angelos Wortlaut. Sie folgen aus seinen Vorgaben oder aus dem Code; er kann widersprechen.

1. „Code wird ab dann die Quelle“ gilt je Schritt (Abschnitt 3, Punkt 4).
2. Freie JUnit-Klassen stehen neben den Gherkin-Testfällen (Abschnitt 3, Punkt 6).
3. Deutsch ist die Vorgabe für Gherkin.
4. Es gibt einen Übersetzer, den von Proving Ground; JShell ist nichts für ganze Tests (Abschnitt 5).
5. Die Benutzer von Proving Ground ziehen in die Webseiten-Bibliothek um.
6. Der Chat meldet sich nur bei Webseiten mit gesetztem Häkchen an; Aufzeichnungen gehen nur mit eigenem Häkchen an
   die KI; beide Vorgaben sind aus.
7. Das Mikrofon läuft nur nach Klick; gespeichert wird nur Text.
8. Die KI liefert nur Entwürfe und erfindet keine Prüfung.
9. Zwei Prüfungen (0a, 0b) stehen vor dem großen Bau.

## 12. Offene Punkte

- **Passwortwechsel:** WD4J kann ein neues Passwort erzeugen, auf der Webseite setzen und speichern
  (`LoginTool.changePassword`). Hier müsste dafür in KeePass geschrieben werden. Nicht Teil von Schritt 2; Angelo
  entscheidet vorher, ob es als eigener Schritt folgt.
- **Kontext je Rolle im Chat-Browser:** ob getrennte Kontexte je Rolle zu den dauerhaften Profilen aus
  research4j #1 passen, klärt Schritt 4.
- **`html-formatter`:** siehe Abschnitt 9; klärt Schritt 0a.
- **Erweiterung im ferngesteuerten Firefox:** siehe Abschnitt 8; klärt der Strang der Websuche.

## 13. Grenzen

- Kein eigener Nachbau von Cucumber, kein zweiter Übersetzer, kein eigener Player neben Playwright.
- Kein WD4J-Unterbau (Browsersteuerung, Recorder, eigene Ereignisse).
- Zugangsdaten nie in Dateien, Protokollen, Meldungen oder beim Modell; Adressen nur aus KeePass.
- Nichts ohne Klick: Testsitzung, Mikrofon, Auswertung und Übernahme eines Entwurfs startet der Benutzer.
- Nur Java; neue Bibliotheken nur als unveränderte Quellkopie unter `libs/`.
- Testdaten, Beispiele und Bilder in Repository, Tests und Dokumenten sind erfunden.
