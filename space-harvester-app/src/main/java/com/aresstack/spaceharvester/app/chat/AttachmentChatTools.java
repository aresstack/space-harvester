package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.deck.DocumentPreviewStore;
import com.aresstack.spaceharvester.deck.editor.DocumentException;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/**
 * Dateianhänge des Chats als Referenz (Angelo 30.11.2026, wie der Anhang-Workaround des EAC mit
 * {@code read_attachment}/{@code search_attachment}): In der Frage steht nur der Name, der Inhalt geht nie von selbst
 * ans Modell. Das Modell liest die Datei vollständig mit {@value #READ} (abschnittsweise über {@code ab}) oder sucht
 * darin mit {@value #SEARCH}. Gelesen wird wie in der Dokumentvorschau: Dokumente (PDF, Word, Excel, PowerPoint,
 * OpenDocument, Mail) über den Tika-Adapter des Core, Textdateien als Text, Bilder über das Vision-Modell. Die
 * Werkzeuge gelten in jedem Modus, auch ohne „Schreiben“: Lesen braucht keine Schreibumgebung.
 */
public final class AttachmentChatTools {

    public static final String READ = "anhang_lesen";
    public static final String SEARCH = "anhang_durchsuchen";
    /** So steht ein Anhang in der Frage, in der Sprechblase und im Verlauf. */
    public static final String MARK = "(Anhang: ";

    static final int MAX_HITS = 20;
    static final int MAX_HIT_CHARS = 600;
    static final String UNREADABLE = "(nicht als Text lesbar)";

    private final Map<String, Path> files = new LinkedHashMap<>();
    private final Function<Path, String> images;
    /** Schon gelesene Anhänge dieser Frage, damit Weiterlesen nicht neu extrahiert. */
    private final Map<Path, String> texts = new ConcurrentHashMap<>();

    /**
     * @param attached alle Anhänge des Chats (frühere Fragen und die aktuelle), in der Reihenfolge des Anhängens
     * @param images liest ein Bild als Text (Vision-Modell); {@code null} ohne Vision-Modell
     */
    public AttachmentChatTools(List<Path> attached, Function<Path, String> images) {
        labels(attached).forEach((file, label) -> files.put(label, file));
        this.images = images;
    }

    /**
     * Die Bezeichnung jedes Anhangs in der Reihenfolge des Anhängens: der Dateiname, bei verschiedenen Dateien gleichen
     * Namens ab der zweiten „Name (2)“, „Name (3)“ …; dieselbe Datei behält ihre Bezeichnung.
     */
    public static Map<Path, String> labels(List<Path> attached) {
        Map<Path, String> labels = new LinkedHashMap<>();
        Map<String, Integer> seen = new java.util.HashMap<>();
        for (Path file : attached) {
            if (labels.containsKey(file)) {
                continue;
            }
            int count = seen.merge(name(file).toLowerCase(Locale.ROOT), 1, Integer::sum);
            labels.put(file, count == 1 ? name(file) : name(file) + " (" + count + ")");
        }
        return labels;
    }

    /** Ob der Chat Anhänge hat. */
    public boolean isEmpty() {
        return files.isEmpty();
    }

    /** Die Frage samt den Zeilen ihrer Anhänge (Bezeichnung, kein Inhalt). */
    public static String withMarks(String question, List<Path> attached) {
        return withMarks(question, attached, List.of());
    }

    /**
     * Wie oben; {@code earlier} sind die Anhänge früherer Fragen des Chats, damit gleichnamige Dateien dieselbe
     * Bezeichnung tragen wie später in {@link #rules()} und beim Lesen.
     */
    public static String withMarks(String question, List<Path> attached, List<Path> earlier) {
        if (attached.isEmpty()) {
            return question;
        }
        List<Path> all = new ArrayList<>(earlier);
        all.addAll(attached);
        Map<Path, String> labels = labels(all);
        StringBuilder b = new StringBuilder(question).append('\n');
        for (Path file : attached) {
            b.append('\n').append(MARK).append(labels.get(file)).append(')');
        }
        return b.toString();
    }

