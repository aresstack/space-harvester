# ADR 0052: OpenMetadata im Command Deck – Adapter um das offizielle Java-SDK, nur lesend

- Status: **Angenommen und gebaut** (03.12.2026).
- Quellen:
  - **Maßgeblich:** Angelos Auftrag vom 03.12.2026, 21:33 MEZ: OpenMetadata parallel zur Superset-Anmeldung, „als
    neuen Tab“ im Command Deck neben E-Akte und SQL Lab. Seine Nachricht enthielt einen eingefügten Text mit einem
    Implementierungsauftrag („Integration von OpenMetadata – API-Adapter“). Er ist Arbeitsgrundlage; jede Behauptung
    darin wurde vor dem Bau geprüft (Abschnitt 3).
  - Aus dem Auftrag wörtlich: „Eigenständiges Gradle-Subprojekt innerhalb von Space Harvester.“, „Verwendung der
    offiziellen Java-Bibliotheken von OpenMetadata.“, „Kapsle den offiziellen OpenMetadata-Client hinter einem
    Infrastrukturadapter.“, „Die Bibliothek darf nicht unmittelbar aus UI-Komponenten oder KI-Tools heraus verwendet
    werden.“, „Schaffe lediglich einen geeigneten Erweiterungspunkt, über den später eine Authentifizierungsstrategie
    eingebunden werden kann.“, „Implementiere keine Authentifizierungsverfahren auf Verdacht.“, „Automatisierte
    Änderungen an produktiven Metadaten“ sind nicht Teil des Auftrags.
  - Der eingefügte Auftrag schloss Oberfläche und Objektbrowser aus; Angelos eigene Worte verlangen den Reiter.
    Gebaut ist deshalb beides: der Adapter nach dem Auftrag und der Reiter mit Objektbrowser.
- Bezüge:
  - [ADR 0051](0051-sql-lab-apache-superset-ueber-die-rest-api.md): SQL Lab, dessen Aufbau dieser Bereich übernimmt
  - [ADR 0036](0036-gemeinsame-systemzugriffsarchitektur.md): Systemzugriff über Ports, keine Magic Numbers
  - [docs/grenzen.md](../grenzen.md): die Grenzkonstanten dieses Bereichs

## 1. Entscheidung in einem Satz

Das Command Deck bekommt den Bereich **OpenMetadata**: ein eigenes Gradle-Subprojekt `openmetadata-adapter` kapselt
das offizielle Java-SDK von OpenMetadata hinter den Ports `MetadataServer` und `MetadataCatalog`; das SDK spricht HTTP
über eine Schicht des Adapters, die den Netzweg der App nimmt und **nur GET-Anfragen an den eigenen Server
hinauslässt**. Der Reiter zeigt Datenbankdienste, Datenbanken, Schemata, Tabellen und Spalten mit ihren fachlichen
Beschreibungen.

## 2. Aufbau

| Schicht | Ort | Inhalt |
|---|---|---|
| Fachmodell und Ports | `command-deck`, Paket `deck.metadata` | Ports `MetadataServer`, `MetadataConnection`, `MetadataCatalog`; Sitzung `MetadataSession`, `MetadataSessions`; Datentypen `MetadataAsset`, `MetadataPage`, `MetadataTableDetails`, `MetadataColumn`, `MetadataEntityType`, `MetadataException`. Kennt weder Swing noch HTTP noch das SDK |
| Adapter | Subprojekt `openmetadata-adapter`, Paket `deck.metadata.openmetadata` | `OpenMetadataServer`, `OpenMetadataCatalog`, `OpenMetadataHttp`, `SdkServices`, `OpenMetadataErrors`, Erweiterungspunkt `OpenMetadataAuthentication`. Einziger Nutzer des SDK (ArchUnit `OpenMetadataLayeringTest`) |
| Oberfläche | App, Paket `app.ui.deck` | `OpenMetadataWorkspace` (Verbindungen als Reiter, Formular), `OpenMetadataView`, `OpenMetadataObjectBrowser` (NavigationTree), `OpenMetadataDetails` |
| Testserver | testFixtures von `openmetadata-adapter` | `FakeOpenMetadataServer` (JDK-HTTP-Server, erfundene Daten) |

Das SDK ist im Subprojekt `implementation`: Die App sieht seine Klassen beim Übersetzen nicht. Die Adresse des
Servers und der gemerkte Proxy-Schalter stehen im AppState (`deck.openmetadata.*`), das Zeitlimit unter Einstellungen
› Mainframe (`deck.timeouts.openmetadata-seconds`, Vorgabe 30 s).

