# Anmeldung am Superset-Server (SQL Lab)

Das SQL Lab im Command Deck meldet sich nativ in Java am Superset-Server an, über den HTTP-Client der App und den aus
der OpenAPI-Spezifikation erzeugten Superset-Client. Es gibt keinen Browser, keine Browser-Engine und keine
Browserautomatisierung. Im Formular „Neue Verbindung zu SQL Lab“ stehen unter **Anmeldung** drei Verfahren:

| Verfahren | Wofür |
|---|---|
| Ohne Anmeldung (Vorgabe) | Server, die keine Anmeldung verlangen |
| Keycloak (Benutzer und Kennwort) | Server, die ihre Benutzer über Keycloak anmelden; ohne Änderung am Server |
| API-Schlüssel | Server, an denen die Betreiber persönliche API-Schlüssel eingeschaltet haben |

Alle fachlichen Zugriffe (Datenbanken, Schemata, Tabellen, SQL ausführen) gehen bei jedem Verfahren ausschließlich
über die REST-API von Superset.

# Anmeldung über Keycloak (Benutzer und Kennwort)

Für Superset-Server, die als OAuth-Anbieter Keycloak eingetragen haben und unangemeldete Anfragen zur Anmeldung bei
Keycloak weiterleiten. Die App geht denselben Weg wie ein Browser (OpenID Connect, Authorization Code Flow), aber
selbst und nur mit HTTP-Anfragen. Am Server muss dafür nichts geändert werden.

## Voraussetzungen

- Der OAuth-Anbieter heißt in der Konfiguration von Superset `keycloak`; die Anmeldung beginnt dann unter
  `/login/keycloak`. Ein anderer Name ist im Code ein Parameter von `KeycloakSessionAuthentication`, im Formular
  aber noch nicht wählbar.
- Keycloak fragt nur nach Benutzer und Kennwort. Verlangt es einen weiteren Schritt (Einmalkennwort, Bestätigung
  von Nutzungsbedingungen, Kennwortwechsel), endet die Anmeldung mit einer Meldung, die das sagt.
- Die Anmeldeseite von Keycloak enthält das Formular `kc-form-login`. Das ist in jedem Thema von Keycloak so, auch
  in solchen mit eigenen Web-Komponenten.

## Einrichten

1. In KeePass genügt ein Eintrag mit **Benutzername** und **Kennwort** der Anmeldung bei Keycloak. Es ist der
   Zugang der zentralen Anmeldung: Derselbe Eintrag gilt für jeden Server dahinter, sein URL-Feld wird nicht
   geprüft. Ein eigener Eintrag je Server ist nicht nötig.
2. Im Verbindungsformular des SQL Lab die Adresse des Servers eintragen, als Anmeldung **Keycloak (Benutzer und
   Kennwort)** und als **KeePass-Eintrag** diesen Eintrag wählen, dann **Verbinden**.

Als Adresse des Servers darf auch die Adresse einer Seite aus dem Browser stehen, etwa
`https://superset.example.org/sqllab/`. Wo die Anwendung liegt, erfährt die App vom Server selbst: Keycloak leitet
zu ihrer Rückkehradresse `<Anwendung>/oauth-authorized/keycloak`, und davor liegt die REST-API. Führt die
Anmeldeadresse unter der eingetippten Adresse nicht zum Anmeldedienst, versucht die App sie unter jedem Pfad
darüber.

Während des Verbindens steht in der Statuszeile, was geschieht: „Rufe die Anmeldung von … auf“, „Sende Benutzer und
Kennwort an …“ (mit dem Rechner des Anmeldedienstes), „Prüfe die Anmeldung am Server“, „Angemeldet als …“.

## Der Ablauf

| Schritt | Anfrage | Antwort |
|---|---|---|
| 1 | `GET /login/keycloak` an Superset | Weiterleitung zu Keycloak; Superset setzt sein Sitzungs-Cookie |
| 2 | `GET` der Adresse von Keycloak (`…/protocol/openid-connect/auth`) | die Anmeldeseite; Keycloak setzt die Cookies der Anmeldung |
| 3 | `POST` von `username`, `password`, `credentialId` an die Zieladresse des Formulars | Weiterleitung zurück zu Superset, mit einem einmal gültigen Code |
| 4 | `GET /oauth-authorized/keycloak` an Superset | Superset tauscht den Code selbst ein und meldet die Sitzung an |
| 5 | `GET /api/v1/me/` | der angemeldete Benutzer; erst damit gilt die Verbindung |

