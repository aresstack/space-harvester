# Superset-OpenAPI-Spezifikation

`openapi.json` ist die unveränderte offizielle OpenAPI-Spezifikation von Apache Superset. Aus ihr erzeugt der Build
den Java-Client dieses Moduls (ADR 0051); der Build braucht dafür kein Netz.

| | |
|---|---|
| Quelle | <https://github.com/apache/superset/blob/master/docs/static/resources/openapi.json> |
| Stand | Zweig `master`, Commit `9613c8e06fdfef4e3d44775b3e4023749f695060` |
| Abgerufen | 03.12.2026 |
| SHA-256 | `1a53ae6cc056d000332a4ff1b765eef1131f10aab32d21d7cdb758c735b649ac` |
| Umfang | OpenAPI 3.0.2, 277 Pfade, 365 Operationen, 448 Schemata |
| Lizenz | Apache-2.0 (Apache Superset) |

Die Fassung des späteren Superset-Servers ist noch nicht bekannt. Die Datei ist deshalb so abgelegt, dass sie sich
ohne weitere Änderung tauschen lässt.

## Spezifikation tauschen

Dauerhaft:

1. Die Spezifikation der gewünschten Superset-Fassung holen. Jede Superset-Fassung trägt sie unter demselben Pfad
   (`docs/static/resources/openapi.json` im Tag der Fassung); ein laufender Server liefert seine eigene unter
   `/api/v1/_openapi`.
2. `openapi.json` ersetzen, nichts daran von Hand ändern.
3. Die Tabelle oben nachziehen (Stand, Datum, SHA-256 per `sha256sum openapi.json`, Umfang).
4. `./gradlew :superset-api-client:check :command-deck:test` laufen lassen. Die Tests des Moduls prüfen, dass jede
   Operation der neuen Spezifikation im Client steht; die Tests des Adapters zeigen, ob sich eine genutzte Operation
   geändert hat.

Nur ausprobieren, ohne das Repository zu ändern:

```
./gradlew :superset-api-client:check -PsupersetSpec=/pfad/zur/openapi.json
```

## Bekannte Eigenheiten dieser Spezifikation

- Drei Antwortschemata sind formal unvollständig (`type: array` ohne `items` bei `PUT /api/v1/dashboard/{pk}/filters`,
  `…/colors` und `…/chart_customizations`). Der Generator erzeugt den Client trotzdem; seine strenge Vorprüfung ist
  deshalb abgeschaltet (`--skip-validate-spec` in `build.gradle`).
- Die Spezifikation nennt keine `operationId`. Der Generator bildet die Methodennamen aus Pfad und HTTP-Methode,
  zum Beispiel `apiV1SqllabExecutePost`.
- `GET /api/v1/database/{pk}/table_metadata/` ist mit dem Antwortschema der Zusatzangaben beschrieben
  (`TableExtraMetadataResponseSchema`), der Server liefert dort aber die Tabellenstruktur
  (`TableMetadataResponseSchema`). Der Adapter liest die Antwort deshalb über die unbekannten Felder des Modells in
  das passende Modell um (`SupersetCatalog` in `command-deck`).
