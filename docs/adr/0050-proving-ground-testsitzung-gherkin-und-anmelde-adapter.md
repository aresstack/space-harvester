# ADR 0050: Proving Ground – Testsitzung, Gherkin mit Java-Schritten und Webseiten-Bibliothek mit Anmelde-Adapter

- Status: **Angenommen** (28.11.2026). Angelo hat am 28.11.2026 um 23:06 MEZ auf der Entscheidungskarte „Ja, Gherkin
  plus Java-Schritte“ gewählt. Damit gilt der Plan; zuerst laufen der Versuch (Schritt 0b) und die
  Schritte 1 bis 3 (Abschnitt 10). Was nicht Angelos Wortlaut ist, steht in Abschnitt 11 als Entscheidung des
  Architekten.
- Stand 30.11.2026: Schritte 1 bis 3 gebaut (#1818, #1825, #1826, #1847). Schritt 5 (Gherkin auf Cucumber-JVM) und
  Schritt 6 (Export als Cucumber-Paket) im PR nach #1847; Cucumber läuft über seine eigene Laufzeit, nicht über
  `cucumber-junit-platform-engine` (Abschnitt 9, Nachweis-Test `GherkinRunTest`).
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
- **Geheime Werte im Seitenzustand:** Der Recorder ersetzt ein getipptes Passwort nur im Text und im Code der Aktion.
  Der Seitenzustand (ARIA-Schnappschuss) der folgenden Aktionen enthält den Wert des Passwortfelds im Klartext
  (Befund aus dem Versuch 0b). Deshalb gilt für alles, was gespeichert, angezeigt oder an ein Modell gegeben wird:
  Kein in ein Passwortfeld getippter Wert und kein geheimer Wert der Rolle (Passwort, Einmalcode, geheime Felder) steht
  in einem Seitenzustand, auch nicht im erwarteten Wert einer Prüfung des Seitenzustands.
- **Ergebnis des Versuchs 0b (29.11.2026):** Bericht unter `proving-ground/versuch-0b/bericht.md` in den
  Projektdateien. Gemessen wurden gemma4:12b und gpt-oss:20b an einer erfundenen Sitzung mit 31 Aktionen und fünf
  Testfällen, jede Fassung einmal. Zerlegen und Zuordnen gelangen in allen acht Läufen (Zuordnung in sieben). Die
  Prüfung stimmte nur mit gesprochenen Bemerkungen brauchbar (gpt-oss:20b vier von fünf, gemma4:12b drei von fünf);
  mit Knöpfen allein trugen beide Modelle beim fehlgeschlagenen Testfall den Fehler als Erwartung ein. Ohne
  Rückmeldung schlugen beide eine Prüfung aus dem Seitenzustand vor statt „Prüfung fehlt“. Nicht gemessen:
  gpt-oss-120b, die Modelle des Dienstrechners, eine echte, lange Sitzung und die Streuung von Lauf zu Lauf.
  Daraus folgt für Schritt 8:
  1. „Prüfung fehlt“ setzt der Code durch, nicht die Anweisung an das Modell: Eine Prüfung, zu der keine Rückmeldung
     und keine Bemerkung des Testers gehört, ist ein unbestätigter Vorschlag und wird nie als Prüfung übernommen.
     Ein Ergebnis ohne Knopf oder Bemerkung ist „unbekannt“.
  2. Bei „nicht bestanden“ fragt die Rückmeldung nach der Erwartung („Was hättest du erwartet?“), damit die Prüfung
     die Erwartung beschreibt und nicht den Fehler (Schritt 3).
  3. Die Antwort des Modells wird im Code auf ihre Form geprüft: jede Aktion genau einer Zeile zugeordnet, keine
     Aktion in einer Dann-Zeile.
  4. Der Versuch legt kein Modell fest; die Modellzeile bleibt einstellbar. Gemessen ist nur, dass gemma4:12b dafür
     nicht genügt hat.
- **Auswertung:** immer auf Klick, immer mit Streaming, ohne feste Grenzen für Runden oder Länge.

## 9. Cucumber-JVM als normale Abhängigkeit

Cucumber-JVM (Stand 8.1.0, `io.cucumber:cucumber-java`) kommt wie jede andere Fremdbibliothek als Gradle-Abhängigkeit
aus Maven Central, eingetragen im Versionskatalog `gradle/libs.versions.toml`. `cucumber-java` zieht `cucumber-core`
und dessen Module selbst nach. **Cucumber wird nicht nachgebaut und nicht selbst gebaut.**

- JUnit-Klassen laufen in der App über die echte JUnit-Laufzeit (`junit-platform-launcher` mit `junit-jupiter-engine`),
  nicht über einen eigenen Ablauf: Eine von Hand geschriebene Klasse muss in der App laufen wie bei den Programmierern
  (Nachtrag 1b vom 28.11.2026 nach dem Review von #1818). Ob Cucumber in der App über seine eigene Startklasse oder
  über `cucumber-junit-platform-engine` auf derselben Laufzeit läuft, entscheidet Schritt 5 am Nachweis-Test.
  **Ergebnis (30.11.2026):** über Cucumbers eigene Laufzeit (`io.cucumber.core.runtime.Runtime`) mit dem Class-Loader
  der übersetzten Schritte und den Schritt-Klassen beim Namen. Die JUnit-Engine lädt Schritte nur mit ihrem eigenen
  Class-Loader und findet zur Laufzeit übersetzte Klassen nicht. Cucumbers JSON-Modul wird zur Laufzeit nicht
  gebraucht. Das exportierte Paket (Schritt 6) startet dagegen ganz normal über `cucumber-junit-platform-engine`.
- Schritt 5 beginnt mit einem Nachweis-Test: ein deutsches `.feature` mit erfundenem Inhalt und eine zur Laufzeit
  übersetzte Schritt-Klasse (`@Angenommen`, `@Wenn`, `@Dann`); dazu eine Zeile ohne Schritt, die als „nicht
  umgesetzt“ erkennbar ist. Der Test zeigt auch, ob Cucumbers JSON-Modul mit der vorhandenen Jackson-Fassung läuft.

**Berichtigung vom 28.11.2026, 23:32 MEZ.** Die erste Fassung dieses Abschnitts verlangte Cucumber als unveränderte
Quellkopie unter `libs/` und stellte eine Machbarkeitsprüfung (Schritt 0a) davor. Grundlage war eine Regel „neue
Fremdbibliotheken nie von Maven Central“. Diese Regel stammt nicht von Angelo. Sie entstand am 28.11.2026 in PR #1784,
als in einem von sechs CI-Jobs Maven Central einmal mit 429 antwortete, und wurde ohne Prüfung ihrer Herkunft
übernommen. Angelo dazu am 28.11.2026 um 23:32 MEZ: „Wir verwenden die ganze Zeit über Maven Central. Wir haben die
ganze Zeit über einfach in Gradle Dependency aus Maven Central importiert.“ Die Prüfung 0a hatte ergeben, dass sich
Cucumber nicht nur mit Java aus Quellen bauen lässt (die Berichtsseite von `html-formatter` entsteht bei Cucumber mit
Node.js). Das ist ohne Belang, weil niemand Cucumber selbst bauen muss. Das CI-Thema (in PR-Läufen ist der
Gradle-Cache nur lesbar, ein einzelnes 429 macht den Lauf rot) behebt der CI-Strang. Die vorhandenen Quellkopien
`libs/googleauth` und `libs/commons-codec` bleiben, wie sie sind; sie funktionieren, und es gibt keinen Fehler, der
einen Umbau verlangt.

## 10. Reihenfolge

| Schritt | Was | Braucht |
|---|---|---|
| 0a | entfällt (Berichtigung in Abschnitt 9): Cucumber kommt als normale Abhängigkeit aus Maven Central | – |
| 0b | Versuch: Die echten Modelle werten eine erfundene Sitzung aus. Erledigt am 29.11.2026, Ergebnis Ja mit Auflagen (Abschnitt 8) | nichts |
| 1 | Java-Editor in der Mitte: Java des gewählten Testfalls immer sichtbar, bearbeitbar, ausführbar; freie JUnit-Klassen | nichts |
| 2 | Webseiten-Bibliothek mit Rollen und Anmelde-Adapter; Tests melden sich darüber an | nichts |
| 3 | Testsitzung: durchgehende Aufnahme, Protokoll, Rückmeldung, Bemerkungen, Platzhalter; Testfälle von Hand herausschneiden | Schritt 2 |
| 3b | Passwortwechsel einer Rolle auf Klick: neues Passwort auf der Webseite setzen und in den KeePass-Eintrag der Rolle schreiben. Gebaut am 30.11.2026 (docs/PROVING_GROUND.md, Abschnitt 11) | Schritt 2; gebaut wird nach Schritt 3 |
| 4 | Chat-Browser mit Rolle und unsichtbarer Anmeldung (Anschlussstelle zuerst in research4j, dann Sync) | Schritt 2 |
| 5 | Gherkin in Proving Ground, zuerst der Nachweis-Test aus Abschnitt 9; heutige Testfälle laufen als Schritte weiter | Schritt 1 |
| 6 | Export als Cucumber-Paket (`.feature`, Java-Schritte, Startklasse für JUnit 5); der JUnit-Export bleibt | Schritt 5 |
| 7 | Chat-Werkzeuge für Proving Ground. Für Gherkin aus einer Sitzung gebaut am 01.12.2026 (docs/PROVING_GROUND.md, Abschnitt 12); Durchklicken offen | Schritt 5; für das Durchklicken Schritt 4 |
| 8 | Die KI wertet die Testsitzung aus, mit den Auflagen aus dem Versuch 0b (Abschnitt 8). Gebaut am 01.12.2026 in zwei Stufen nach Angelos Festlegung: Schritte aus der erzählten Aufnahme annotieren, Feature aus bekannten Schritten zusammensetzen, beides als Vorschlag (docs/PROVING_GROUND.md, Abschnitt 12) | Schritt 3, 5 und 7 |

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
9. Ein Versuch (0b) steht vor dem großen Bau.
10. JUnit-Klassen laufen über die echte JUnit-Laufzeit, nicht über einen eigenen Ablauf (Abschnitt 9).
11. Ein Java-Testfall kann keine Vorbedingung sein, weil er als ganze Testklasse läuft. Ein aufgenommener Testfall,
    den andere als Vorbedingung benutzen, wird beim Bearbeiten deshalb nicht umgestellt, sondern als Java-Testfall
    kopiert. Ein aus einer Aufnahme entstandener Java-Testfall lässt sich auf seine Aufnahme zurückstellen.
12. Der Passwortwechsel aus WD4J kommt als eigener Schritt 3b nach der Testsitzung (Angelo, 29.11.2026, 00:35 MEZ,
    auf der Karte: „Ja, nach der Testsitzung“). Er läuft nur auf Klick. Das neue Passwort wird erst in den
    KeePass-Eintrag geschrieben, wenn der Benutzer bestätigt hat, dass die Webseite es angenommen hat. Es geht nie
    an ein Modell und steht in keinem Protokoll. Die Passwortregeln sind Einstellungen der Webseite.

## 12. Offene Punkte

- **Anmeldung, zu der die Anwendung per JavaScript schickt:** Der Wächter erkennt die Weiterleitung mit Statuscode,
  wie `LoginRedirectSentry` in WD4J. Schickt eine Anwendung den Browser per JavaScript zur Anmeldeseite (das kommt bei
  zentraler Anmeldung vor), sieht er das nicht. Ob und wie das erkannt wird, ist offen; es wird angegangen, sobald eine
  eingetragene Webseite es braucht.
- **Kontext je Rolle im Chat-Browser:** ob getrennte Kontexte je Rolle zu den dauerhaften Profilen aus
  research4j #1 passen, klärt Schritt 4.
- **Jackson:** Laut Prüfbericht 0a ist Cucumbers Modul `messages-ndjson` gegen Jackson 3.3.0 gebaut, der Space Harvester hat 3.1.5. Ob das zusammen läuft, zeigt der Nachweis-Test in Schritt 5.
- **Erweiterung im ferngesteuerten Firefox:** siehe Abschnitt 8; klärt der Strang der Websuche.

## 13. Grenzen

- Kein eigener Nachbau von Cucumber, kein zweiter Übersetzer, kein eigener Player neben Playwright.
- Kein WD4J-Unterbau (Browsersteuerung, Recorder, eigene Ereignisse).
- Zugangsdaten nie in Dateien, Protokollen, Meldungen oder beim Modell; Adressen nur aus KeePass.
- Nichts ohne Klick: Testsitzung, Mikrofon, Auswertung und Übernahme eines Entwurfs startet der Benutzer.
- Nur Java. Fremdbibliotheken kommen als Gradle-Abhängigkeit aus Maven Central.
- Testdaten, Beispiele und Bilder in Repository, Tests und Dokumenten sind erfunden.
