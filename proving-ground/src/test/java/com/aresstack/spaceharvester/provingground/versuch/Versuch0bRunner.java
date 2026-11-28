package com.aresstack.spaceharvester.provingground.versuch;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Versuch 0b: schickt einen fertigen Anfragerumpf ({@link Versuch0bMaterialLiveTest}) gestreamt an
 * {@code POST /api/chat} eines Ollama-Servers, wie {@code OllamaChatAdapter} (HttpURLConnection, NDJSON zeilenweise),
 * und schreibt Antwort, Nachdenken und die letzte Zeile des Stroms (Zählung, Dauer, done_reason) in Dateien. Nur JDK,
 * damit es mit dem Quelltext-Starter von Java ({@code java Versuch0bRunner.java}) auf dem Rechner mit Ollama läuft.
 * Kein Produktcode, keine Grenzen für Länge oder Dauer.
 *
 * <p>Aufruf: {@code java Versuch0bRunner.java <ollama-basis> <anfrage.json> <ausgabe-präfix>}</p>
 */
public final class Versuch0bRunner {

    private Versuch0bRunner() {
    }

    public static void main(String[] args) throws Exception {
        String base = args[0];
        Path request = Path.of(args[1]);
        String prefix = args[2];
        long started = System.nanoTime();
        HttpURLConnection connection = (HttpURLConnection) URI.create(base + "/api/chat").toURL().openConnection();
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setConnectTimeout(0);
        connection.setReadTimeout(0);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(Files.readAllBytes(request));
        }
        int status = connection.getResponseCode();
        StringBuilder content = new StringBuilder();
        StringBuilder thinking = new StringBuilder();
        String last = "";
        long firstToken = -1;
        InputStream in = status < 400 ? connection.getInputStream() : connection.getErrorStream();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String delta = field(line, "content");
                String thought = field(line, "thinking");
                if (firstToken < 0 && ((delta != null && !delta.isEmpty()) || (thought != null && !thought.isEmpty()))) {
                    firstToken = System.nanoTime();
                }
                if (delta != null) {
                    content.append(delta);
                }
                if (thought != null) {
                    thinking.append(thought);
                }
                last = line;
            }
        }
        long ended = System.nanoTime();
        Files.writeString(Path.of(prefix + ".antwort.txt"), content.toString(), StandardCharsets.UTF_8);
        Files.writeString(Path.of(prefix + ".nachdenken.txt"), thinking.toString(), StandardCharsets.UTF_8);
        String meta = "{\"http_status\":" + status + ",\"wanduhr_ms\":" + (ended - started) / 1_000_000
                + ",\"erstes_token_ms\":" + (firstToken < 0 ? -1 : (firstToken - started) / 1_000_000)
                + ",\"letzte_zeile\":" + (last.isEmpty() ? "null" : last) + "}";
        Files.writeString(Path.of(prefix + ".meta.json"), meta, StandardCharsets.UTF_8);
        System.out.println("FERTIG " + prefix + " status=" + status + " ms=" + (ended - started) / 1_000_000
                + " zeichen=" + content.length());
    }

    /** Der Wert eines Zeichenkettenfelds in einer Zeile des Stroms; nur JDK, daher ein kleiner Leser für JSON-Text. */
    static String field(String json, String name) {
        String key = "\"" + name + "\":";
        int at = json.indexOf(key);
        if (at < 0) {
            return null;
        }
        int i = at + key.length();
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) {
            i++;
        }
        if (i >= json.length() || json.charAt(i) != '"') {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (i++; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\' && i + 1 < json.length()) {
                char e = json.charAt(++i);
                switch (e) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        out.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                    default -> out.append(e);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