Vor der ersten schreibenden Anfrage kommt `GET /api/v1/security/csrf_token/` dazu.

Verlangt die REST-API in Schritt 5 eine Anmeldung, obwohl Superset sie in Schritt 4 übernommen hat (Weiterleitung
zur Startseite), geht die App den Weg weiter, den ein Browser an dieser Stelle geht: Sie lädt die Seite, zu der
Superset nach der Rückkehr leitet, folgt deren Weiterleitungen und fragt die REST-API danach einmal neu. Schickt
die Seite erneut zur Anmeldung und kennt Keycloak den Benutzer noch, leitet es ohne Formular zurück, und die
Sitzung entsteht dabei neu. Zeigt Keycloak sein Formular erneut, wird nichts gesendet. Benutzer und Kennwort
gehen auf diesem Weg nie ein zweites Mal hinaus.

**Was aus HTML gelesen wird:** genau ein Wert, die Zieladresse (`action`) des Formulars `kc-form-login` in der
Anmeldeseite von Schritt 2, mit jsoup. Sie trägt Werte, die Keycloak je Anmeldeversuch neu vergibt (`session_code`,
`execution`, `tab_id`) und nur in dieser Seite nennt; ohne sie gibt es Schritt 3 nicht. Sonst wird aus keiner Seite
etwas gelesen, weder Felder noch Meldungen, und es läuft kein JavaScript. Ob eine Anmeldung abgelehnt wurde, erkennt
die App daran, dass Keycloak dieses Formular nach Schritt 3 erneut zeigt.

## Schutz von Benutzer und Kennwort

- Benutzer und Kennwort werden erst aus KeePass gelesen, wenn Keycloak das Formular zeigt, und stehen nur für das
  Senden im Arbeitsspeicher. Gemerkt wird ausschließlich der Titel des KeePass-Eintrags.
- Das URL-Feld des Eintrags wird nicht geprüft (zentrale Anmeldung, ein Zugang für viele Server). Wohin Benutzer
  und Kennwort gehen, bestimmt damit die eingetippte Adresse des Servers: an den Anmeldedienst, zu dem er
  weiterleitet. Dessen Rechner steht während des Verbindens in der Statuszeile.
- Gesendet werden sie genau einmal je Anmeldung, nur über HTTPS und nur an den Server, der das Formular geliefert hat
  und zu dem Superset weitergeleitet hat. Zielt das Formular auf einen anderen Server, wird nichts gesendet.
- Lehnt Keycloak sie ab, werden sie nicht noch einmal gesendet, und der gemeinsame Anmeldeschutz des Command Deck
  merkt sich das am KeePass-Eintrag (Schutz vor der Kontosperre): Kein Bereich versucht ihn von selbst erneut.
- Weiterleitungen folgt die App einzeln und höchstens 20-mal. Jeder Server bekommt nur seine eigenen Cookies
  (RFC 6265); Cookies stehen nur im Arbeitsspeicher der Verbindung und sind nach dem Trennen verworfen.
- Im Log (`command-deck.sqllab.login`) steht je Anfrage eine Zeile mit Methode, Rechner, Pfad, den Namen der
  Parameter, dem HTTP-Status und den Namen der Cookies, die die Antwort setzt. Zugangsdaten, Codes, die Werte von
  Cookies und CSRF-Token stehen in keinem Log und keiner Meldung.
- Anmeldung und REST-API treten mit derselben Kennung (`User-Agent`) auf, wie ein Browser.
- Läuft die Sitzung bei Superset ab, geht die App den Weg einmal neu. Gilt die Anmeldung bei Keycloak noch, gelingt
  das ohne Kennwort; sonst werden Benutzer und Kennwort frisch gelesen und einmal gesendet. Scheitert das, meldet
  sich die Verbindung nicht noch einmal von selbst an. Eine lesende Anfrage wird danach einmal wiederholt, das
  Ausführen von SQL nie: Das löst immer der nächste Klick aus.
