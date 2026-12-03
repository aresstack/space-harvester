# Anmeldung am Superset-Server (SQL Lab)

Das SQL Lab im Command Deck meldet sich am Superset-Server mit einem **Bearer-Token** an, nativ in
Java über den aus der OpenAPI-Spezifikation erzeugten Superset-Client. Es gibt keinen Browser, keine
Browserautomatisierung und kein Auslesen von HTML-Seiten. Das erste Verfahren ist der **persönliche
API-Schlüssel** von Apache Superset; woher ein Token kommt, ist austauschbar (siehe
[Erweiterung](#erweiterung-andere-token-quelle)).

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