    /** Die Regeln für die Systemnachricht: welche Dateien es gibt und womit das Modell sie liest. */
    public String rules() {
        StringBuilder b = new StringBuilder("Der Benutzer hat diesem Chat Dateien angehängt. Ihr Inhalt steht NICHT im "
                + "Text der Fragen; dort steht nur \"" + MARK + "Name)\". Lies eine Datei vollständig mit " + READ
                + " (lange Dateien abschnittsweise, weiter mit ab) oder suche darin mit " + SEARCH
                + ". Das geht immer, auch bei Excel, PDF und Word, und braucht weder den Schalter „Schreiben“ "
                + "noch etwas anderes vom Benutzer; bitte ihn nie, Inhalte einzufügen, sondern lies selbst. "
                + "Angehängte Dateien:");
        for (String name : files.keySet()) {
            b.append("\n- ").append(name);
        }
        return b.toString();
    }

    /** Die Werkzeuge {@code base} samt den Anhang-Werkzeugen; ohne Anhänge unverändert {@code base}. */
    public ChatToolset attach(ChatToolset base) {
        if (isEmpty()) {
            return base;
        }
        AttachmentChatTools tools = this;
        return new ChatToolset() {
            @Override
            public List<AiChat.Tool> definitions() {
                List<AiChat.Tool> all = new ArrayList<>(base.definitions());
                all.addAll(tools.definitions());
                return all;
            }

            @Override
            public String run(AiChat.ToolCall call) {
                return tools.handles(call.name()) ? tools.run(call) : base.run(call);
            }

            @Override
            public String describe(AiChat.ToolCall call) {
                return tools.handles(call.name()) ? tools.describe(call) : base.describe(call);
            }

            @Override
            public String viewContext() {
                return base.viewContext();
            }

            @Override
            public String viewIdentity() {
                return base.viewIdentity();
            }

            @Override
            public void modelSelected(String model) {
                base.modelSelected(model);
            }

            @Override
            public void cancel() {
                base.cancel();
            }

            @Override
            public void questionEnded() {
                base.questionEnded();
            }
        };
    }

    boolean handles(String tool) {
        return READ.equals(tool) || SEARCH.equals(tool);
    }

    List<AiChat.Tool> definitions() {
        return List.of(
                new AiChat.Tool(READ, "Liest den vollständigen Text einer vom Benutzer angehängten Datei (PDF, "
                        + "Word, Excel, PowerPoint, OpenDocument, Mail, Text; Bilder über das Vision-Modell); "
                        + DeckChatTools.PIECE, "{\"type\":\"object\",\"properties\":{"
                        + "\"anhang\":{\"type\":\"string\",\"description\":\"Dateiname des Anhangs, wie in der "
                        + "Systemnachricht genannt\"},"
                        + "\"ab\":{\"type\":\"integer\",\"description\":\"ab diesem Zeichen, Vorgabe 0\"}},"
                        + "\"required\":[\"anhang\"]}"),
                new AiChat.Tool(SEARCH, "Sucht einen Begriff in den angehängten Dateien und liefert die passenden "
                        + "Absätze mit Nummer; für gezielte Fragen zu großen Dateien.",
                        "{\"type\":\"object\",\"properties\":{"
                                + "\"suchbegriff\":{\"type\":\"string\",\"description\":\"Begriff oder Wortfolge\"},"
                                + "\"anhang\":{\"type\":\"string\",\"description\":\"Dateiname; ohne Angabe alle "
                                + "Anhänge\"}},"
                                + "\"required\":[\"suchbegriff\"]}"));
    }

    String describe(AiChat.ToolCall call) {
        String file = DeckChatTools.arguments(call).path("anhang").asString("").strip();
        return switch (call.name()) {
            case READ -> "Liest den Anhang" + (file.isEmpty() ? "" : " " + file);
            case SEARCH -> "Durchsucht " + (file.isEmpty() ? "die Anhänge" : "den Anhang " + file);
            default -> "Werkzeug";
        };
    }

    String run(AiChat.ToolCall call) {
        JsonNode arguments = DeckChatTools.arguments(call);
        String wanted = arguments.path("anhang").asString("").strip();
        return switch (call.name()) {
            case READ -> read(wanted, arguments.path("ab").asInt(0));
            case SEARCH -> search(arguments.path("suchbegriff").asString("").strip(), wanted);
            default -> "Unbekanntes Werkzeug.";
        };
    }

    private String read(String wanted, int from) {
        Path file = find(wanted);
        if (file == null) {
            return unknown(wanted);
        }
        String text = text(file);
        if (text.isBlank()) {
            return label(file) + ": kein Text (leer oder nur Bilder).";
        }
        return DeckChatTools.page(label(file), text, from);
    }

