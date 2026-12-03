# comic-controls

Unveränderte Kopie der Swing-/Java2D-Comic-Bibliothek `comic-controls` aus
[aresstack/enterprise-ai-client](https://github.com/aresstack/enterprise-ai-client). Die Desktop-App
(`space-harvester-app`, #103) übernimmt damit Farben, Formen, Schrift und Bedienelemente des Enterprise AI Client,
ohne dessen Oberfläche oder Fachlogik zu kopieren.

Der genaue Upstream-Commit steht in der ersten Zeile von [`UPSTREAM.sha256`](UPSTREAM.sha256); derzeit
`b929c6eb0d24af5de5f0c9d8709a331d04208198` (EAC #279: eigenes Tätigkeitssymbol auf der Aktivitätskarte, bleibt beim Schwingen im Feld); zuvor `14bf024` (EAC #278: schlichte Aktivitätskarte als Option, endlose Layoutschleife der Blase behoben); zuvor
`eae50fd61323c890cbb65671ec06981c4feaf1f1` (EAC #276: Titel der Aktivitätsblase auf skalierten Bildschirmen nie abschneiden; mit #274: Halten-zum-Beenden nach Ereigniszeiten, kein Tofu in Beschriftungen); zuvor
`6625fc9bf44927c24b4c6783855bbe0810ccb92e` (EAC #270: Token comic.onAccent für Schrift auf gefüllten Platten).

## Inhalt und Lizenz

- Das Upstream-Modul `comic-controls` vollständig (`src/main` und `src/test`), Pakete
  `com.aresstack.enterpriseai.ui.comic.*` unverändert. Es hängt nur vom JDK ab (Swing, Java2D), keine weiteren
  Bibliotheken, keine Projektabhängigkeiten.
- `LICENSE`: die Lizenz des Upstreams (MIT, AresStack), mitkopiert und mitgeprüft. Sie erlaubt die Weitergabe im
  App-JAR; der Lizenztext liegt dem Release bei.

## Unverändertheit

Wie bei `enterprise-ai-sources`: `verifyUpstreamCopy` hängt an `check` und vergleicht jede Datei unter `src/` und
`LICENSE` mit `UPSTREAM.sha256`; `./sync-from-upstream.sh verify` stellt den festgehaltenen Commit neu zusammen und
vergleicht per `diff -r`. Änderungen gehören in den Upstream und kommen per

```bash
comic-controls/sync-from-upstream.sh sync <commit|tag>
```

zurück. Nur `space-harvester-app` nutzt die Bibliothek; Core und Server kennen sie nicht.
