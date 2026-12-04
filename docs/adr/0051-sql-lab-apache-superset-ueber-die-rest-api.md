# ADR 0051: SQL Lab – Apache Superset über die REST-API im Command Deck, Ausführung nur durch den Nutzer

- Status: **Angenommen und gebaut** (03.12.2026). Angelos Auftrag vom 03.12.2026, 14:58 MEZ, ist die Vorgabe; dieses
  ADR hält fest, wie er umgesetzt ist und welche Entscheidungen der Architekt dabei getroffen hat (Abschnitt 10).
- Quellen:
  - **Maßgeblich:** Angelos Implementierungsauftrag vom 03.12.2026, 14:58 MEZ, „Apache Superset in das Space Harvester
    Command Deck integrieren“. Daraus wörtlich die Kernabnahme: „Der KI-Assistent darf jedoch unter keinen Umständen
    selbstständig SQL-Abfragen ausführen. Diese Einschränkung muss technisch durchgesetzt werden und darf nicht
    lediglich Bestandteil des Systemprompts sein. Insbesondere: Kein SQL-Ausführungswerkzeug für den KI-Assistenten
    bereitstellen. Keinen generischen Superset-REST-Aufruf als KI-Werkzeug bereitstellen. Keine automatische
    Ausführung infolge einer Änderung des SQL-Editors. Keine indirekte Ausführung über andere Superset-Endpunkte
    ermöglichen. Metadatenabrufe und die Ausführung fachlicher SQL-Abfragen getrennt behandeln.“
  - Zum Client: „Die vollständige dokumentierte REST-API generieren, nicht nur die für SQL Lab benötigten
    Endpunkte.“, „Keine Generierung voraussetzen, die während des Builds einen Internetzugang benötigt.“, „Gson für
    die JSON-Verarbeitung bevorzugen, sofern mit dem gewählten Generator kompatibel.“, „Generierten Code nicht manuell
    verändern.“, „Kein separates GitHub-Repository anlegen.“
  - Zur Anmeldung: „Die konkrete Authentifizierung gegenüber der eingesetzten Superset-Instanz ist noch nicht geklärt
    und ausdrücklich nicht Gegenstand dieses Implementierungsauftrags. Bereite jedoch eine austauschbare
    Authentifizierungskomponente vor […]. Insbesondere darf keine bestimmte Authentifizierungsmethode fest in die
    Fachlogik oder die Benutzeroberfläche eingebaut werden.“ Dazu Angelo am 03.12.2026, 16:13 MEZ, im Strang zur
    Anmeldung: „Die übrige SQL-Lab-Integration kann unabhängig vom konkreten Verfahren zur Token-Beschaffung
    fertiggestellt werden. Die Authentifizierung bleibt eine austauschbare Strategie.“
- Bezüge:
  - [ADR 0027](0027-beobachter-statt-abfragen.md): kein Polling, siehe Abschnitt 7
  - [ADR 0036](0036-gemeinsame-systemzugriffsarchitektur.md): Systemzugriff über Ports, keine Magic Numbers
  - [docs/grenzen.md](../grenzen.md): die Grenzkonstanten dieses Bereichs

## 1. Entscheidung in einem Satz

Das Command Deck bekommt den Bereich **SQL Lab**: Space Harvester spricht mit Apache Superset nur über dessen
REST-API, über einen vollständig aus der offiziellen OpenAPI-Spezifikation erzeugten Java-Client; der Chat erkundet
Metadaten und schreibt den SQL-Entwurf, und **ausgeführt wird nur, während eine Maus- oder Tastatureingabe des Nutzers
verarbeitet wird**. Diese Trennung liegt im Code, nicht in der Systemnachricht.

## 2. Aufbau