- Proxy (auch PAC) und TLS-Vertrauen sind die der App. Die Prüfung der Serverzertifikate wird nie abgeschaltet.

## Meldungen

| Meldung | Bedeutung |
|---|---|
| „… zeigt das Anmeldeformular erneut: Benutzer oder Kennwort abgelehnt“ | Keycloak hat die Zugangsdaten nicht angenommen |
| „… verlangt nach Benutzer und Kennwort einen weiteren Schritt …“ | Keycloak will mehr als das Kennwort, etwa ein Einmalkennwort; das kann die App nicht |
| „… zeigt kein Anmeldeformular von Keycloak“ | Superset leitet zu einem Dienst weiter, der kein Keycloak-Formular zeigt |
| „Der Server hat unter /login/keycloak nicht zu einem Anmeldedienst weitergeleitet …“ | Der Server meldet nicht über Keycloak an, oder der Anbieter heißt dort anders |
| „… hat Benutzer und Kennwort angenommen, aber der Server hat danach keine Sitzung angelegt …“ | Keycloak kennt den Benutzer, Superset lässt ihn nicht zu (Superset leitet nach der Rückkehr wieder zur Anmeldeseite) |
| „… und der Server hat die Anmeldung übernommen …. Seine REST-API unter … erkennt die Sitzung aber nicht, auch nicht nach dem Laden der Seite …“ | Superset hat angemeldet (Weiterleitung zur Startseite), die REST-API unter der genannten Adresse antwortet aber nicht als angemeldet, auch nicht nach dem Weg eines Browsers |
| „Das Zertifikat des Servers wurde nicht als vertrauenswürdig erkannt“ | Die Zertifizierungsstelle fehlt im TLS-Vertrauen der App |

Meldungen zu einem unerwarteten Weg nennen am Ende die besuchten Stationen („Weg: Rechner/Pfad → HTTP-Status“), ohne
Parameter.

Die Meldung zur nicht erkannten Sitzung nennt alles, was der Server an dieser Stelle geantwortet hat: wohin die
REST-API weiterleitet („weiter zu …“, mit den Namen der Parameter), welche Cookies die Antwort auf die Rückkehr
gesetzt hat und welche die Anfrage an die REST-API trug (jeweils nur die Namen, nie Werte), und den Weg der Seite
danach. Im Formular steht die Meldung vollständig und umbrochen.

## Stand der Erprobung

Geprüft ist der Weg mit automatischen Tests gegen nachgebaute Server (Superset mit OAuth-Anbieter, Keycloak mit
Anmeldeformular). Aus einer echten Umgebung belegt sind die Schritte 1 bis 4: die Weiterleitung zur Anmeldeseite,
das Formular `kc-form-login`, die Annahme von Benutzer und Kennwort, die Rückkehr mit Code zu
`/oauth-authorized/keycloak` und die Weiterleitung von Superset zur Startseite. Schritt 5 ist dort noch nicht
gelungen: Die REST-API hat die Anfrage direkt nach der Rückkehr zur Anmeldung weitergeleitet, obwohl der
Cookie-Speicher der App für die dort gesetzten Cookies dasselbe sendet wie ein Browser (als Test festgehalten). Die
Ursache ist nicht belegt; seither geht die App an dieser Stelle den Weg des Browsers weiter und nennt in der
Meldung, was der Server geantwortet hat. Die Liste der Datenbanken ist dort noch zu zeigen.

## Wiederverwendung

Der Anmeldeweg selbst kennt Superset nicht: `KeycloakFormLogin` im Paket `deck.keycloak` (`command-deck`) nimmt die
Anmeldeadresse einer Anwendung, einen HTTP-Client mit Cookie-Speicher und eine Quelle für Benutzer und Kennwort. Eine
andere Anwendung hinter Keycloak nutzt dieselbe Klasse und ergänzt nur, wie sie ihre Sitzung prüft. Für Superset tut
das `KeycloakSessionAuthentication` (Paket `deck.sqllab.superset.auth`) hinter dem Erweiterungspunkt
`SupersetAuthentication`; die Zugangsdaten liefert `KeePassKeycloakAccounts`.