    private String search(String query, String wanted) {
        if (query.isEmpty()) {
            return "Abgelehnt: suchbegriff fehlt.";
        }
        List<Path> searched = new ArrayList<>();
        if (wanted.isEmpty()) {
            searched.addAll(files.values());
        } else {
            Path file = find(wanted);
            if (file == null) {
                return unknown(wanted);
            }
            searched.add(file);
        }
        String needle = query.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int hits = 0;
        for (Path file : searched) {
            String[] paragraphs = text(file).split("\\n\\s*\\n|\\r?\\n");
            for (int i = 0; i < paragraphs.length && hits < MAX_HITS; i++) {
                String paragraph = paragraphs[i].strip();
                int at = paragraph.toLowerCase(Locale.ROOT).indexOf(needle);
                if (at < 0) {
                    continue;
                }
                hits++;
                out.append(label(file)).append(", Absatz ").append(i + 1).append(": ")
                        .append(excerpt(paragraph, at)).append("\n\n");
            }
        }
        if (hits == 0) {
            return "Keine Treffer für \"" + query + "\".";
        }
        return fitted(hits + (hits >= MAX_HITS ? "+" : "") + " Treffer für \"" + query + "\":\n\n"
                + out.toString().strip());
    }

    /** Nur so viel, wie in die Anfrage passt ({@link ChatRoom}); ohne Platz die feste Meldung. */
    private static String fitted(String text) {
        int room = ChatRoom.chars();
        if (room == 0) {
            return ChatRoom.FULL;
        }
        int end = com.aresstack.spaceharvester.app.runtime.ModelBudget.fit(text, 0, room);
        return end >= text.length() ? text : text.substring(0, end) + "\n… gekürzt, Suche genauer fassen";
    }

    private Path find(String wanted) {
        if (wanted.isEmpty()) {
            return files.size() == 1 ? files.values().iterator().next() : null;
        }
        Path exact = files.get(wanted);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Path> entry : files.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(wanted) || entry.getValue().toString().equals(wanted)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private String unknown(String wanted) {
        return "Unbekannter Anhang \"" + wanted + "\"; vorhanden: " + String.join(", ", files.keySet());
    }

    /** Der ganze Text eines Anhangs, einmal je Frage gelesen. */
    String text(Path file) {
        return texts.computeIfAbsent(file, this::extract);
    }

    private String extract(Path file) {
        // Ein Element aus einem Baum des Command Deck (Angelo 03.12.2026): Text wie in der Textansicht seines Bereichs,
        // auch bei Bildern und Dokumenten; erkennen soll die Textansicht, kein eigener Schritt hier.
        java.util.Optional<VirtualAttachments.Item> virtual = VirtualAttachments.item(file);
        if (virtual.isPresent()) {
            return VirtualAttachments.read(virtual.get());
        }
        String name = name(file);
        try {
            if (AttachmentImages.isImage(name)) {
                return images == null ? "(Bild: Kein Vision-Modell eingestellt – Einstellungen › KI-Dienst › Modelle "
                        + "› „Vision-Modell“)" : images.apply(file);
            }
            if (DocumentPreviewStore.isDocument(name)) {
                return new DocumentPreviewStore().load(file.toString()).text();
            }
            return readText(file);
        } catch (IOException | DocumentException | RuntimeException unreadable) {
            return UNREADABLE;
        }
    }

    /** Textdateien als UTF-8, sonst als Windows-1252 (alte Exporte); Binäres gilt als nicht lesbar. */
    static String readText(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        for (byte b : bytes) {
            if (b == 0) {
                return UNREADABLE;
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notUtf8) {
            return new String(bytes, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    private String label(Path file) {
        for (Map.Entry<String, Path> entry : files.entrySet()) {
            if (entry.getValue().equals(file)) {
                return entry.getKey();
            }
        }
        return name(file);
    }

    static String name(Path file) {
        Path name = file.getFileName();
        return name == null ? file.toString() : name.toString();
    }

    private static String excerpt(String paragraph, int at) {
        if (paragraph.length() <= MAX_HIT_CHARS) {
            return paragraph;
        }
        int start = Math.max(0, at - MAX_HIT_CHARS / 3);
        int end = Math.min(paragraph.length(), start + MAX_HIT_CHARS);
        return (start > 0 ? "…" : "") + paragraph.substring(start, end) + (end < paragraph.length() ? "…" : "");
    }
}
