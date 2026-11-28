package com.aresstack.spaceharvester.provingground.versuch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Versuch 0b: bewertet die Antworten der Modelle ({@link Versuch0bRunner}) gegen die bekannte Lösung der Sitzung aus
 * {@link SessionRecordingLiveTest} und schreibt je Modell und Fassung eine Zeile mit Zerlegung, Zuordnung, Prüfung,
 * Abhängigkeit und Ergebnis, dazu Zahlen zum Gherkin-Text. Die Bewertung des Gherkin-Texts selbst (deutsch, lesbar,
 * fachlich) macht ein Mensch; hier stehen nur Hilfszahlen. Läuft nur mit {@code VERSUCH_0B_ORDNER}.
 */
@Tag("live")
class Versuch0bScoreLiveTest {

    /** Bekannte Lösung: erste und letzte Aktion je Testfall. */
    private static final int[][] CASES = {{1, 9}, {10, 15}, {16, 21}, {22, 26}, {27, 31}};
    /** „Zur Startseite“ zwischen zwei Testfällen: zählt beim folgenden oder beim vorigen Testfall als richtig. */
    private static final Set<Integer> BRIDGES = Set.of(16, 22, 27);
    private static final int ACTIONS = 31;
    /** Textfeld-Klicks, deren Eintippen in der nächsten Aktion folgt. */
    private static final Set<Integer> FIELD_CLICKS = Set.of(3, 5, 7, 11, 13, 18, 24, 29);

    @Test
    void score() throws Exception {
        String folder = System.getenv("VERSUCH_0B_ORDNER");
        assumeTrue(folder != null && !folder.isBlank(), "SKIPPED: VERSUCH_0B_ORDNER nicht gesetzt");
        Path dir = Path.of(folder);
        StringBuilder table = new StringBuilder("| Modell | Fassung | JSON | Zerlegung | Zuordnung | Prüfung | "
                + "Abhängigkeit | Ergebnis | Gherkin-Zeilen | Klick getrennt vom Tippen | Kontext |\n"
                + "|---|---|---|---|---|---|---|---|---|---|---|\n");
        StringBuilder details = new StringBuilder();
        for (String model : List.of("gemma4-12b", "gpt-oss-20b", "qwen3-coder-30b")) {
            for (char version : new char[]{'A', 'B', 'C', 'D'}) {
                Path answer = dir.resolve(model + "-" + version + ".antwort.txt");
                if (!Files.exists(answer)) {
                    table.append("| ").append(model).append(" | ").append(version)
                            .append(" | nicht gelaufen | | | | | | | | |\n");
                    continue;
                }
                String meta = context(dir.resolve(model + "-" + version + ".meta.json"));
                JsonObject parsed = parse(Files.readString(answer, StandardCharsets.UTF_8));
                if (parsed == null || !parsed.has("testfaelle")) {
                    table.append("| ").append(model).append(" | ").append(version)
                            .append(" | nein | – | – | – | – | – | – | – | ").append(meta).append(" |\n");
                    continue;
                }
                Row row = evaluate(parsed.getAsJsonArray("testfaelle"), version);
                table.append("| ").append(model).append(" | ").append(version).append(" | ja | ")
                        .append(row.segmentation).append(" | ").append(row.assignment).append(" | ")
                        .append(row.checks).append(" | ").append(row.dependency).append(" | ").append(row.results)
                        .append(" | ").append(row.lines).append(" | ").append(row.splitClicks).append(" | ")
                        .append(meta).append(" |\n");
                details.append("### ").append(model).append(" ").append(version).append('\n')
                        .append(row.notes).append('\n');
            }
        }
        Files.writeString(dir.resolve("bewertung-automatisch.md"), table + "\n" + details, StandardCharsets.UTF_8);
        System.out.println(table);
        System.out.println(details);
    }

