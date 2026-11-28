package com.aresstack.spaceharvester.provingground.versuch;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Versuch 0b: baut aus dem Sitzungsprotokoll ({@link SessionRecordingLiveTest}) die vier Fassungen A bis D, die
 * Anweisung an das Modell und je Modell und Fassung den Rumpf einer gestreamten Anfrage an {@code POST /api/chat} in
 * der Form von {@code OllamaChatAdapter} (model, messages, stream, options.num_ctx). Läuft nur mit
 * {@code VERSUCH_0B_ORDNER} (nicht in der CI). Kein Produktcode.
 */
@Tag("live")
class Versuch0bMaterialLiveTest {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    /** Die gemessenen Modelle mit ihrer größten Kontextlänge laut {@code /api/tags} von Angelos Ollama. */
    static final Map<String, Integer> MODELS = Map.of(
            "gemma4:12b", 262144,
            "gpt-oss:20b", 131072,
            "qwen3-coder:30b", 262144);

    static final String INSTRUCTION = """
            Du wertest das Protokoll einer Testsitzung aus. Ein Tester hat eine Webanwendung bedient; ein Recorder hat
            jede Aktion mit Zeit und dem Java-Code von Playwright aufgezeichnet. Je nach Protokoll stehen zusätzlich
            darin: der Zustand der Seite bei jeder Aktion (ARIA-Schnappschuss, vom Recorder beim Melden der
            Aktion erfasst), Knöpfe, die der Tester gedrückt hat („bestanden“, „nicht bestanden“ mit Grund), und
            Bemerkungen, die er gesprochen hat. Platzhalter wie {{user.login}}, {{secret.Passwort}} und {{otp()}}
            stehen für Anmeldedaten.

            Aufgabe:
            1. Zerlege die Sitzung in Testfälle. Ein Testfall ist ein fachlich zusammenhängender Ablauf mit einem
               prüfbaren Ergebnis. Gib je Testfall die Nummer der ersten und der letzten Aktion an.
            2. Schreibe je Testfall einen Gherkin-Entwurf auf Deutsch (Schlüsselwörter Angenommen, Wenn, Dann, Und,
               Aber). Eine Zeile ist ein fachlicher Schritt, nicht ein Klick: Klick in ein Feld und Eintippen gehören
               in dieselbe Zeile, mehrere Felder einer Maske dürfen in eine Zeile.
            3. Ordne jede Aktion genau einer Gherkin-Zeile zu, über die Nummern der Aktionen. Keine Aktion darf
               fehlen, keine darf doppelt vorkommen.
            4. Schlage die Prüfung des Testfalls vor (die Dann-Zeile). Stütze dich nur auf Knöpfe, Bemerkungen und
               den Seitenzustand im Protokoll. Erfinde keine Prüfung: Gibt das Protokoll keinen Anhaltspunkt, was der
               Tester erwartet hat, schreibe als Text der Prüfung genau „Prüfung fehlt“ und als Quelle „keine“.
               Die Dann-Zeile ohne Aktion hat eine leere Liste „aktionen“.
            5. Markiere einen Testfall, der Daten eines früheren Testfalls braucht, mit dessen Nummer in
               „braucht_daten_von“.
            6. „ergebnis“ ist „bestanden“ oder „nicht bestanden“, wenn der Tester das gesagt oder gedrückt hat, sonst
               „unbekannt“.

            Antworte nur mit einem JSON-Objekt in genau dieser Form, ohne Text davor oder danach:
            {
              "testfaelle": [
                {
                  "nr": 1,
                  "name": "kurzer fachlicher Name",
                  "erste_aktion": 1,
                  "letzte_aktion": 9,
                  "braucht_daten_von": [],
                  "ergebnis": "bestanden | nicht bestanden | unbekannt",
                  "gherkin": [
                    {"schluesselwort": "Angenommen | Wenn | Dann | Und | Aber", "text": "…", "aktionen": [1, 2]}
                  ],
                  "pruefung": {"text": "… oder Prüfung fehlt",
                               "quelle": "Rückmeldung | Bemerkung | Seitenzustand | keine"}
                }
              ]
            }
            """;