## 3. Geprüfte Annahmen des eingefügten Auftrags

| Behauptung | Befund (03.12.2026) |
|---|---|
| Es gibt `org.open-metadata:openmetadata-sdk`, `openmetadata-java-client` und `openmetadata-spec` auf Maven Central | **stimmt**; alle drei, neueste Fassung 2.1.1 |
| „`openmetadata-sdk:2.0.2`“ | gibt es, ist aber nicht die neueste; SDK und Server tragen dieselbe Versionsnummer (1.10.x … 1.13.x, 2.0.x, 2.1.x) |
| Der SDK deckt Entitäten, Suche, Lineage, Paginierung ab | **stimmt**: je Entitätsart ein Dienst (`EntityServiceBase`: `list`, `getByName`, `getVersionList` …), `SearchAPI`, `LineageAPI`, Blättern über `ListParams.after` |
| Versionsendpunkt `GET /api/v1/system/version` | **stimmt** (im SDK `SystemApi`, Modell `OpenMetadataServerVersion`); der Adapter prüft damit die Verbindung |
| JWT-Bearer-Authentifizierung | Das SDK setzt nur einen festen Token als `Authorization: Bearer` (`OpenMetadataConfig.accessToken`), ohne Erneuern. Ob der Server vor der REST-API noch eine Einmalanmeldung verlangt, ist nicht belegt |

## 4. Welche Bibliothek, und wie

- **`openmetadata-sdk` statt `openmetadata-java-client`.** Der Java-Client ist aus der OpenAPI-Spezifikation erzeugt
  und bringt Feign, OkHttp, Google-Auth, MSAL4J, Rhino und JUnit (im Compile-Scope) mit. Der SDK ist der neuere,
  handgeschriebene Weg; seine Modelle kommen aus `openmetadata-spec`, das er selbst mitbringt.
- **Nicht `OpenMetadataClient`, sondern die Dienste des SDK über eine eigene HTTP-Schicht.** `OpenMetadataClient`
  baut immer seinen eigenen OkHttp-Client (`OpenMetadataHttpClient`). Der kennt weder den Proxy noch das
  TLS-Vertrauen der App (Windows-Zertifikatspeicher), und der SDK bietet keinen Weg, ihm einen vorbereiteten Client
  zu geben. Jeder Dienst des SDK nimmt aber im Konstruktor die Schnittstelle `org.openmetadata.sdk.network.HttpClient`
  entgegen. Der Adapter setzt dort `OpenMetadataHttp` ein: `java.net.http` aus der `HttpClientFactory` der App, wie
  BetaView, E-Akte und SQL Lab. Fehler meldet sie mit denselben Ausnahmen wie der Client des SDK, damit sich dessen
  Dienste unverändert verhalten. Eine ArchUnit-Regel verbietet `OpenMetadataClient`, `OpenMetadataHttpClient` und
  OkHttp im Adapter.
- **Ausgeschlossene Abhängigkeiten:** Jersey, Apache HttpClient (im Projekt abgelehnt), Socket.IO, java-jwt, JUnit,
  Dropwizard und Lombok braucht der SDK nur für seine Tests, den Websocket-Kanal oder den OkHttp-Weg. OkHttp selbst
  bleibt im Klassenpfad, weil `EntityServiceBase` damit Pfadsegmente kodiert; Anfragen schickt OkHttp keine.
- **Version 2.1.1, austauschbar.** Die neueste Fassung liest auch ältere Server: Unbekannte Felder werden übergangen.
  Für einen bestimmten Server: `-PopenMetadataVersion=<Version des Servers>`. Liest ein älterer Server die Felder
  `owners`/`domains` einer Tabelle nicht (HTTP 400), liest der Adapter sie ohne diese beiden Felder.

## 5. Nur lesen, technisch durchgesetzt

Der Auftrag schließt Änderungen an produktiven Metadaten aus. Das steht nicht nur im Fachmodell (es hat keine
schreibende Methode), sondern in der HTTP-Schicht:

- `OpenMetadataHttp` lässt nur `GET` hinaus. `POST`, `PUT`, `PATCH`, `DELETE` enden ohne Anfrage mit
  `ReadOnlyRefusal` (Grund `NOT_ALLOWED`), auch wenn ein Dienst des SDK sie verlangt (`ReadOnlyTest`).
