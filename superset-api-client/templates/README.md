# Vorlagen des OpenAPI Generators

Der Client entsteht mit den Vorlagen, die der OpenAPI Generator mitbringt (Generator `java`, Bibliothek `native`).
Dieses Verzeichnis ersetzt genau eine davon: `libraries/native/api.mustache`. Die Datei ist die Vorlage aus
OpenAPI Generator 7.28.0 (`Java/libraries/native/api.mustache`, Apache-2.0) mit zwei Abweichungen. Beide sind in der
Datei mit `Abweichung 1` und `Abweichung 2` markiert.

1. **Formular-Rümpfe ohne Apache HttpClient.** Das Original importiert für Formular- und Multipart-Rümpfe
   `org.apache.http.*` (httpmime und damit Apache HttpClient 4.5). Der Space Harvester nutzt Apache HttpClient nicht.
   Die Vorlage importiert stattdessen die gleichnamigen Klassen aus
   `com.aresstack.spaceharvester.superset.form` (handgeschrieben, nur JDK). Der Rest des Formular-Codes ist
   unverändert.
2. **Objekt-Parameter als JSON.** Superset beschreibt den Abfrageparameter `q` als Objekt mit
   `content: application/json`. Das Original schreibt dafür `toString()` des Modells in die URL, womit der Server
   nichts anfangen kann. Die Vorlage schreibt das Objekt als JSON. Betroffen sind alle Operationen mit `q`
   (Listen, Schemata, Tabellen, Ergebnisse).

## Generator aktualisieren

1. Fassung in `gradle/libs.versions.toml` (`openapiGenerator`) anheben.
2. Die neue Originalvorlage aus dem Generator-JAR holen
   (`unzip -p openapi-generator-cli-<fassung>.jar Java/libraries/native/api.mustache`) und die zwei Abweichungen
   wieder eintragen.
3. `./gradlew :superset-api-client:check :command-deck:test`. Die Tests des Moduls schlagen fehl, wenn der erzeugte
   Code wieder `org.apache.http` nennt oder `q` nicht als JSON sendet.