| Schicht | Ort | Inhalt |
|---|---|---|
| Erzeugter Client | Modul `superset-api-client` | Alle 365 Operationen der Spezifikation, bei jedem Build neu erzeugt; im Repository steht nur die Spezifikation, eine Vorlage und sechs handgeschriebene Klassen für Formular-Rümpfe |
| Fachmodell und Ports | `command-deck`, Paket `deck.sqllab` | Ports `SqlLabServer`, `SqlLabConnection`, `SqlCatalog`, `SqlExecutor`, `SqlDrafts`, `UserActionCheck`; Sitzung `SqlLabSession`; Datentypen (`SqlDatabase`, `SqlTable`, `SqlColumn`, `SqlDataset`, `SqlRun`, `SqlResult` …). Kennt weder Swing noch HTTP, JSON oder Superset |
| Adapter | `command-deck`, Paket `deck.sqllab.superset` | `SupersetSqlLabServer`, `SupersetCatalog`, `SupersetExecutor`, `SupersetHttp`, `SupersetAccess`, `SupersetAuthentication`. Einziger Nutzer des erzeugten Clients |
| Oberfläche | App, Paket `app.ui.deck` | `SqlLabWorkspace` (Verbindungen als Reiter, Formular), `SqlLabView` (Objektbrowser, Editor, Ergebnis), `UserGesture` |
| Chat | App, Paket `app.chat` | `SqlLabChatTools` |

Die Ports decken die sechs Anwendungsfälle des Auftrags: Datenquellen erkunden, Datenbankmetadaten sowie Tabellen und
Spalten lesen (`SqlCatalog`), Entwürfe verwalten (`SqlDrafts`), ausführen und abbrechen (`SqlExecutor`), Ergebnisse
abrufen und darstellen (`SqlResult`, `SqlRunReport` an der Sitzung). ArchUnit-Regeln halten die Richtung fest
(`SqlLabLayeringTest`, `SqlLabChatSeparationTest`).

## 3. Der erzeugte Client

- **Generator:** OpenAPI Generator 7.28.0, Generator `java`, Bibliothek `native` (das `java.net.http` des JDK). Nur
  diese Bibliothek nimmt den `HttpClient.Builder` der App entgegen, also Proxy, PAC und das TLS-Vertrauen aus dem
  Windows-Speicher, wie BetaView und E-Akte sie schon nutzen. Apache HttpClient und Spring RestClient sind im Projekt
  abgelehnt.
- **JSON: Jackson 3 statt Gson.** Angelo bevorzugt Gson, „sofern mit dem gewählten Generator kompatibel“. Die
  Bibliothek `native` kennt Gson nicht; Gson gäbe es nur mit einer anderen HTTP-Bibliothek (OkHttp), die dann neben
  dem `HttpClient` der App eine zweite Netzanbindung mit eigenem Proxy- und Zertifikatsweg wäre. Der Client nutzt
  deshalb Jackson 3 wie der Core.
- **Ohne Netz und reproduzierbar:** Der Generator läuft als eigenes Programm (`JavaExec` mit dem einen JAR
  `openapi-generator-cli`), aus der Spezifikation unter `superset-api-client/spec/openapi.json`. Das JAR kommt wie
  jede Abhängigkeit aus Maven Central und liegt danach im Gradle-Cache; die Erzeugung selbst fragt nichts ab. Der Task
  `verifySupersetClientReproducible` (Teil von `check`) erzeugt den Client ein zweites Mal und vergleicht beide
  Ergebnisse Datei für Datei.
- **Erzeugter Code steht nie im Repository** (`build/generated`), also kann ihn niemand von Hand ändern.
  `GeneratedClientCoversSpecTest` prüft, dass jede Operation der Spezifikation im Client steht.
- **Spezifikation tauschen:** Datei ersetzen, Tabelle in `spec/README.md` nachziehen, `check` laufen lassen; zum
  Ausprobieren `-PsupersetSpec=<Datei>`. Welche Superset-Fassung der spätere Server hat, ist noch nicht bekannt.
- **Zwei Abweichungen von den Vorlagen des Generators**, beide in der einen ersetzten Vorlage
  `templates/libraries/native/api.mustache` markiert und in `templates/README.md` begründet: Formular-Rümpfe ohne
  Apache HttpClient (eigene Klassen in `superset.form`), und der Abfrageparameter `q` als JSON (das Original schriebe
  `toString()` des Modells in die URL).

## 4. Anmeldung als Erweiterungspunkt

`SupersetAuthentication` ist eine Strategie mit vier Stellen: `configure` (HTTP-Client einstellen, etwa
`CookieHandler`), `open` (anmelden; darf blockieren und Hinweise für den Nutzer melden), `Session.apply` (jede
Anfrage ergänzen: `Authorization`, CSRF-Token), `Session.judge` und `Session.renew` (fehlende oder abgelaufene
Anmeldung erkennen und ohne den Nutzer erneuern). Damit lassen sich Bearer-Token, Cookie-Sitzung, CSRF-Token und eine
Anmeldung über einen Identitätsanbieter abbilden.