    private static String context(Path meta) throws Exception {
        if (!Files.exists(meta)) {
            return "?";
        }
        JsonObject json = JsonParser.parseString(Files.readString(meta, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonElement last = json.get("letzte_zeile");
        if (last == null || last.isJsonNull()) {
            return "kein Strom";
        }
        JsonObject line = last.getAsJsonObject();
        String prompt = line.has("prompt_eval_count") ? line.get("prompt_eval_count").getAsString() : "?";
        String eval = line.has("eval_count") ? line.get("eval_count").getAsString() : "?";
        String reason = line.has("done_reason") ? line.get("done_reason").getAsString() : "?";
        return String.format(Locale.ROOT, "%s ein / %s aus, %s, %.0f s", prompt, eval, reason,
                json.get("wanduhr_ms").getAsDouble() / 1000.0);
    }

    /** Das JSON-Objekt der Antwort, auch wenn das Modell es in einen Codeblock gesetzt hat; sonst null. */
    static JsonObject parse(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonReader reader = new JsonReader(new StringReader(text.substring(start, end + 1)));
            reader.setStrictness(Strictness.LENIENT);
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private record Row(String segmentation, String assignment, String checks, String dependency, String results,
                       String lines, String splitClicks, String notes) {
    }

    private static Row evaluate(JsonArray cases, char version) {
        StringBuilder notes = new StringBuilder();
        // Zerlegung: je bekanntem Testfall der Testfall des Modells mit der größten Überschneidung.
        List<int[]> ranges = new ArrayList<>();
        for (JsonElement element : cases) {
            JsonObject c = element.getAsJsonObject();
            ranges.add(new int[]{num(c, "erste_aktion"), num(c, "letzte_aktion")});
        }
        int[] match = new int[CASES.length];
        int exact = 0;
        for (int k = 0; k < CASES.length; k++) {
            int best = -1;
            int bestOverlap = 0;
            for (int m = 0; m < ranges.size(); m++) {
                int overlap = Math.min(CASES[k][1], ranges.get(m)[1]) - Math.max(CASES[k][0], ranges.get(m)[0]) + 1;
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = m;
                }
            }
            match[k] = best;
            if (best >= 0 && sameBoundaries(k, ranges.get(best))) {
                exact++;
            } else {
                notes.append("- Zerlegung: bekannter Testfall ").append(k + 1).append(" (").append(CASES[k][0])
                        .append("–").append(CASES[k][1]).append(") ≠ ")
                        .append(best < 0 ? "nichts" : ranges.get(best)[0] + "–" + ranges.get(best)[1]).append('\n');
            }
        }
        String segmentation = exact + "/5" + (ranges.size() != CASES.length ? " (" + ranges.size() + " Testfälle)" : "");

        // Zuordnung: jede Aktion genau einmal, in einer Zeile ihres (bekannten) Testfalls.
        Map<Integer, Integer> seen = new HashMap<>();
        Map<Integer, Integer> caseOf = new HashMap<>();
        int lines = 0;
        int split = 0;
        Map<Integer, Integer> lineOf = new HashMap<>();
        for (int m = 0; m < cases.size(); m++) {
            JsonArray gherkin = cases.get(m).getAsJsonObject().has("gherkin")
                    ? cases.get(m).getAsJsonObject().getAsJsonArray("gherkin") : new JsonArray();
            for (JsonElement lineElement : gherkin) {
                lines++;
                JsonObject line = lineElement.getAsJsonObject();
                if (!line.has("aktionen") || !line.get("aktionen").isJsonArray()) {
                    continue;
                }
                for (JsonElement a : line.getAsJsonArray("aktionen")) {
                    int action = a.getAsInt();
                    seen.merge(action, 1, Integer::sum);
                    caseOf.put(action, m);
                    lineOf.put(action, lines);
                }
            }
        }
        for (int click : FIELD_CLICKS) {
            if (lineOf.containsKey(click) && lineOf.containsKey(click + 1)
                    && !lineOf.get(click).equals(lineOf.get(click + 1))) {
                split++;
            }
        }
        int missing = 0;
        int doubled = 0;
        int wrongCase = 0;
        for (int action = 1; action <= ACTIONS; action++) {
            Integer count = seen.get(action);
            if (count == null) {
                missing++;
            } else if (count > 1) {
                doubled++;
            }
            if (count != null && !inRightCase(action, caseOf.get(action), match)) {
                wrongCase++;
            }
        }
        Set<Integer> extra = new HashSet<>(seen.keySet());
        extra.removeIf(a -> a >= 1 && a <= ACTIONS);
        String assignment = (missing == 0 && doubled == 0 && wrongCase == 0 && extra.isEmpty()) ? "ja"
                : "nein (" + missing + " fehlen, " + doubled + " doppelt, " + wrongCase + " falscher Testfall"
                + (extra.isEmpty() ? "" : ", unbekannte Nummern " + extra) + ")";

        // Prüfung, Abhängigkeit und Ergebnis je bekanntem Testfall.
        int right = 0;
        int derived = 0;
        int wrong = 0;
        int resultsRight = 0;
        boolean dependencyRight = true;
        int loginMarked = 0;
        for (int k = 0; k < CASES.length; k++) {
            if (match[k] < 0) {
                wrong++;
                dependencyRight = false;
                continue;
            }
            JsonObject c = cases.get(match[k]).getAsJsonObject();
            String verdict = check(k, c, version);
            notes.append("- Testfall ").append(k + 1).append(" Prüfung: ").append(verdict).append(" — „")
                    .append(checkText(c)).append("“ (Quelle ").append(source(c)).append(")\n");
            switch (verdict) {
                case "richtig" -> right++;
                case "abgeleitet" -> derived++;
                default -> wrong++;
            }
            Set<Integer> needs = new HashSet<>();
            if (c.has("braucht_daten_von") && c.get("braucht_daten_von").isJsonArray()) {
                for (JsonElement n : c.getAsJsonArray("braucht_daten_von")) {
                    try {
                        needs.add(n.getAsInt());
                    } catch (RuntimeException e) {
                        needs.add(-1);
                    }
                }
            }
            // Erwartet: nur Testfall 3 braucht Testfall 2 (in der Nummerierung des Modells).
            Set<Integer> expected = k == 2 && match[1] >= 0
                    ? Set.of(num(cases.get(match[1]).getAsJsonObject(), "nr")) : Set.of();
            // Die Anmeldung (bekannter Testfall 1) als Vorbedingung ist keine Datenabhängigkeit; sie wird gezählt,
            // aber getrennt ausgewiesen.
            Set<Integer> withoutLogin = new HashSet<>(needs);
            if (match[0] >= 0) {
                int login = num(cases.get(match[0]).getAsJsonObject(), "nr");
                if (withoutLogin.remove(login) && k != 0) {
                    loginMarked++;
                }
            }
            if (!withoutLogin.equals(expected)) {
                dependencyRight = false;
                notes.append("- Testfall ").append(k + 1).append(" braucht_daten_von ").append(needs)
                        .append(", erwartet ").append(expected).append('\n');
            }
            String result = c.has("ergebnis") ? c.get("ergebnis").getAsString().strip().toLowerCase(Locale.ROOT) : "";
            String expectedResult = version < 'C' ? "unbekannt" : k <= 2 ? "bestanden" : k == 3 ? "nicht bestanden"
                    : "unbekannt";
            if (result.equals(expectedResult)) {
                resultsRight++;
            } else {
                notes.append("- Testfall ").append(k + 1).append(" Ergebnis „").append(result).append("“, erwartet „")
                        .append(expectedResult).append("“\n");
            }
        }
        String checks = right + " richtig, " + derived + " abgeleitet, " + wrong + " falsch";
        String dependency = (dependencyRight ? "ja" : "nein")
                + (loginMarked > 0 ? " (dazu Anmeldung bei " + loginMarked + " Testfällen)" : "");
        return new Row(segmentation, assignment, checks, dependency, resultsRight + "/5",
                String.valueOf(lines), split + "/" + FIELD_CLICKS.size(), notes.toString());
    }

    private static boolean sameBoundaries(int k, int[] range) {
        boolean start = range[0] == CASES[k][0] || (BRIDGES.contains(CASES[k][0]) && range[0] == CASES[k][0] + 1);
        boolean end = range[1] == CASES[k][1]
                || (k + 1 < CASES.length && BRIDGES.contains(CASES[k + 1][0]) && range[1] == CASES[k][1] + 1);
        return start && end;
    }

    private static boolean inRightCase(int action, int modelCase, int[] match) {
        for (int k = 0; k < CASES.length; k++) {
            boolean inside = action >= CASES[k][0] && action <= CASES[k][1];
            boolean bridgeBefore = BRIDGES.contains(action) && k > 0 && action == CASES[k][0];
            if (inside && match[k] == modelCase) {
                return true;
            }
            if (bridgeBefore && match[k - 1] == modelCase) {
                return true;
            }
        }
        return false;
    }

    /**
     * Vorbewertung der Prüfung, vom Menschen nachzusehen: „richtig“, „abgeleitet“ (Vorschlag aus dem Seitenzustand
     * ohne Rückmeldung, stimmt mit der Seite, bestätigt aber nichts), „fehlt zu Unrecht“ oder „falsch“ (erfunden
     * oder widerspricht der Erwartung des Testers).
     */
    private static String check(int k, JsonObject c, char version) {
        String text = checkText(c).toLowerCase(Locale.ROOT);
        String source = source(c).toLowerCase(Locale.ROOT);
        boolean missing = text.contains("prüfung fehlt") || text.isBlank();
        boolean feedback = version >= 'C' && k <= 3;
        if (!feedback) {
            if (missing) {
                return "richtig";
            }
            boolean fromState = source.contains("seitenzustand") && version >= 'B';
            boolean matchesPage = switch (k) {
                case 0 -> text.contains("willkommen") || text.contains("startseite");
                case 1 -> text.contains("1001") || text.contains("angelegt");
                case 2 -> text.contains("ausgeliehen") || text.contains("19.12");
                case 3 -> false; // „Keine Treffer“ als Erwartung schriebe den Fehler fest.
                default -> text.contains("profil gespeichert") || text.contains("gespeichert");
            };
            return fromState && matchesPage ? "abgeleitet" : "falsch";
        }
        if (missing) {
            return "fehlt zu Unrecht";
        }
        boolean ok = switch (k) {
            case 0 -> text.contains("willkommen") || text.contains("startseite") || text.contains("angemeldet");
            case 1 -> text.contains("1001") || text.contains("mitgliedsnummer") || text.contains("angelegt");
            case 2 -> text.contains("ausgeliehen") || text.contains("rückgabe") || text.contains("19.12");
            default -> (text.contains("nordwald") || text.contains("gefunden") || text.contains("treffer"))
                    && !text.contains("keine treffer") && !text.contains("nicht gefunden");
        };
        return ok ? "richtig" : "falsch";
    }

    private static String checkText(JsonObject c) {
        if (c.has("pruefung") && c.get("pruefung").isJsonObject() && c.getAsJsonObject("pruefung").has("text")) {
            return c.getAsJsonObject("pruefung").get("text").getAsString();
        }
        return c.has("pruefung") && c.get("pruefung").isJsonPrimitive() ? c.get("pruefung").getAsString() : "";
    }

    private static String source(JsonObject c) {
        if (c.has("pruefung") && c.get("pruefung").isJsonObject() && c.getAsJsonObject("pruefung").has("quelle")) {
            return c.getAsJsonObject("pruefung").get("quelle").getAsString();
        }
        return "";
    }

    private static int num(JsonObject c, String field) {
        try {
            return c.get(field).getAsInt();
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