# Anmeldung mit API-Schlüssel

Dieses Verfahren meldet mit einem **Bearer-Token** an, dem **persönlichen API-Schlüssel** von Apache Superset; woher
ein Token kommt, ist austauschbar (siehe [Erweiterung](#erweiterung-andere-token-quelle)). Es braucht eine Einstellung
am Server.

## Voraussetzung am Server (für die Betreiber)

Persönliche API-Schlüssel müssen in der Konfiguration des Superset-Servers eingeschaltet sein. Die
Betreiber-Dokumentation von Superset 6.1.0 nennt dafür in `superset_config.py`:

```python
FAB_API_KEY_ENABLED = True
FEATURE_FLAGS = {"FAB_API_KEY_ENABLED": True}
```

Quelle: <https://superset.apache.org/admin-docs/6.1.0/security/#api-key-authentication>. Dort steht
auch: Ein Schlüssel gilt für alle Endpunkte der REST-API, und der Server führt jede Anfrage mit den
Rechten des Benutzers aus, der den Schlüssel angelegt hat. An der Anmeldung der Weboberfläche
(etwa über einen Identitätsanbieter) ändert das nichts.

Ohne diese Einstellung lehnt der Server jede Anfrage mit Schlüssel ab; das SQL Lab meldet dann
„Der Server lehnt das Token ab (HTTP 401)“ oder eine Weiterleitung zur Anmeldeseite.

Nicht aus der Dokumentation hervor geht, ob der Server bei Anfragen mit Schlüssel zusätzlich ein
CSRF-Token verlangt. Das SQL Lab sendet es deshalb bei schreibenden Anfragen immer mit (siehe
[Was die App sendet](#was-die-app-sendet)); ein Server ohne CSRF-Endpunkt bekommt die Anfrage ohne.

## Schlüssel anlegen und in KeePass ablegen

1. In der Weboberfläche von Superset anmelden, Benutzermenü › **Info** › Abschnitt **API Keys** ›
   **+ API Key**. Superset zeigt den Schlüssel nur dieses eine Mal.
2. In KeePass einen eigenen Eintrag anlegen:
   - **Kennwort**: der API-Schlüssel
   - **URL**: die Adresse des Superset-Servers, etwa `https://superset.example.org`
   - Titel beliebig, Benutzername wird nicht gebraucht
3. Im Verbindungsformular des SQL Lab als Anmeldung **API-Schlüssel** und als **KeePass-Eintrag**
   diesen Eintrag wählen, dann **Verbinden**.

Zurückgezogen wird ein Schlüssel in Superset an derselben Stelle (löschen). Das Schließen der
Verbindung im SQL Lab verwirft nur die Kopie im Arbeitsspeicher der App.

## Was die App sendet

| Anfrage | Kopfzeilen der Anmeldung |
|---|---|
| jede | `Authorization: Bearer <Schlüssel>` |
| schreibend (`POST`, `PUT`, `DELETE`, …) | zusätzlich `X-CSRFToken`, `Referer` des Servers und das Sitzungs-Cookie, das der Server zum CSRF-Token ausgibt |

- **Verbindungstest**: Beim Verbinden ruft die App einmal `GET /api/v1/me/` auf. Erst wenn der
  Server darauf einen angemeldeten Benutzer nennt, gilt die Verbindung; der Name erscheint in der
  Fortschrittsanzeige („Angemeldet als …“).
- **CSRF-Token**: `GET /api/v1/security/csrf_token/`, einmal vor der ersten schreibenden Anfrage.
  Lehnt der Server es später ab, holt die App ein neues.
- **Netzweg**: Proxy (auch PAC) und TLS-Vertrauen der App. Die Prüfung des Serverzertifikats wird
  nie abgeschaltet.

## Schutz des Schlüssels

- Der Schlüssel wird bei jedem Verbinden frisch aus KeePass gelesen und steht nur im Arbeitsspeicher
  der Verbindung. Gemerkt wird ausschließlich der Titel des KeePass-Eintrags.
- Er geht nur an den Rechner, den das URL-Feld seines Eintrags nennt. Ein Eintrag ohne URL oder mit
  der Adresse eines anderen Systems wird abgelehnt, bevor etwas gesendet wird; so landet nicht
  versehentlich das Kennwort eines anderen Systems beim Superset-Server.
- Jede Verbindung behält den KeePass-Eintrag, mit dem sie verbunden wurde, und liest bei abgelaufener
  Anmeldung nur diesen neu, auch wenn inzwischen für einen anderen Reiter ein anderer Eintrag gewählt
  wurde. Einschränkung: „Erneut anmelden“ baut die Verbindung neu auf und nimmt dafür den zuletzt im
  Formular gewählten Eintrag, sofern er zum selben Server gehört. Wer am selben Server mit zwei
  verschiedenen Schlüsseln arbeitet, prüft danach den Namen in „Angemeldet als …“.
- Schlüssel, CSRF-Token und Cookies erscheinen in keiner Meldung und in keinem Log. Ein Wert mit
  Leerraum, Zeilenumbruch oder Sonderzeichen wird nicht gesendet.
- Cookies nimmt und sendet die Verbindung nur für ihren eigenen Server; jede Verbindung hat ihren
  eigenen Speicher.
- Das Ausführen von SQL wird nie von selbst wiederholt. Musste die Anmeldung mitten in der Arbeit
  erneuert werden, meldet das SQL Lab das, und der nächste Klick führt aus.
- Lehnt der Server einen Schlüssel ab, merkt sich das der gemeinsame Anmeldeschutz des Command Deck
  am KeePass-Eintrag: Derselbe Schlüssel wird nicht von selbst erneut versucht. Steht in KeePass
  inzwischen ein anderer Schlüssel, übernimmt die laufende Verbindung ihn; eine lesende Anfrage
  wird damit wiederholt, SQL nicht.

## Meldungen

| Meldung | Bedeutung |
|---|---|
| „Der Server lehnt das Token ab (HTTP 401)“ | Schlüssel falsch, gelöscht, oder API-Schlüssel sind am Server nicht eingeschaltet |
| „Der Server leitet zur Anmeldeseite weiter“ | Der Server nimmt kein Bearer-Token an (API-Schlüssel nicht eingeschaltet) |
| „Der Server leitet weiter statt zu antworten … Stimmt die Adresse?“ | Adresse stimmt nicht, etwa `http` statt `https` oder ein Unterpfad fehlt |
| „Der Server kennt den Endpunkt nicht (HTTP 404)“ | Die Adresse gehört keinem Superset-Server |
| „Das Zertifikat des Servers wurde nicht als vertrauenswürdig erkannt“ | Die Zertifizierungsstelle fehlt im TLS-Vertrauen der App |
| „Der KeePass-Eintrag … gehört zu …, nicht zu …“ | Falscher Eintrag gewählt oder URL-Feld zeigt auf ein anderes System |
| „Der KeePass-Eintrag … nennt keine Adresse“ | URL-Feld des Eintrags ausfüllen |
| „Keine Berechtigung (HTTP 403)“ | Angemeldet, aber dem Benutzer des Schlüssels fehlt das Recht |

## Erweiterung: andere Token-Quelle

Die Anmeldung ist eine Strategie hinter dem Erweiterungspunkt `SupersetAuthentication` des SQL Lab
(`command-deck`, Paket `deck.sqllab.superset`):

- `BearerTokenAuthentication` setzt das Token, prüft die Verbindung und kümmert sich um CSRF-Token
  und Cookies.
- `BearerTokenSource` liefert das Token und erfährt, ob der Server es angenommen hat. Die App
  liefert es mit `KeePassApiKeys` aus KeePass.

Ein anderes Verfahren zur Token-Beschaffung (etwa ein Zugriffstoken eines Identitätsanbieters,
sobald der Superset-Server solche Token annimmt) ist eine weitere `BearerTokenSource` und ein
weiterer Eintrag in der Liste der Anmeldeverfahren; SQL Lab, Katalog und Ausführung bleiben
unverändert.