- Welche Verfahren es gibt, steht in genau einer Liste: `new SupersetSqlLabServer(http, timeout,
  List.of(SupersetLogin…))` in `MainWindow`. Das erste ist die Vorgabe.
- Das Fachmodell sieht davon nur Kennung und Namen (`SqlLabLogin`, `SqlLabProfile.login`). Die Oberfläche zeigt die
  Auswahl „Anmeldung“ nur, wenn es mehr als ein Verfahren gibt.
- Braucht ein Verfahren eine Eingabe im Formular (etwa einen KeePass-Eintrag), meldet es eine Zeile über
  `SqlLabLoginField` an (`commandDeck.sqlLabLoginFields`). Das Formular kennt die Zeile nicht, es stellt sie nur dar
  und fragt sie vor dem Verbinden (`accept()`).
- Dieser Auftrag liefert das Verfahren „ohne Anmeldung“ (`SupersetLogin.none()`), für Server ohne Anmeldung und für
  die Tests. Das erste echte Verfahren ist der persönliche API-Schlüssel als Bearer-Token
  (`BearerTokenAuthentication` im Paket `deck.sqllab.superset.auth`, Schlüssel aus KeePass); Voraussetzung am Server,
  Einrichtung und Schutz des Schlüssels stehen in [SUPERSET_LOGIN.md](../SUPERSET_LOGIN.md). Das zweite ist die
  Anmeldung über Keycloak mit Benutzer und Kennwort (`KeycloakSessionAuthentication`): Der Anmeldeweg geht per
  HTTP ohne Browser (`KeycloakFormLogin` im Paket `deck.keycloak`), das Ergebnis ist die Cookie-Sitzung von
  Superset mit CSRF-Token; am Server ist dafür nichts zu ändern. Ablauf und Schutz stehen im selben Dokument.

## 5. Die technische Sperre gegen eine Ausführung durch die KI

Sechs Vorkehrungen, jede für sich wirksam:

1. **Getrennte Zugänge.** Eine Verbindung gibt zwei Objekte heraus: `SqlCatalog` (Metadaten lesen) und `SqlExecutor`
   (ausführen). Die Werkzeuge des Chats (`SqlLabChatTools`) bekommen beim Bau nur den Katalog, die Entwürfe
   (`SqlDrafts`) und eine Lesefunktion für das letzte Ergebnis des Nutzers. Sitzung, Verbindung und Executor erreichen
   sie nicht; `SqlLabChatSeparationTest` verbietet diese Abhängigkeiten für das ganze Paket `app.chat`.
2. **Feste Listen je Zugang im HTTP-Weg.** `SupersetHttp` sendet nur, was auf der Liste seines Zugangs steht
   (`SupersetAccess`), und nur an den Server der Verbindung. Der Zugang des Katalogs enthält sieben lesende Pfade
   (Datenbanken, Kataloge, Schemata, Tabellen, Tabellenstruktur, Datasets); der des Executors
   `POST /api/v1/sqllab/execute/`, `GET /api/v1/sqllab/results/`, `GET /api/v1/query/{id}` und
   `POST /api/v1/query/stop`. Alles andere wird abgelehnt, bevor es das Netz erreicht. So ist auch der indirekte Weg
   versperrt: Endpunkte, die SQL nur mittelbar ausführen (Diagrammdaten, Vorschauen, Schätzungen, Exporte,
   SQL-Prüfung), stehen auf keiner Liste, obwohl der erzeugte Client sie alle kennt.
3. **Kein Werkzeug zum Ausführen, keines für freie API-Aufrufe.** Die Werkzeuge sind eine feste Liste von zehn:
   Datenbanken, Schemata (mit Katalogen), Tabellen und Sichten, Tabellenstruktur, Datasets suchen, Dataset
   beschreiben, Entwurf lesen, Entwurf schreiben, Entwurf anlegen, Ergebnis des Nutzers lesen.