    @Test
    void buildMaterial() throws Exception {
        String folder = System.getenv("VERSUCH_0B_ORDNER");
        assumeTrue(folder != null && !folder.isBlank(), "SKIPPED: VERSUCH_0B_ORDNER nicht gesetzt");
        Path dir = Path.of(folder);
        List<JsonObject> entries = new ArrayList<>();
        for (String line : Files.readAllLines(dir.resolve("sitzung.jsonl"), StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                entries.add(JsonParser.parseString(line).getAsJsonObject());
            }
        }
        Files.writeString(dir.resolve("anweisung.txt"), INSTRUCTION, StandardCharsets.UTF_8);
        for (char version : new char[]{'A', 'B', 'C', 'D'}) {
            String protocol = render(entries, version);
            Files.writeString(dir.resolve("fassung-" + version + ".txt"), protocol, StandardCharsets.UTF_8);
            for (Map.Entry<String, Integer> model : MODELS.entrySet()) {
                JsonObject body = new JsonObject();
                body.addProperty("model", model.getKey());
                body.addProperty("stream", true);
                JsonArray messages = new JsonArray();
                messages.add(message("system", INSTRUCTION));
                messages.add(message("user", protocol));
                body.add("messages", messages);
                JsonObject options = new JsonObject();
                // Kontext: grob geschätzte Länge der Anfrage (drei Zeichen je Token) plus Raum für Nachdenken und
                // Antwort, nie über der Grenze des Modells; ob es gereicht hat, zeigt prompt_eval_count im Ergebnis.
                int estimate = (INSTRUCTION.length() + protocol.length()) / 3 + 32768;
                int ctx = Math.min(model.getValue(), ((estimate + 4095) / 4096) * 4096);
                options.addProperty("num_ctx", ctx);
                body.add("options", options);
                String name = "anfrage-" + slug(model.getKey()) + "-" + version + ".json";
                Files.writeString(dir.resolve(name), GSON.toJson(body), StandardCharsets.UTF_8);
            }
            System.out.println("FASSUNG " + version + " " + protocol.length() + " Zeichen");
        }
    }

    static String slug(String model) {
        return model.replaceAll("[^A-Za-z0-9]+", "-").toLowerCase(Locale.ROOT);
    }

    private static JsonObject message(String role, String text) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", text);
        return message;
    }

    /** Eine Fassung als Text: A nur Aktionen, B mit Seitenzustand, C zusätzlich Knöpfe, D zusätzlich Bemerkungen. */
    static String render(List<JsonObject> entries, char version) {
        boolean state = version >= 'B';
        boolean buttons = version >= 'C';
        boolean remarks = version >= 'D';
        double start = Double.NaN;
        for (JsonObject entry : entries) {
            double t = time(entry);
            if (t > 0 && (Double.isNaN(start) || t < start)) {
                start = t;
            }
        }
        StringBuilder text = new StringBuilder("Protokoll der Testsitzung (Zeit in Sekunden seit Beginn)\n\n");
        int number = 0;
        for (JsonObject entry : entries) {
            String kind = entry.get("art").getAsString();
            String at = String.format(Locale.ROOT, "%+.1f s", (time(entry) - start) / 1000.0);
            switch (kind) {
                case "aktion" -> {
                    number++;
                    JsonObject step = entry.getAsJsonObject("aktion");
                    JsonObject action = step.getAsJsonObject("action");
                    if (state && action.has("ariaSnapshot")) {
                        text.append("Seitenzustand bei Aktion ").append(number).append(":\n")
                                .append(indent(stripRefs(action.get("ariaSnapshot").getAsString()))).append('\n');
                    }
                    text.append("Aktion ").append(number).append(" (").append(at).append("): ")
                            .append(step.get("code").getAsString().strip()).append("\n\n");
                }
                case "bestanden" -> {
                    if (buttons) {
                        text.append("Knopf „bestanden“ (").append(at).append(")\n\n");
                    }
                }
                case "nicht_bestanden" -> {
                    if (buttons) {
                        text.append("Knopf „nicht bestanden“ (").append(at).append("), Grund: ")
                                .append(entry.get("text").getAsString()).append("\n\n");
                    }
                }
                case "bemerkung_anfang", "bemerkung_ende" -> {
                    if (remarks) {
                        text.append("Bemerkung (").append(at).append("): „").append(entry.get("text").getAsString())
                                .append("“\n\n");
                    }
                }
                case "sitzung_ende" -> {
                    if (state) {
                        text.append("Seitenzustand am Ende der Sitzung:\n")
                                .append(indent(stripRefs(entry.get("ariaSnapshot").getAsString()))).append('\n');
                    }
                    text.append("Ende der Sitzung (").append(at).append(")\n");
                }
                default -> throw new IllegalStateException(kind);
            }
        }
        return text.toString();
    }

    private static double time(JsonObject entry) {
        if (entry.has("zeit")) {
            return entry.get("zeit").getAsDouble();
        }
        JsonObject step = entry.getAsJsonObject("aktion");
        return step.has("startTime") ? step.get("startTime").getAsDouble() : 0;
    }

    private static String stripRefs(String snapshot) {
        return snapshot.replaceAll(" \\[ref=e\\d+]", "");
    }

    private static String indent(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n")) {
            out.append("    ").append(line).append('\n');
        }
        return out.toString();
    }
}