- Nur der eigene Server: Pfade gelten relativ zu `<server>/api`; `//…` und `/../` werden abgelehnt; Weiterleitungen
  folgt der Client nicht (`Redirect.NEVER`). Eine Weiterleitung meldet der Adapter mit dem Zielrechner (ohne Pfad,
  der Sitzungskennungen enthalten kann).

## 6. Anmeldung: nur der Erweiterungspunkt

`OpenMetadataAuthentication` ist der Erweiterungspunkt: `configure(HttpClient.Builder)` (etwa Cookie-Speicher),
`open(HttpClient, URI, Consumer<String>)` beim Verbinden, danach `Credentials.apply(HttpRequest.Builder)` für jede
Anfrage und `Credentials.renew()` nach HTTP 401 (der Adapter wiederholt die Anfrage dann einmal; gefahrlos, weil sie
nur liest). Die App reicht Verfahren als `OpenMetadataLogin` in `MainWindow` herein; bei mehr als einem zeigt das
Formular die Auswahl „Anmeldung“. **Gebaut ist nur „Ohne Anmeldung“.** Ein Verfahren (etwa Keycloak, sobald die
Superset-Anmeldung steht, oder ein JWT) kommt in einem eigenen Auftrag, wenn feststeht, was der Server verlangt. Der
Code des Superset-Anmeldestrangs ist nicht berührt.

## 7. Reiter und Objektbrowser

Aufbau wie SQL Lab: Verbindungen als Reiter mit Kreuz, „Neue Verbindung“ mit nur der Adresse (Proxy unter
„Erweitert“), beim ersten Zeigen Verbindung mit der gemerkten Adresse. Links der Objektbrowser über `NavigationTree`
mit zwei Sichten:

- **Datenbanken:** Datenbankdienst › Datenbank › Schema › Tabelle › Spalte (mit Datentyp, Unterspalten bei
  Struktur-Typen). Jede Ebene wird erst beim Aufklappen gelesen, lange Listen seitenweise („Weitere laden …“).
  Fehler stehen rot am Knoten und in der Statuszeile, nie als „leer“.
- **Suche:** Tabellen nach Name und Beschreibung über die Suche des Servers (`table_search_index`).

Ein Klick zeigt rechts Weg, fachliche Beschreibung und bei Tabellen die Spalten (Datentyp, Schlüssel, Beschreibung,
Tags), dazu Tags, Verantwortliche und Domänen. Die Version des Servers steht nach dem Verbinden in der Statuszeile.

## 8. Was der Port darüber hinaus liest

Der Auftrag nennt die ganze API als Ziel. Der Port `MetadataCatalog` deckt sie lesend ab, ohne SDK-Typen
herauszugeben: `list(MetadataEntityType, Filter, after)` für 34 Entitätsarten (Dienste, Datenbanken, Tabellen,
Prozeduren, Glossare und Begriffe, Klassifikationen und Tags, Domänen und Datenprodukte, Pipelines, Dashboards,
Diagramme, Datenmodelle, Topics, ML-Modelle, Container, Suchindizes, Kennzahlen, Abfragen, API-Sammlungen und
-Endpunkte, Benutzer, Teams, Rollen, Richtlinien, Testsuiten, Testfälle, Testdefinitionen, Datenverträge),
`asset`/`entityJson` (ganzes Objekt), `lineageJson` (Herkunft auf- und abwärts), `versionsJson`
(Änderungshistorie), `searchTables`. Welche Arten ein Server kennt, hängt von seiner Version ab; eine unbekannte
meldet er als „nicht gefunden“. Die Oberfläche nutzt davon bisher den Datenbankbaum und die Suche.

## 9. Abgrenzung

- **Keine eigenen Chat-Werkzeuge.** Der Chat sieht wie in jedem Bereich nur die Ansicht (Objektbrowser und gezeigte
  Beschreibung). Werkzeuge zum Nachschlagen in OpenMetadata (etwa Tabellen und Begriffe für den SQL-Assistenten) sind
  ein eigener Auftrag. Der Chat-Hinweis des Bereichs sagt das.
- **Keine Anmeldung auf Verdacht** (Abschnitt 6), keine schreibenden Aufrufe (Abschnitt 5).
- **Nicht gegen einen echten Server geprüft.** Alle Tests laufen gegen `FakeOpenMetadataServer`; die Antworten haben
  die Form der REST-API (`data` + `paging.after`, `hits.hits[]._source`), die Daten sind erfunden.