4. **Ausführen verlangt eine Eingabe.** `SqlLabSession.run` fragt vor allem anderen `UserActionCheck`. Die App setzt
   dafür `UserGesture`: wahr nur auf dem EDT und nur, solange dort gerade eine Maus- oder Tastatureingabe verarbeitet
   wird (`EventQueue.getCurrentEvent() instanceof InputEvent`). Ein Aufruf von einem anderen Thread, ein eingereihter
   Aufruf (`invokeLater`, `invokeAndWait`) und ein `doClick()` sind keine Eingabe; es wird `NotUserTriggeredException`
   geworfen und nichts gesendet. Selbst wenn ein Werkzeug also an die Sitzung käme, könnte es nicht ausführen.
5. **Keine Ausführung durch Änderung des Editors.** Am Text des Entwurfs hängt kein Beobachter, der ausführt. In der
   ganzen App ruft nur `SqlLabEditorPane.run()` die Sitzung auf (ArchUnit-Regel), und diese Methode hängt am Knopf
   „Ausführen“ und an Strg+Eingabe im Editor.
6. **Keine stille Wiederholung.** Erneuert eine Anmeldung sich mitten in der Arbeit, wiederholt der Adapter nur
   lesende Anfragen. Ein `POST`, also auch das Ausführen, geht nie von selbst ein zweites Mal hinaus.

Die Systemnachricht sagt dem Modell zusätzlich, dass es nicht ausführen kann und den Nutzer bitten soll; darauf
verlässt sich nichts.

**Preis der vierten Vorkehrung:** Eine Bedienhilfe, die den Knopf „Ausführen“ nicht über Maus oder Tastatur, sondern
über die Barrierefreiheits-Schnittstelle auslöst, kommt als Aufruf an und führt nicht aus. Strg+Eingabe im Editor und
die Leertaste auf dem Knopf bleiben nutzbar. Sollte das jemanden behindern, braucht es einen eigenen, ebenfalls nur
für den Nutzer erreichbaren Weg; eine Lockerung der Prüfung ist keiner.

## 6. Was der Chat sieht

Metadaten holt der Chat bei Bedarf, Ebene für Ebene; nichts wird vorab in die Anfrage geladen. Lange Listen kommen
stückweise mit `ab`, so viel je Aufruf, wie das gewählte Modell fasst (derselbe Weg wie beim Lesen von Texten in den
anderen Bereichen); eine feste Obergrenze für Namen gibt es nicht. Das Ergebnis einer Abfrage liest der Chat nur, wenn
der Nutzer sie ausgeführt hat, und zwar aus dem Speicher der App, ohne neue Anfrage an den Server. Ein Entwurf, den
der Chat schreibt, ersetzt den Text im Editor (mit Strg+Z rückgängig zu machen) oder öffnet einen neuen Reiter.

## 7. Ausführung sofort und im Hintergrund

Superset führt je nach Datenbankverbindung sofort aus (die Antwort trägt das Ergebnis) oder im Hintergrund
(`allow_run_async`). Im zweiten Fall fragt der Adapter den Zustand der einen laufenden Abfrage nach
(`GET /api/v1/query/{id}`, erst nach 0,5 s, dann in wachsenden Abständen bis 5 s) und holt am Ende das Ergebnis
(`GET /api/v1/sqllab/results/`).

Das ist eine Nachfrage in Abständen, und ADR 0027 lehnt Polling ab. Die REST-API von Superset bietet für den Zustand
einer SQL-Lab-Abfrage aber keinen anderen Weg (die eigene Oberfläche von Superset fragt genauso nach). Die Nachfrage
ist deshalb auf das Nötige begrenzt: Es gibt sie nur, solange eine vom Nutzer gestartete Hintergrundabfrage läuft, sie
endet mit ihr, und sonst fragt SQL Lab nichts von selbst ab. Innerhalb der App bleibt es bei Beobachtern: Die Sitzung
meldet Zwischenstände und das Ende an die Oberfläche.

Abbrechen sendet `POST /api/v1/query/stop`; kommt der Abbruch nicht an, steht das rot in der Statuszeile und die
Abfrage läuft sichtbar weiter.

## 8. Oberfläche

Wiederverwendet sind: `NavigationTree` für beide Bäume des Objektbrowsers, `SideCards` für die zwei Sichten
„Datenbanken“ und „Datasets“, der gemeinsame Editor des Command Deck (`DocumentEditor`, SQL-Hervorhebung über die
Dateiendung `.sql`), `ClosableTab` für Verbindungen und Entwürfe, die Reiterzeile der Leseansicht (`TabStrip`) für
die Entwürfe (mehr Reiter als Platz rollen, das Plus bleibt zu sehen), die Leiste mit der Lupe samt Aktionen
(`DeckBars`), die Statuszeile der App (`StatusNote`), der eine Play-Knopf, `SaveChooser` und der Export-Knopf.

