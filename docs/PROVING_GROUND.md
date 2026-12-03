# Proving Ground: Prototyp und Testmodell (#1153)

**Stand:** 28.11.2026 · **Ticket:** [#1153](https://github.com/aresstack/space-harvester/issues/1153) · **Modul:** `:proving-ground`

Der Prototyp prüft die technische Voruntersuchung aus Angelos Auftrag vom 27.11.2026: Firefox über `:browser-runtime`
starten, mit dem originalen Playwright-Recorder aufzeichnen, die strukturierten Playwright-Aktionen speichern, laden
und bearbeiten, über die Playwright Java API abspielen und das Ergebnis mit Assertions und Trace auswerten. Eine
Oberfläche gibt es noch nicht (Perspektive kommt danach). WD4J (`Miguel0888/WD4J`) ist nur fachliche Referenz.

## 1. Aufbau

```text
proving-ground ──► browser-runtime ──► Playwright Java 1.62 + playwright4j (Playwright Core 1.62 in GraalJS)
```

| Teil | Klasse | Aufgabe |
|---|---|---|
| Recorder | `recorder.Recorder` | Startet den originalen Playwright-Recorder im Programm-Modus, sammelt die Schritte, hält Passwörter heraus |
| Interne Anbindung | `recorder.RecorderBridge` | Einzige Stelle mit Playwright-Interna (siehe 3) |
| Testfall | `model.TestCase`, `model.TestStep` | Schritte im Playwright-Format, Bearbeiten (ändern, einfügen, verschieben, löschen, Assertions ergänzen) |
| Speicher | `store.TestCaseFile` | JSONL-Datei wie Playwrights eigenes JSONL (siehe 2) |
| Wiedergabe | `player.TestPlayer`, `player.PlaywrightCode` | Spielt den Java-Code ab, den Playwrights Generator beim Aufnehmen schreibt (mit dem JDK übersetzt, über Playwright4j ausgeführt); Trace, Bildschirmfoto beim Fehler, Variablen (siehe 2a) |
| Ausdrücke | `expressions.*` | `{{name}}`, `{{funktion(arg;{{verschachtelt}})}}`, aus WD4J übernommen (siehe 6) |
| Testmodell | `model.TestProject`, `TestSuite`, `TestCaseEntry`, `Scope`, `StepBinding`, `TestUser` | Fachliches aus WD4J (siehe 6) |
| Projektdatei | `store.ProjectFile` | `projekt.json` neben den JSONL-Dateien |
| Ablauf | `run.ProjectRunner` | Hooks in WD4J-Reihenfolge, Vorbedingungen, je Benutzer ein Browserkontext, Prüfungen |
| Übersetzer | `compile.InMemoryCompiler`, `compile.LoaderClassPath` | Der eine Übersetzer für Java zur Laufzeit (ADR 0050, Abschnitt 5), auch im ausgelieferten App-Paket |
| JUnit-Klassen | `player.JUnitExport`, `player.JavaTestClass` | Export eines Testfalls als JUnit-Test; eine JUnit-Klasse (exportiert oder von Hand) übersetzen und über die echte JUnit Platform ausführen (Jupiter-Engine direkt am Launcher, `selectClass` auf die geladene Klasse; übersprungene und abgebrochene Tests erscheinen als solche) |

**Java-Code in der Mitte (ADR 0050, Schritt 1):** Ist ein Testfall gewählt, steht sein Java-Code links groß im Editor
des Command Deck, die Schritte rechts. Bei einem aufgenommenen Testfall ist es sein JUnit-Export samt Vorbedingungen;
ein Klick auf einen Schritt springt zu seiner Zeile. Mit der ersten Änderung wird er ein Java-Testfall: `javaFile` in
`projekt.json` nennt seine Klasse (`<suite>/<Klasse>.java`), sie ist ab dann seine Quelle, die aufgenommenen Schritte
bleiben zum Ansehen. Ein Java-Testfall läuft als ganze Klasse (seine Hooks gelten weiter, Vorbedingungen nicht) und
kann selbst keine Vorbedingung sein. Aufnehmen fügt den Code neuer Schritte an der Schreibmarke ein;
Übersetzungsfehler sind im Code unterstrichen.

Benutzen andere einen aufgenommenen Testfall als Vorbedingung, bleibt er eine Aufnahme: sein Code ist nur zum Lesen,
oben steht, wer ihn benutzt, und „Als Java-Testfall kopieren“ legt daneben einen Java-Testfall mit eigener Kopie der
Aufnahme an. Die Auswahl der Vorbedingungen bietet keine Java-Testfälle an. Ein Java-Testfall, der aus einer Aufnahme
entstand, lässt sich mit „Auf Aufnahme zurückstellen“ (mit Rückfrage) wieder abspielen; die `.java`-Datei bleibt liegen.

Der Testlauf startet seinen Browser mit `BrowserRuntime.ephemeral(headless, null, false)`: Wegwerfprofil und ohne die
Firefox-Einstellung „POST erneut senden immer annehmen“, damit ein Test nie still ein Formular erneut abschickt. Den
Kontext legt Proving Ground selbst mit den originalen `Browser.NewContextOptions` an (Viewport, Downloads, Storage
State, Sprache). Die Websuche startet unverändert mit der Einstellung.

## 2. Speicherformat (Vorschlag)

Eine Datei je Testfall, aufgebaut wie Playwrights `JsonlLanguageGenerator`: erste Zeile Kopf, danach eine Zeile je
Aktion. Eine Aktionszeile ist Playwrights `ActionInContext` genau so, wie der Recorder sie meldet, nur ohne den
ARIA-Schnappschuss der Seite zum Aufnahmezeitpunkt (den lässt auch Playwrights JSONL weg; bei `assertSnapshot` bleibt
er, dort ist er der Sollwert).

```text
{"provingGround":1,"name":"Anmeldung","playwright":"1.62.0"}
{"pageGuid":"page@…","action":{"name":"navigate","url":"http://…/","signals":[]},"startTime":…}
{"pageGuid":"page@…","action":{"name":"fill","selector":"internal:role=textbox[name=\"Name\"i]","text":"Angelo","signals":[]},…}
{"pageGuid":"page@…","action":{"name":"fill","selector":"internal:role=textbox[name=\"Passwort\"i]","text":"{{secret.Passwort}}","signals":[]},…}
{"pageGuid":"page@…","action":{"name":"assertText","selector":"internal:role=status","text":"Gespeichert: Angelo","substring":false,"signals":[]}}
```

Ergänzungen zu Playwrights Format sind `stepId`, eine feste ID je Schritt, und `code` (siehe 2a). Fachliches (Given/When/Then,
Variablen, Benutzer) verweist darüber auf die Aktion; Einfügen, Löschen, Verschieben und Bearbeiten ändern sie nicht.

Warum `ActionInContext` und nicht Playwrights JSONL-Zeile: Die JSONL-Zeile ist aus `ActionInContext` abgeleitet
(zusätzlich nur ein Locator-Objekt, das aus dem Selektor folgt). Wir speichern das Original und nichts doppelt. Kein
eigenes Aktionsmodell, keine Umwandlung; unbekannte Felder späterer Playwright-Fassungen bleiben erhalten.

### 2a. Playwright spielt ab (Angelo 28.11.2026: nur Java, kein Node.js)

JSONL ist bei Playwright nur ein Ausgabeformat des Recorders; Playwright selbst spielt es nicht ab. Deshalb läuft der
Recorder mit Playwrights Java-Generator (`Recorder.PLAYWRIGHT_LANGUAGE = "java"`), und jede Aktionszeile trägt
zusätzlich `code`: den Java-Code, den Playwright zu dieser Aktion schreibt, etwa
`page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Speichern")).click();`. Abgespielt wird genau
dieser Code: `PlaywrightCode` setzt um jeden Schritt eine Methode, übersetzt alles mit dem Java-Compiler des JDK
(`javax.tools`) und führt es über die Playwright-Java-API aus, hinter der Playwright4j Playwright Core in der JVM
(GraalJS) betreibt. Es gibt keine eigene Nachbildung der Aktionen und kein Node.js.

- Seiten werden über die Seiten-ID der Aufnahme gebunden, nicht über Playwrights Variablennamen (`page`, `page1`).
- Zeichenketten mit `{{...}}` werden erst beim Abspielen aufgelöst (`v.apply("…")`); Passwörter stehen auch im Code nur
  als `{{secret.<Feld>}}`.
- Popup, Download und Dialog meldet der Recorder erst nach der Aktion; ihr Code wird dann so umschlossen, wie
  Playwrights `JavaLanguageGenerator` es schreibt (`Page page1 = page.waitForPopup(() -> { … });`).
- Wird Text, Adresse oder Wert eines Schritts geändert, folgt der Code; ein anderer Selektor verwirft ihn (neu
  aufnehmen). Ein Schritt ohne Code oder mit nicht übersetzbarem Code schlägt allein fehl und sagt warum.
- Zum Abspielen braucht die App ein JDK (der Compiler); sie läuft ohnehin auf JDK 21.

Fachliches (Suiten, Given/When/Then, Variablen, Benutzer, Vorbedingungen) kommt getrennt dazu und verweist auf diese
Dateien. Das WD4J-Format wird nicht übernommen; ein Import wäre eine eigene Entscheidung.

## 3. Recorder: was Playwright liefert, was wir anbinden

Playwright Core 1.62 (in playwright4j enthalten) hat einen Recorder-Programm-Modus:
`BrowserContext.enableRecorder` mit `recorderMode: "api"` öffnet kein Inspector-Fenster, sondern meldet jede Aktion als
`recorderEvent` (`actionAdded`, `actionUpdated`, `signalAdded`) mit `ActionInContext`. Playwright erledigt dabei:

- Locator-Wahl (Test-ID, Rolle, Label, Text, CSS nach Playwrights Rangfolge); in Frames steht der Frame-Pfad im Selektor
  (`… >> internal:control=enter-frame >> …`, `buildFullSelector` in Core 1.62). Der Fehlerbericht
  microsoft/playwright#34157 (Frame-Pfad fehlte im JSONL) betrifft 1.62 daher nicht; der Live-Test belegt es mit einem iFrame
- Zusammenfassen der Eingaben: eine `fill`-Aktion je Feld (`shouldMergeAction`: gleiche Aktion UND gleicher Selektor).
  Der WD4J-Fehler in `mergeInputEvents()` (zwei Felder direkt nacheinander, das erste geht verloren) kann so nicht
  auftreten; der Live-Test prüft das.
- Navigationen und Weiterleitungen (eigene `navigate`-Schritte nur, wenn sie nicht aus einem Klick folgen),
  Popups/neue Tabs, Downloads und Dialoge als Signale am auslösenden Schritt
- Werkzeugleiste in der Seite: Aufnahme an/aus, Locator wählen, Text/Wert/Sichtbarkeit/ARIA-Schnappschuss prüfen

Die Playwright Java API hat dafür keinen öffentlichen Aufruf. `RecorderBridge` kapselt deshalb als einzige Klasse:
`enableRecorder`/`disableRecorder` über das paketinterne `ChannelOwner.sendMessage` und das Mitlesen der
`recorderEvent`-Nachrichten am `Transport` der Verbindung (jede Nachricht geht unverändert an Playwright weiter).
`RecorderBridgeContractTest` prüft bei jedem Build, dass Playwright Core und Playwright Java diese Stellen noch haben.
**Versionsabhängigkeit:** Playwright Java und Core 1.62.0. Bei einem Playwright-Update zuerst diesen Test und den
Live-Test laufen lassen.

Passwörter: Tippt der Benutzer in ein `input[type=password]`, speichert der Recorder `{{secret.<Feld>}}` statt des Textes.
Im Projektlauf ist das das Passwort des Benutzers, als der der Schritt läuft, aus dem Tresor (KeePass); ein einzelner
Testfall nimmt es aus `PlaybackOptions.variables`. Ergebnisse und Protokolle zeigen nur den Namen.
Kann der Recorder das Feld nicht mehr prüfen (Element oder Tab weg), gilt es vorsichtshalber als Passwort. Fehlermeldungen
der Wiedergabe ersetzen den Wert jeder `secret.*`-Variable durch ihren Namen.
Auch der Seitenzustand (ARIA-Schnappschuss), den Playwright mit jeder folgenden Aktion aufnimmt, behält nichts davon:
Der Wert wird dort zu `{{secret.<Feld>}}`, auch wo die Seite ihn als Text oder in einem Namen zeigt (Überschrift,
Zelle, Knopf). Tippt man später genau dasselbe Passwort in ein normales Feld oder erwartet es als ganzen Text oder
Wert (`fill`, `assertText`, `assertValue`), wird dort die Variable gespeichert, und oben steht „In Schritt N wurde ein Text, der einem Passwort gleicht, durch
die Variable ersetzt. Bitte prüfen.“ (das kann Zufall sein, etwa eine Menge „1234“ bei PIN „1234“); ein Text, der das
Passwort nur enthält, bleibt Text. Der Schritt, der ins Passwortfeld
tippt, behält keinen Seitenzustand (Playwright nimmt ihn mitten im Tippen auf, eine Seite könnte dort einen Teil des
Passworts zeigen). In einer Prüfung des Seitenzustands (`assertSnapshot`) wird das Passwort in einem Muster zu `.+`;
gefunden wird es so, wie Playwright es schreibt: in YAML-Anführungszeichen, als Text im Muster oder als das Muster, das
Playwright aus Ziffern und Einheiten rät (`convertToBestGuessRegex`, aus Playwright 1.62 übernommen in
`recorder.AriaSecrets`). Weil Playwright für den Seitentext rät, kann ein Rand des Passworts mit dem Nachbarn zu einer
Ersetzung verschmelzen (vor „kb“, „ms“, „,5“, nach Ziffern oder Buchstaben). Erkannt wird daher aus den Regeln: Jedes
Zeichen des Passworts steht im Muster wörtlich oder ist von einer der acht Ersetzungen verschluckt, die am Rand auch
in den Nachbarn reichen darf; mindestens ein Zeichen steht wörtlich (sonst verrät die Stelle nichts). Eine verborgene Stelle `.+` ist eine Grenze;
Stellen, die sich überlappen, werden zusammen verborgen. Die Schlussprüfung nutzt dieselbe Erkennung. Die Prüfung bleibt gültig, vergleicht den Rest wie aufgenommen und verlangt an der Stelle nur,
dass dort etwas steht. Nicht abgedeckt: Werte, die nie in ein Passwortfeld getippt wurden (etwa ein Einmalcode in einem
normalen Textfeld); das kommt mit der Testsitzung (Auftrag 3).
Ein Passwort kann kurz sein (PIN „1234“), deshalb wird nach der Folge unterschieden: Locator, Adresse und der übrige
Code eines Schritts werden nie geändert, und kein Schritt entfällt deswegen. Enthält so ein Feld den Wert, bleibt der
Schritt, und oben steht „Schritt N enthält eine Zeichenfolge, die einem Passwort gleicht. Bitte prüfen.“, ohne den
Wert. Schlussprüfung des Seitenzustands: Nach dem Ersetzen werden Seitenzustand und Prüfwert auf den Wert und seine
Formen geprüft (nicht der Locator der Prüfung). Bleibt etwas, entfällt ein nur gezeigter Seitenzustand; eine Prüfung
wird nicht übernommen, die Meldung oben sagt das, ohne den Wert zu nennen.
Gespeicherte Testfälle von vorher: Enthält eine Prüfung im Lauf das Passwort, das der Lauf getippt hat, meldet der
Lauf „Prüfung in Schritt N enthält ein Passwort“ (`run.StoredSecrets`) und läuft weiter wie bisher. „Bereinigen“ in
der Meldung ersetzt auf Klick (Passwörter aus dem Tresor, nur im Speicher). Lässt sich eine Prüfung nicht sicher
bereinigen, fragt derselbe Klick mit Nennung des Schritts, ob sie entfernt wird. Ohne Klick ändert sich die Datei
nicht.

Pause: Playwright schaltet einen einmal angemeldeten Recorder im Programm-Modus nicht wieder ein (ein zweites
`enableRecorder` registriert die Meldungen doppelt). `Recorder.pause()/resume()` lässt Meldungen daher auf Java-Seite
weg (eine in der Pause begonnene Eingabe wird nach der Pause ein eigener Schritt und überschreibt keinen früheren); die Werkzeugleiste in der Seite kann die Aufnahme zusätzlich selbst anhalten.

## 4. Nachweise

| Was | Wo | Ergebnis |
|---|---|---|
| Aufnahme, Speichern, Laden, Bearbeiten, Wiedergabe grün und rot, Trace, Bildschirmfoto | `RecordAndPlayLiveTest` mit Chromium (Container, 27.11.) | bestanden |
| Dasselbe mit dem Standard-Firefox über WebDriver BiDi | CI-Job `proving-ground-firefox` | siehe PR |
| Interne Playwright-Stellen vorhanden | `RecorderBridgeContractTest` (jeder Build) | bestanden |
| Testmodell mit zwei Benutzern, OTP, Vorbedingung, Prüfungen | `ProjectRunLiveTest` (Chromium im Container, Firefox in CI) | siehe PR |

Die Testseite rendert wie eine kleine React-App verzögert (Formular nach dem Laden, Ergebnis nach dem Klick); die
Wiedergabe wartet über Playwrights Auto-Waiting und Web-First-Assertions, ohne `sleep`.

## 5. Grenzen und offene Punkte

- Ein `<select>` in einem `<label>` bekommt von Playwright das Label samt Optionstexten als Namen
  (`internal:label="Land -Deutschland Österreich"i`). Das ist Playwrights Locator-Wahl; ändern sich die Optionen, muss
  der Schritt angepasst werden.
- Playwright zeichnet vor einem `fill` den Klick ins Feld als eigenen Schritt auf (wie Playwright Codegen).
- Java/JUnit-Export: Playwright erzeugt Java-Code für dieselben Aktionen (`JavaLanguageGenerator`), aber nur für eine
  Sprache je Recorder. Der Player bildet die Aufrufe dieses Generators nach. Der Export als JUnit-Datei steht in
  `player.JUnitExport`.
- Bildschirmfoto-Vergleich als Prüfung und die Perspektive in der App folgen.
- Ein im Recorder getippter Text mit `{{` wird bei der Wiedergabe als Ausdruck gelesen (wie in WD4J).

## 6. Testmodell (aus WD4J)

Angelos Vorgabe vom 28.11.: Given/When/Then, Vorbedingungen, Variablen, Templates und Mehrbenutzertests bleiben; die
Zuordnung zu den Aktionen bleibt beim Einfügen, Löschen und Verschieben stabil; Zugangsdaten werden erst zur Laufzeit
aufgelöst und nie gespeichert. WD4J darf vereinfacht werden.

```text
tests/
  projekt.json             Suiten, Testfälle, Hooks, Vorbedingungen, Benutzer (nur Verweise), Fachliches je stepId
  <suite>/<fall>.jsonl     Playwright-Aktionen eines Testfalls (Abschnitt 2)
```

| WD4J | Hier | Anmerkung |
|---|---|---|
| `RootNode`, `TestSuite`, `TestCase` | `TestProject`, `TestSuite`, `TestCaseEntry` | der Testfall verweist auf seine JSONL-Datei |
| `beforeAll`/`beforeEach`/`before`, `templates`, `afterEach`/`afterAll`/`after` mit aktiv, Beschreibung, Validator | `Scope` mit Einträgen `ScopeEntry {name, expression, enabled, description, check}` | auf Testfall-Ebene ist `beforeAll` WD4Js `before`, `afterEach` WD4Js `after` |
| Validator-Typen | `Check` | `regex`, `fullregex`, `contains`, `equals`, `starts`, `ends`, `range`, `len`; `!` verneint, `\|\|` trennt Alternativen |
| `TestAction`: Typ, Benutzer, Beschreibung, Mindestdauer | `StepBinding` je `stepId` | ohne Eintrag: Then bei Assertions, sonst When; Benutzer des Testfalls |
| `Precondition` mit eigener Aktionsliste | Verweis `<suite>/<fall>` auf einen Testfall | jeder Testfall kann Vorbedingung sein; Zyklen werden abgewiesen |
| Ausdrucksmaschine | `expressions.*` | übernommen; Funktionen kommen aus dem Kontext statt aus einer globalen Registry |
| `UserRegistry` (Passwort verschlüsselt in der Datei) | `TestUser {name, vaultEntry}` + `Credentials` | Login, Passwort, OTP-Geheimnis nur im Tresor, gelesen erst beim Schritt |
| 2FA-Werkzeug (googleauth) | `{{otp()}}`, `run.Totp` | RFC 6238; Base32 oder `otpauth://`-URI mit `digits`/`period`/`algorithm` |
| Werkzeuge Navigation, Bildschirmfoto, JS | `{{js('…')}}`, `{{text('selektor')}}`, `{{url()}}`, `{{title()}}` | über die Playwright-API auf der aktuellen Seite |

Ablauf (`ProjectRunner`): Projekt `beforeAll` → Suite `beforeAll` → je Testfall: Projekt/Suite `beforeEach`, Testfall
`beforeAll`/`beforeEach` → Vorbedingungen (Projekt, Suite, Testfall; jeweils mit ihren eigenen, tiefste zuerst, jede
einmal, nie der Testfall selbst) → Schritte → Testfall/Suite/Projekt `afterEach` → Suite `afterAll` → Projekt `afterAll`.
Variablen werden von innen nach außen gesucht (Testfall vor Suite vor Projekt), Templates bei jeder Verwendung neu
aufgelöst. Ein fehlgeschlagener Before-Eintrag hält auf, was davon abhängt; Prüfungen danach laufen trotzdem.

Benutzer: Jeder Benutzer bekommt je Testfall einen eigenen `BrowserContext` (eigene Cookies, frischer Zustand), geöffnet
erst beim ersten Schritt dieses Benutzers; je Benutzer entsteht ein Trace. Eingebaute Variablen: `{{user}}` (Name im
Projekt), `{{user.login}}` (Login aus dem Tresor), `{{secret.<Feld>}}` (Passwort aus dem Tresor). Jeder ausgegebene
geheime Wert und Einmalcode wird in Meldungen und Prüfwerten durch `{{secret}}` ersetzt.

Nachweis: `ProjectRunLiveTest` (zwei Benutzer, Anmeldung mit Passwort und Einmalcode als Vorbedingung, Benutzerwechsel,
Prüfungen über die Seite, Fehlerfall ohne Passwort in der Meldung) und `ProjectRunnerTest` (Reihenfolge ohne Browser).

### Wechsel zu Java ohne verlorene Prüfschritte (Nachtrag 1b, C)

Ein Bildvergleich bleibt im Java-Testfall erhalten: Die Klasse hat das Feld `screenshots` (Browser → Name und Bild,
nur JDK-Typen, damit sie ohne Space Harvester übersetzt) und die Konstante `BROWSER`. Führt Space Harvester den Test
aus, setzt es das Feld mit demselben Vergleich wie beim Abspielen (Referenzbilder aus `<Testfall>-snapshots`, gleiche
Dateinamen); ohne das Feld läuft kein Vergleich, und ein Kommentar an der Stelle sagt das. „Als Java-Testfall
kopieren“ nimmt die Referenzbilder mit. Bleiben Schritte nur als Kommentar im Code (Ausdrücke mit Seitenfunktionen),
nennt die Statuszeile sie sofort beim Umstellen, beim Kopieren und beim Einfügen einer Aufnahme.

## 7. Webseiten, Rollen und Anmelde-Adapter (ADR 0050, Schritt 2)

Die Webseiten liegen app-weit, nicht im Projekt: `<Datenordner>/webseiten/webseiten.json` (Liste der Webseiten),
`<Datenordner>/webseiten/<id>/<Klasse>.java` (eigener Anmelde-Adapter) und `verweise.json` (welches Projekt welche
Webseite benutzt, für die Rückfrage beim Löschen). `projekt.json` nennt nur die Webseite (`"website"`).

| Feld | Bedeutung |
|---|---|
| Rollen | Name, KeePass-Eintrag, Beschreibung; eine Rolle ist Standard (früher Benutzer und Standardbenutzer) |
| Erkennung | Pfade der Anmeldeseite (Vorgabe `/login /signin`) und Statuscodes der Weiterleitung (Vorgabe `301 302 303 307 308`); der Rechner kommt aus dem URL-Feld des KeePass-Eintrags der Rolle (`{{user.url}}`); Häkchen „Anmeldeseite darf auf einem anderen Server liegen“ (Vorgabe aus) |
| Adapter | Keiner, Über Felder (vier Playwright-Selektoren, Vorgaben in `LoginFields`), Aufgenommener Testfall (Projekt und Testfall), Eigenes Java (`LoginStrategy`, zur Laufzeit übersetzt) |
| Freigaben | Chat darf sich anmelden; Aufzeichnungen dürfen an die KI |

Ablauf im Lauf (`site.LoginSentry`, Logik aus WD4J `LoginRedirectSentry`): Je Rolle hört der Wächter auf die Antworten
der Hauptseite. Leitet ein Seitenaufruf mit einem der Statuscodes auf eine Anmeldeseite desselben Rechners um, wird
die Seite einmal je Weiterleitungskette markiert. Nach dem Schritt meldet der Adapter die Rolle an (Werte aus KeePass,
nie aus Dateien), währenddessen ignoriert der Wächter Antworten, danach wartet er, bis die Anmeldeseite verlassen ist.
Bleibt sie, schlägt der Schritt mit „Anmeldung als Rolle X fehlgeschlagen“ fehl. Geheime Werte erscheinen nirgends.
Mit dem Häkchen „Anmeldeseite darf auf einem anderen Server liegen“ (zentraler Anmeldeserver) zählt eine Anmeldeseite
auf einem anderen Rechner nur, wenn die Weiterleitungskette beim Rechner der Anwendung begann (erste Anfrage der
Kette); eine solche Seite, die nicht über die Anwendung erreicht wurde, wird nie angemeldet. Keine Adresse des
Anmeldeservers wird gespeichert. Warten und Fehlermeldung folgen derselben Regel. Die Sperre während der Anmeldung
gilt je Rolle (Kontext): Eine Weiterleitung einer anderen Rolle in der Zeit geht nicht verloren.

Ein eigener Adapter implementiert `LoginStrategy.performLogin(Page, LoginUser)`; `LoginUser` gibt Login, Passwort,
Einmalcode und weitere Felder des Eintrags erst auf Anfrage heraus. Übersetzungsfehler nennen die Zeile
(„Anmelde-Adapter nicht übersetzbar: Zeile N: …“). Ein aufgenommener Adapter wird mit demselben Abspieler auf der
Anmeldeseite gespielt.

JUnit-Modus und Java-Testfälle (Nachtrag 2b A): Die Klasse gibt jeden neuen Browserkontext mit seiner Rolle an ihr
statisches Feld `opened` (nur JDK-Typen). Space Harvester setzt es beim Ausführen und hängt denselben Wächter und
Adapter an; angemeldet wird über `Page.addLocatorHandler` auf `body`, den Playwright vor jeder Aktion und jeder
wartenden Prüfung aufruft. Ohne anstehende Anmeldung tut der Handler nichts (kein zusätzlicher Seitenaufruf); während
die Anmeldung tippt und klickt, ruft Playwright auf der Seite keinen Handler auf. Schlägt sie fehl, endet der Test mit
der Meldung des Wächters. Ist `opened` nicht gesetzt (Klasse läuft anderswo, ältere Klasse), meldet niemand an; das
sagen ein Kommentar in der Klasse und „nicht übernommen“ beim Export.

Grenzen der Anmeldung über den Adapter:
- Der Handler läuft dort, wo Playwright vor einer Aktion oder einer wartenden Prüfung nachsieht, auch bei einer
  Prüfung der Seite selbst: `assertThat(page).hasURL(...)` direkt nach der Umleitung meldet an (Live-Test). Aufrufe,
  die nicht warten (`page.url()`, `page.title()`, `page.evaluate(...)`), sehen direkt nach einer Umleitung noch die
  Anmeldeseite (Live-Test mit `page.title()`). Der Recorder erzeugt solche Schritte nicht als erste nach einer
  Navigation; eine von Hand geschriebene Klasse kann es.
- Erkannt wird nur die Weiterleitung mit Statuscode (wie in WD4J). Schickt eine Anwendung per JavaScript zur Anmeldung
  (bei zentraler Anmeldung häufig), sieht der Wächter das nicht; „Anmeldung testen“ mit direkt geöffneter Anmeldeseite
  hilft nur auf dem Host der Anwendung. Offener Punkt zu ADR 0050.

Alte Projekte: Beim Öffnen werden Benutzer und Standardbenutzer still zu einer Webseite (eine gleiche wird
wiederverwendet, sonst entsteht eine mit dem Projektnamen). `projekt.json` behält die Benutzer als Spiegel der
Rollen, damit ältere Fassungen die Datei weiter lesen; gelöscht wird nichts.

Oberfläche: Fußleisten-Reiter „Webseite“ (`app.ui.sites.WebsiteEditor`, ohne Bezug auf Proving Ground). „Anmeldung
testen“ (Schlüssel oben neben Start/Stopp) öffnet die Adresse der Standardrolle und meldet „Angemeldet als Rolle X,
Seite /pfad“.

Nachweis: `LoginAdapterLiveTest` (erfundene Anmeldeseite: Felder mit zwei Rollen und Standardrolle, eigenes Java,
aufgenommener Testfall, falsches Passwort, ohne Adapter, Anmeldung testen, Weiterleitung einer anderen Rolle während
einer Anmeldung, Anmeldeserver auf anderem Rechner mit und ohne Häkchen, fremde Anmeldeseite nicht über die Anwendung; JUnit-Modus mit zwei Rollen in einer Klasse, als Java-Testfall,
Klasse ohne das Feld, fehlgeschlagene Anmeldung im JUnit-Modus, Aufruf ohne Warten direkt nach der Umleitung), `LoginAdaptersTest`,
`WebsiteLibraryTest` (Migration, Wiederverwendung, alte Datei bleibt lesbar), `ProvingGroundWebsiteTest`.

Passwortwechsel einer Rolle: Abschnitt 11.

## 8. Testsitzung mit Daueraufnahme (ADR 0050, Schritt 3)

Paket `session`. Eine Sitzung (`TestSession`) nimmt mit dem vorhandenen Recorder auf, kein zweiter.
`ProjectRunner.logIn` öffnet im selben Browserkontext die Adresse aus dem KeePass-Eintrag der Rolle und meldet mit
dem Adapter der Webseite an, wie ein Lauf es tut. Erst danach startet `record(page)` den Recorder und schreibt als
ersten Schritt `navigate` zur erreichten Seite. Während der Anmeldung ist kein Recorder in der Seite: Die Glasfläche
seiner Werkzeugleiste (`x-pw-glass`, oben in der Mitte) fing in Firefox den Klick des Adapters auf „Anmelden“ ab
(CI: „x-pw-glass intercepts pointer events“). Playwright meldet für die schon offene Seite kein `openPage`; der
Live-Test prüft, dass vor dem ersten Klick genau ein Schritt die Seite öffnet. Nach der Anmeldung zu Beginn meldet
in der Sitzung niemand mehr von selbst an: Schickt die Anwendung mitten in der Sitzung zur Anmeldeseite, meldet sich
der Tester von Hand an, und seine Werte werden Platzhalter. Das ist gewollt, denn unter der Glasfläche kann der
Adapter nicht klicken.

Sitzungsprotokoll (`SessionLog`, Datei `*.session.jsonl`): eine JSON-Zeile je Eintrag, sofort auf die Platte
geschrieben. Bricht die App ab, bleibt alles bis zur letzten ganzen Zeile lesbar; eine abgeschnittene letzte Zeile
wird beim Lesen übergangen. Einen Hinweis gibt es ab einer einstellbaren Größe, eine feste Grenze nicht. Alle
Zeitstempel kommen von einer Uhr der Sitzung, in Millisekunden. Gelesen wird das Protokoll in der Reihenfolge der
Zeit (stabil, gleiche Zeit in der Reihenfolge der Datei): Eine gesprochene Bemerkung wird erst geschrieben, wenn sie
erkannt ist, also oft nach Aktionen, die währenddessen kamen; nach ihrer Zeit steht sie, wo sie gesagt wurde.
Rückmeldung und getippte Bemerkung tragen die Zeit des Klicks auf den Knopf, nicht das Ende des Tippens. Die Einträge:
- `start` mit Webseite und Rolle.
- `action`: Playwrights `ActionInContext` mit Code und Seitenzustand, dazu die Adresse der Seite.
- `feedback`: bestanden oder nicht bestanden, mit Grund.
- `remark`: Text mit Anfang und Ende, getippt oder gesprochen.
- `end`.
Das Protokoll ist Rohmaterial und wird nicht abgespielt. Ein Schritt wird erst geschrieben, wenn er fertig ist
(der nächste Schritt, eine Rückmeldung, eine Bemerkung oder das Ende kommt): Playwright meldet ihn mit jeder Taste neu,
und ein halb getippter Wert (die ersten Ziffern eines Einmalcodes) ist noch kein Wert der Rolle. Sein Zeitstempel ist
der seiner letzten Meldung. Im Speicher behält der Recorder geschriebene Schritte ohne Seitenzustand. Eine gesprochene
Bemerkung beendet keinen Schritt: Sie kommt, sobald sie erkannt ist, oft mitten im Tippen, und schreibt nur sich
selbst; ihre Stelle bekommt sie beim Lesen über die Zeit. Der Live-Test spricht mitten in den Benutzernamen und prüft,
dass der halbe Wert nirgends in der Datei steht.

Platzhalter ohne KI (`Placeholders`), angewandt, bevor ein Eintrag geschrieben wird, nach den Regeln des Recorders
(Abschnitt 3):
- Das Getippte wird mit den gültigen Werten der Rolle aus KeePass verglichen: Benutzername, Passwort, die geheimen
  Felder, die das Projekt nennt, und die Einmalcodes des aktuellen Zeitfensters und der Fenster davor und danach.
  Die Zahl der Fenster ist einstellbar, Vorgabe 1.
- Geheime Felder außer dem Passwort werden nur ersetzt, wenn ein aufgezeichneter Testfall des Projekts sie als
  `{{secret.<Feld>}}` nutzt (in der Oberfläche gesammelt aus den Testfällen der Suiten, ohne Java-Klassen). Ein Feld,
  das noch kein Testfall nutzt, bleibt im Protokoll stehen.
- Ist der ganze Text ein solcher Wert, wird er zu `{{user.login}}`, `{{otp()}}` oder `{{secret.<Feld>}}`. Der Schritt
  behält dann keinen Seitenzustand.
- Im Seitenzustand werden alle Werte ersetzt. Bleibt danach ein geheimer Wert stehen, entfällt der Seitenzustand.
- Locator und Adresse bleiben unverändert.
- Die Werte der Rolle werden einmal beim Start der Sitzung aus KeePass gelesen (nicht bei jedem Tastendruck), nur für
  die Dauer der Sitzung im Speicher gehalten und beim Ende verworfen, nie gespeichert. Ist der Eintrag nicht lesbar,
  startet die Sitzung nicht, mit Meldung. Die Einmalcodes rechnet die Sitzung daraus selbst.
- Ein als Einmalcode erkannter getippter Text wird für die Sitzung gemerkt und auch in späteren Seitenzuständen
  ersetzt, wenn sein Zeitfenster schon vorbei ist.

Schneiden (`SessionCut`): Ein Abschnitt des Protokolls wird ein Testfall im heutigen Format. Meldet Playwright einen
Schritt mehrmals, zählt die letzte Meldung an der Stelle der ersten. Beginnt der Abschnitt nicht mit dem Öffnen einer
Seite, kommt `navigate` zu der Adresse davor. Rückmeldungen und Bemerkungen des Abschnitts werden daneben gezeigt,
zugeordnet nach der Zeit: Der Abschnitt reicht von der Zeit seines ersten bis zu der seines letzten Eintrags; eine
Rückmeldung gehört dazu, wenn sie darin liegt, eine Bemerkung, wenn ihre Spanne (Anfang bis Ende) ihn berührt.

Gesprochene Bemerkungen (`SpeechTime`): Beim Klick auf das Mikrofon merkt sich die Sitzung den Zeitpunkt auf ihrer Uhr.
Die Spracherkennung meldet Anfang und Ende ab diesem Zeitpunkt, beides wird darauf umgerechnet. Die Spracheingabe der
App (`Dictation.startSegments`) meldet jeden fertig erkannten Abschnitt einzeln mit Anfang und Ende. Das kann nur
„live mitschreiben“ (`LiveTranscript`, Segmente in Abtastwerten); „erst komplett“ erkennt 30-Sekunden-Fenster ohne
Zeiten. Für die Sitzung läuft die Spracheingabe deshalb immer live, unabhängig von der Einstellung. Scheitert die
Erkennung während der Aufnahme, wird der Rest nach dem Ausschalten erkannt und ein Abschnitt vom ersten noch nicht
gemeldeten Moment bis zum Ende.

Nachweis:
- `PlaceholdersTest`, `SessionLogTest`, `SessionCutTest`, `SpeechTimeTest`.
- App: `SessionBarTest` (Abschnitte sofort mit Zeit, Rest beim Ende, Mikrofon ohne Spracheingabe), `LiveTranscriptTest`
  (`takeFresh`), `SessionCutPanelTest`, `StepWordsTest`.
- `LoginAdapterLiveTest.aTestSessionLogsInRecordsAndCutsAPlayableTestCase`: Anmeldung über den Adapter, Benutzername,
  Einmalcode und Passwort erneut getippt, je eine Rückmeldung „bestanden“ und „nicht bestanden“ mit Grund, eine
  getippte und eine gesprochene Bemerkung. Geprüft wird: kein Wert der Rolle in der Datei, die Zeitstempel in
  Reihenfolge, das Protokoll schon während der Sitzung lesbar, und der geschnittene Abschnitt spielt mit Anmeldung ab.

Hinweis zum Test: Playwrights Recorder setzt seine Werkzeugleiste (`x-pw-overlay`) oben in die Mitte jeder Seite,
über alles und mit Zeiger-Ereignissen. Ein Feld genau dort ist erst klickbar, wenn die Leiste weggezogen ist. Der
Tester zieht sie zur Seite, ein Test kann das nicht; die erfundene Testseite stellt ihre Felder deshalb unter eine
Überschrift.

Oberfläche (`SessionBar`, `SessionCutPanel`, Wortlaut vom UX-Manager): sechs Knöpfe rechts in der Werkzeugleiste von
Proving Ground.
- „Testsitzung starten“ (eigenes Symbol: Browserfenster mit Aufnahmepunkt): die Webseite des Projekts, die im Reiter
  Webseite gewählte Rolle, sonst die Standardrolle. Aus mit demselben Grund wie der Schlüssel „Anmeldung testen“. Das
  Protokoll liegt im Projekt unter `sitzungen/<Beginn>.session.jsonl`. ■ beendet die Sitzung, ebenso das Schließen
  des Browsers. Beim Start nennt die Statuszeile den Griff der Leiste von Playwright.
- „Bestanden“, „Nicht bestanden“ (ein Feld, Platzhalter „Was hättest du erwartet?“), „Bemerkung“ (Platzhalter „Was
  fällt dir hier auf?“) und das Mikrofon: nur bedienbar, solange eine Sitzung aufnimmt, sonst ausgegraut. Geschrieben
  wird nie auf dem Swing-Thread.
- Mikrofon: läuft nur nach Klick und ist dann gefüllt wie ein gewählter Knopf; es darf die ganze Sitzung anbleiben.
  Jeder erkannte Abschnitt wird sofort eine eigene Bemerkung mit seinem Anfang und Ende auf der Uhr der Sitzung.
  Meldet eine Spracheingabe keine Abschnitte, wird der ganze Text eine Bemerkung vom Einschalten bis zum Ausschalten.
  Gespeichert wird nur der erkannte Text. Der Ton liegt während der Aufnahme in temporären Dateien
  (`ChunkedPcmAudioSource`); `RecordedSpeech.close` löscht sie nach der Erkennung. Scheitert die Erkennung, verwirft
  die Leiste die Aufnahme (`cancel`), statt sie für „Erneut“ aufzubewahren. Endet die Sitzung bei laufendem Mikrofon
  (■ oder Browser geschlossen), schließt das Mikrofon, die Statuszeile sagt „Gesprochenes wird noch erkannt. Die
  Sitzung endet danach.“, und die Sitzung wartet ohne Zeitgrenze, bis der Rest geschrieben ist. Das gilt auch für eine
  schon ausgeschaltete Aufnahme, deren Erkennung noch läuft. ■ bleibt dabei bedienbar („Beenden und den Rest des
  Gesprochenen verwerfen“): Nach der Rückfrage „Gesprochenes wird noch erkannt. Jetzt beenden und den Rest
  verwerfen?“ wird der Rest verworfen, die Aufnahme gelöscht, und die Sitzung endet. Solange eine Aufnahme
  noch erkannt wird, ist das Mikrofon aus. Ohne Spracheingabe ist es aus und nennt den Grund als Satz („Bemerkung sprechen geht gerade nicht: …“).
- Nimmt die Sitzung einen Eintrag nicht mehr an, weil sie schon endet, sagt die Statuszeile „Die Sitzung ist schon
  beendet. Deine Eingabe steht nicht im Protokoll.“ statt „Im Protokoll: …“. Getippter Text geht dabei nicht
  verloren: Das Feld bleibt gleich mit dem Text offen, zum Kopieren, und nach dem Schließen steht er beim nächsten
  Öffnen wieder drin.
- „Abschnitt als Testfall übernehmen“ (Schere): aus jedem Protokoll des Projekts, auch nach der Sitzung. Der Abschnitt
  wird ein neuer Testfall in der gewählten Suite, mit der Rolle der Sitzung als Benutzer. Ordner und Protokoll werden
  im Hintergrund gelesen (ein Protokoll kann groß sein); solange liegt der gemeinsame drehende Kreis (`BusyOverlay`) mit „Protokoll wird geladen …“ über der Liste.
- Einstellungen › Browser › „Testsitzung (Proving Ground)“: Zeitfenster des Einmalcodes (Vorgabe 1) und Größe für den
  Hinweis zum Protokoll (Vorgabe 100 MB, 0 = nie).

Offen (zu klären beim Schneiden in der Oberfläche): Ein Abschnitt mit einer solchen Anmeldung von Hand spielt später
gegen den Wächter ab, der dann selbst anmeldet.

Noch offen in Auftrag 3: der Browser-Teil der Knöpfe (wartet auf das Ergebnis zur Erweiterung) und ein Durchgang im
App-Paket.

## 9. Gherkin-Testfälle auf Cucumber-JVM (ADR 0050, Schritt 5)

Ein Gherkin-Testfall ist eine `.feature`-Datei im Projekt (`<suite>/<testfall>.feature`, Eintrag `featureFile` in
`proving-ground.json`). Seine Schritte sind gewöhnliche Step-Definitionen von cucumber-java im Ordner `schritte/` des
Projekts (Paket `schritte`). Ausgeführt wird er von der echten Cucumber-JVM aus Maven Central
(`io.cucumber:cucumber-java`), nicht von einem eigenen Ablauf.

| Teil | Klasse | Aufgabe |
|---|---|---|
| Lauf | `gherkin.GherkinRun` | übersetzt die Schritte mit dem einen Übersetzer (`compile.InMemoryCompiler.compileAll`) und startet Cucumber über seine eigene Laufzeit (`io.cucumber.core.runtime.Runtime`) mit dem Class-Loader der Schritte; jede Zeile meldet Cucumber selbst: bestanden, fehlgeschlagen mit Fehler, übersprungen oder ohne Schritt; ein angelegter, noch leerer Schritt und ein fehlgeschlagener Hook (`@Before`, `@After`) lassen das Szenario scheitern |
| Seiten und Werte | `gherkin.Browser` | `Browser.page()`, `Browser.page(rolle)`, `Browser.v("{{user.login}}")`, `Browser.testCase("suite/fall")`; die Seiten sind die des Laufs, angemeldet über den Anmelde-Adapter der Webseite |
| Heutige Testfälle | `gherkin.schritte.Testfaelle` | `Angenommen der Testfall "suite/fall" wurde abgespielt` spielt einen aufgenommenen Testfall als einen Schritt ab |
| Zeile → Schritt | `gherkin.StepIndex` | findet zu jeder Zeile den Schritt (Cucumber Expressions), ohne zu übersetzen; Zeilen ohne Schritt sind „noch nicht umgesetzt“ |
| Neuer Schritt | `gherkin.StepWriter` | schreibt die Step-Definition einer Zeile; ohne Code wirft sie `PendingException`, eine Aufnahme setzt den Code ein |

Cucumbers JUnit-Engine (`cucumber-junit-platform-engine`) läuft in der App nicht: Sie lädt Schritte nur mit ihrem
eigenen Class-Loader und fände die zur Laufzeit übersetzten Klassen nicht (Nachweis-Test `GherkinRunTest`).

Bedienung: „Neuer Gherkin-Testfall …“ im Plus-Menü legt die Datei an. In der Mitte steht der Gherkin-Text, darunter
der Java-Schritt der Zeile an der Schreibmarke im selben Editor wie beim Java-Testfall. Zeilen ohne Schritt sind
unterstrichen („Noch nicht umgesetzt: Zu dieser Zeile gibt es noch keinen Schritt.“). Die Meldung darüber bietet
„Schritt anlegen“. ● nimmt in den Schritt der gewählten Zeile auf und legt ihn an, wenn es noch keinen gibt. ▶
speichert Text und Schritte, übersetzt die Schritte (Fehler stehen unterstrichen im Schritt) und startet den Lauf.

## 10. Export als Cucumber-Paket (ADR 0050, Schritt 6)

Export › „Gherkin-Testfälle als Cucumber-Paket speichern …“ schreibt alle Gherkin-Testfälle des Projekts in einen
Ordner, der ohne Proving Ground läuft (`./gradlew test`): `build.gradle` mit Cucumber-JVM, JUnit Platform Suite,
Playwright über Playwright4j (ohne Microsofts Node-Treiber) und googleauth aus Maven Central, in den Fassungen der App
(`gherkin/export/cucumber-export.properties`, beim Bau aus dem Versionskatalog eingesetzt); die `.feature`-Dateien unter
`src/test/resources/features`; die Schritte unverändert; die Startklasse `CucumberTest`; ein eigener `Browser` mit
denselben Aufrufen. Aufgenommene Testfälle, die ein Feature abspielt oder ein Java-Schritt mit `Browser.testCase("…")`
selbst aufruft, kommen samt Vorbedingungen als Java in `Testfaelle`. Jedes Szenario läuft als der Benutzer seines
Testfalls (die Systemeigenschaft `playwright.user` nennt bei Bedarf einen für alle). Werte stehen nie im Paket: Sie kommen wie beim JUnit-Export aus Umgebungsvariablen
(`JUnitExport.VALUES`, gemeinsam für beide Exporte). Die Anmeldung über den Anmelde-Adapter ist nicht enthalten; das
sagt die Statuszeile nach dem Export. Der JUnit-Export bleibt, wie er ist.

## 11. Passwortwechsel einer Rolle (ADR 0050, Schritt 3b)

Der Ablauf ist aus WD4J (`LoginTool.changePassword`) übernommen, in derselben Reihenfolge, und läuft nur auf Klick:
Der Knopf mit Schlüssel und Kreispfeil im Kopf „Rollen“ des Reiters „Webseite“ wirkt auf die gewählte Rolle.

1. Sichtbarer Browser, Anmeldung über den Anmelde-Adapter der Webseite (`ProjectRunner.logIn`).
2. Die Wechselseite öffnen: Pfad aus „Erweitert › Passwortwechsel“ auf dem Rechner aus dem URL-Feld des
   KeePass-Eintrags (`site.PasswordChange.address`); gespeichert wird keine Adresse.
3. Das aktuelle Passwort eintragen, wenn die Webseite dafür ein Feld hat (Selektor leer = kein Feld).
4. Nach dem neuen Passwort fragen (`app.ui.PasswordDialogs.askNew`): im Feld ein Vorschlag, der die Regeln erfüllt,
   „Neuer Vorschlag“ und eigene Eingabe; alle verletzten Regeln stehen rot untereinander, „Ändern“ ist aus, solange eine
   verletzt ist oder die Wiederholung nicht passt. Findet der Vorschlag nach der eingestellten Zahl Versuche nichts,
   sagt der Dialog das, statt still ein schwächeres Passwort zu nehmen.
5. Neues Passwort und Wiederholung eintragen, absenden.
6. Rückfrage „Hat die Webseite das neue Passwort angenommen?“; „Ja“ zählt herunter („Ja (3)“ …) und wird erst nach der eingestellten Zeit bedienbar
   (WD4J: drei Sekunden).
7. Nur bei Ja ändert `KeePassLink.changePassword` im KeePass-Eintrag das Passwort; Benutzer, alle URLs und weitere
   Felder bleiben (KeePassRPC: der vollständige Eintrag wird geholt und nur das Feld `FFTpassword` geändert
   zurückgeschrieben, wie MainframeMate Zusatzfelder setzt). Laufende Tests lesen KeePass bei jeder Anmeldung neu (`KeePassTestCredentials`) und nehmen ab dann das neue.

Scheitert das Speichern, bleibt das neue Passwort in einem Dialog (verdeckt, Anzeigen, Kopieren, „Erneut speichern“);
nach Nein ebenso, mit „Doch in KeePass speichern“; ebenso, wenn nach der Wahl des Passworts etwas scheitert (etwa
beim Absenden), weil die Webseite es dann schon haben kann. „Schließen“, Escape und ✕ fragen nach. Gesperrt ist der Knopf ohne gewählte Rolle,
ohne KeePass-Eintrag, ohne Wechselseite oder Felder und während Aufnahme, Testsitzung oder Lauf; der Tooltip sagt
jeweils warum. Kein Passwort steht in Protokoll, Statuszeile, Fehlermeldung oder geht an ein Modell; Fehlermeldungen
werden vor der Anzeige um bekannte Geheimnisse bereinigt.

Regeln (`site.PasswordRules`, Einstellungen der Webseite, Vorgaben aus WD4J): Länge 8, erlaubte Zeichen, kein Monat
und kein Jahr zweistellig, höchstens 3 Zeichen aus dem Benutzernamen, keine auf- oder absteigende Ziffernfolge mit mehr
als 3 Ziffern, ab Stelle 4 kein Zeichen an derselben Stelle wie im alten Passwort, 1000 Versuche für einen Vorschlag.
Jede Regel lässt sich abschalten, jede Zahl ändern. Ältere Bibliotheksdateien ohne den Abschnitt bekommen diese
Vorgaben.

Nachweis: `PasswordChangeLiveTest` (erfundene Seite mit echtem Browser: Wechsel mit und ohne Feld für das aktuelle
Passwort, nach Ja meldet sich die Rolle mit denselben Zugangsdaten mit dem neuen Passwort an, nach Nein bleibt der
Tresor unverändert, Abbrechen sendet nichts), `PasswordRulesTest`, `WebsiteLibraryTest`, `PasswordDialogsTest`
(Regeln untereinander, „Ändern“ aus, Schreibfehler hält den Dialog offen ohne das Passwort im Text, erneutes Speichern
gelingt), `KeePassLinkPasswordTest` (nur das Passwort ändert sich), `ProvingGroundWebsiteTest` (Sperre ohne Rolle,
ohne Eintrag und während etwas läuft). Kein Test ändert einen echten KeePass-Eintrag.

## 12. Gherkin aus einer erzählten Testsitzung (ADR 0050, Schritte 7 und 8)

Festlegung Angelo 01.12.2026: Der Tester nimmt eine Testsitzung auf und erzählt dabei, was er tut. Aktionen und
Gesagtes stehen mit Zeitstempeln im Sitzungsprotokoll (`sitzungen/*.session.jsonl`, Abschnitt 8); das ist die einzige
Quelle. Gherkin entsteht nicht beim Öffnen, sondern über Werkzeuge des Chats, als **Vorschlag**, den der Tester
annimmt, neu erzeugen lässt oder ändert.

**Zwei Stufen** (`session.GherkinDraft`, gemerkt als `<sitzung>.gherkin.json` neben dem Protokoll):

1. **Schritte:** Die KI teilt die Aktionen (A1, A2, …) anhand des Gesagten in Abschnitte und gibt jedem seinen
   fachlichen Satz (Angenommen, Wenn, Dann). Daraus wird je Abschnitt eine Schrittdefinition von cucumber-java: der
   Satz als Annotation, der Rumpf der Code, den Playwright aufgezeichnet hat. Gesprochene Schlüsselwörter („gegeben
   sei“, „angenommen“, „wenn“, „und“, „dann“) sind starke Grenzen und Satzvorlagen; freie Rede funktioniert auch.
   Ein Wert, den der Tester nennt und den der Code benutzt, wird Parameter (`gherkin.StepWriter.addWithValues`): Text
   in Anführungszeichen wird `{string}`, eine Zahl `{int}`. Aus „Wenn ich den Kunden 42 aufrufe“ und
   `fill("42")` wird `@Wenn("ich den Kunden {int} aufrufe")` mit `fill(String.valueOf(zahl1))`. Die Prüfung meldet,
   bis jede Aktion zu genau einem Schritt gehört („Die Aufnahme passt“).
2. **Feature:** Aus bekannten Schritten (dieser Sitzung, anderer Sitzungen, des Projekts; `DraftProject.known`) setzt
   die KI eine Funktionalität mit Szenarien zusammen, auch mit anderen Werten. Zeilen ohne Schritt meldet die Prüfung;
   sie laufen als „noch nicht umgesetzt“.

**Chat-Werkzeuge** (`app.chat.ProvingGroundChatTools`, solange Proving Ground gezeigt ist, zusätzlich zu Wissenssuche,
Seiten, Tickets und Anhängen): `sitzungen_auflisten`, `sitzung_lesen` (Zeitachse ohne Code), `schritte_auflisten`,
`schritte_annotieren` (Stufe 1), `feature_zusammensetzen` (Stufe 2), `vorschlag_lesen`. Das Modell schreibt nie
Java. Die Werkzeuge erzwingen den Weg mit Werkzeugen auch ohne gewählte Wissensquelle.

**Ansicht** „Gherkin-Vorschlag aus der Sitzung“ (Knopf mit dem Funkeln in der Leiste der Testsitzung, und „Vorschlag
öffnen“ in der Meldung nach dem Ende einer Sitzung): Sitzung wählen; Stufe 1 mit den Sätzen und ihren Aktionen, der
Aufnahme samt Gesagtem und dem Java-Code, der daraus wird; Stufe 2 mit dem Feature. Je Stufe „Annehmen“, „Änderung
merken“ (Text bearbeitet) und „Mit dem Chat erzeugen“ (stellt die Frage im Chat, dort kann der Tester Fachliches
ergänzen). ▶ führt das Feature aus wie einen Gherkin-Testfall: der Adapter meldet die Rolle der Sitzung an, Feature
und Schritte entstehen nur für den Lauf (`DraftProject`), nichts wird ins Projekt geschrieben. Die Ansicht sperrt das
Fenster nicht und zeigt jede Änderung des Chats sofort.

Nachweis: `LoginAdapterLiveTest.aToldTestSessionBecomesAGherkinProposalThatRunsFromTheRecording` (echter Browser,
erfundene Seite: erzählte Sitzung, Stufe 1 mit `{string}`, Stufe 2 mit einem zweiten Szenario und anderem Wert, sechs
Zeilen bestanden, kein Ordner `schritte` im Projekt), `GherkinDraftTest`, `StepWriterValuesTest`,
`ProvingGroundChatToolsTest` (Werkzeuge beider Stufen, und ein Chat-Turn nach Drehbuch mit den Werkzeugen neben den
anderen), `GherkinProposalScreenshotTest`. Ein Lauf mit einem echten Modell steht aus.
