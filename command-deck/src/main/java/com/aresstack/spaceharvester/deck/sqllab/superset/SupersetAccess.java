package com.aresstack.spaceharvester.deck.sqllab.superset;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Was ein Zugang an den Superset-Server senden darf: eine feste Liste aus HTTP-Methode und Pfad. Alles, was nicht
 * auf der Liste steht, sendet {@link SupersetHttp} nicht. So bleibt das Lesen von Metadaten technisch vom Ausführen
 * getrennt, auch gegenüber Endpunkten, die SQL nur mittelbar ausführen (Diagrammdaten, Vorschauen, Schätzungen,
 * Exporte, SQL-Prüfung): Sie stehen auf keiner Liste.
 */
enum SupersetAccess {

    /** Der Zugang des Katalogs (und damit der KI-Werkzeuge): nur Metadaten lesen. */
    METADATA("Metadaten lesen",
            get("/api/v1/database/"),
            get("/api/v1/database/{id}/catalogs/"),
            get("/api/v1/database/{id}/schemas/"),
            get("/api/v1/database/{id}/tables/"),
            get("/api/v1/database/{id}/table_metadata/"),
            get("/api/v1/dataset/"),
            get("/api/v1/dataset/{id}")),

    /** Der Zugang des Executors: ausführen, Zustand lesen, Ergebnis holen, abbrechen. */
    EXECUTION("SQL ausführen",
            post("/api/v1/sqllab/execute/"),
            get("/api/v1/sqllab/results/"),
            get("/api/v1/query/{id}"),
            post("/api/v1/query/stop"));

    private static final String ID_PLACEHOLDER = "{id}";
    private static final String ID_PATTERN = "[0-9]+";

    private final String purpose;
    private final List<Rule> rules;

    SupersetAccess(String purpose, Rule... rules) {
        this.purpose = purpose;
        this.rules = List.of(rules);
    }

    /** Wofür der Zugang da ist, für die Meldung einer abgelehnten Anfrage. */
    String purpose() {
        return purpose;
    }

    /**
     * Ob dieser Zugang die Anfrage senden darf.
     *
     * @param method HTTP-Methode
     * @param path   Pfad unterhalb der Basisadresse des Servers, unverändert wie in der Anfrage
     */
    boolean allows(String method, String path) {
        String wanted = method == null ? "" : method.toUpperCase(Locale.ROOT);
        return path != null && rules.stream().anyMatch(rule -> rule.method.equals(wanted)
                && rule.path.matcher(path).matches());
    }

    private static Rule get(String template) {
        return new Rule("GET", pattern(template));
    }

    private static Rule post(String template) {
        return new Rule("POST", pattern(template));
    }

    /** Der Pfad wörtlich, {@code {id}} als Zahl; nichts sonst passt (kein {@code ..}, keine kodierten Zeichen). */
    private static Pattern pattern(String template) {
        String[] literals = template.split(Pattern.quote(ID_PLACEHOLDER), -1);
        return Pattern.compile(String.join(ID_PATTERN, Arrays.stream(literals).map(Pattern::quote).toList()));
    }

    private record Rule(String method, Pattern path) {
    }
}