- **Objektbrowser:** Jede Ebene wird erst beim Aufklappen gelesen. Ein Fehler steht rot am Knoten und in der
  Statuszeile, nie als leere Liste. Datasets werden beim ersten Zeigen ihrer Sicht gelesen, gesucht wird beim Server.
- **Entwürfe** leben im Editor und nur für die Dauer der Verbindung; jeder merkt sich seine Datenbank, seinen Katalog
  und sein Schema. Gespeicherte Abfragen von Superset nutzt dieser Auftrag nicht.
- **Ergebnis:** Spalten aus der Antwort, Zahlen rechtsbündig, SQL-NULL als blasses „NULL“. Zeilenzahl, Dauer und ein
  erreichtes Limit stehen in der Statuszeile; die Meldung der Datenbank im Wortlaut.
  Je Verbindung gibt es ein Ergebnis, das der zuletzt ausgeführten Abfrage; die Statuszeile nennt den Entwurf, aus
  dem sie stammt.
- **Export:** CSV, so dass Excel auf einem deutschen Windows sie ohne Umweg öffnet (UTF-8 mit Kennung, Semikolon,
  Dezimalkomma). Geschrieben wird, was die Tabelle zeigt, ohne neuen Abruf. Werte bleiben unverändert; einen
  Schutz-Vorsatz gegen Formeln gibt es nicht, weil er Daten verfälschte.
- **Frist:** `deck.timeouts.sqllab-seconds` (Einstellungen › Mainframe › „Fristen im Command Deck“), Vorgabe 120 s.

## 9. Tests

Alle Tests laufen gegen den nachgestellten Server `FakeSupersetServer` (Testfixture in `command-deck`), nie gegen eine
echte Instanz:

- `superset-api-client`: Erzeugung deckt die Spezifikation, zwei Läufe sind gleich, kein Apache HttpClient im
  erzeugten Code, `q` geht als JSON hinaus.
- `command-deck`: Katalog, Ausführung sofort und im Hintergrund, Abbruch, Fehler, Zugangslisten, Anmeldung (Bearer,
  Cookie mit CSRF, abgelaufene Sitzung), Sitzungsablauf, Schichtregeln.
- App: Verbinden und Formular, Objektbrowser Ebene für Ebene, Ausführen per Mausklick und Strg+Eingabe, Abbruch,
  Zeilenlimit, CSV-Export, Werkzeuge des Chats. Die Sperre ist an drei Stellen belegt: `UserGestureTest` (was eine
  Eingabe ist), `SqlLabWorkspaceTest.nothingButAnInputExecutes` (kein Aufruf und keine Änderung am Entwurf führt aus)
  und `SqlLabChatToolsTest`/`SqlLabChatScopeTest` (nach jedem Werkzeug zählt der Server null Ausführungen und keine
  Anfrage außer Metadaten).

## 10. Entscheidungen des Architekten (nicht Angelos Wortlaut)

- Bibliothek `native` und Jackson 3 statt Gson (Abschnitt 3).
- Die Prüfung der Eingabe in der Sitzung zusätzlich zur Trennung der Zugänge (Abschnitt 5, Punkt 4), samt ihrem Preis.
- Nachfragen nach dem Zustand einer Hintergrundabfrage trotz ADR 0027 (Abschnitt 7).
- Entwürfe nur im Speicher, CSV als Exportformat, Zeilenlimits 10 bis 100.000 mit Vorgabe 1.000 (Abschnitt 8).
- Verbunden wird wie in den anderen Bereichen beim ersten Zeigen mit der gemerkten Adresse; gemerkt werden Adresse,
  Verfahren und die Proxy-Wahl, nie Zugangsdaten.

## 11. Nicht Teil dieses Auftrags

Die Tests gegen die eingesetzte Superset-Instanz. Eingehängt sind zwei Anmeldeverfahren
([SUPERSET_LOGIN.md](../SUPERSET_LOGIN.md)): der API-Schlüssel, der voraussetzt, dass die Betreiber API-Schlüssel am
Server einschalten, und die Anmeldung über Keycloak mit Benutzer und Kennwort, die ohne Änderung am Server auskommt.
