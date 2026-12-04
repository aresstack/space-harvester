package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

/**
 * Die Werkzeuge des Chats im Bereich E-Akte (Angelo 04.12.2026: „Die KI kann über ihre Werkzeuge nicht sehen, was die
 * Aktennummer ist, und auch nicht den Titel der einzelnen Knoten“). Bisher hatte sie nur die abgelesene Ansicht, in der
 * der Baum bloß eingerückte Zeilen ohne Art und ohne Bezug zum offenen Dokument ist, und die Fristen-Analyse. Jetzt
 * liest {@value #SELECTION} den gewählten Knoten mit Art, Namen wörtlich wie im Baum (mit Aktenzeichen), den Mappen
 * darüber und den Angaben des Servers; dasselbe steht vor der Ansicht ({@link #viewContext()}). Nur lesen.
 */
public final class EakteChatTools implements ChatToolset {

    public static final String SELECTION = "eakte_auswahl_lesen";

    static final String DESCRIPTION = "Liest, was in der E-Akte gewählt ist: Art (Mappe, Dokument, Anlage einer E-Mail), "
            + "Name wörtlich wie im Baum (Akten und Vorgänge mit Aktenzeichen), den Pfad der Mappen darüber von oben "
            + "nach unten mit ihren Namen, die Angaben des Servers (Typ, Größe, angelegt, geändert, Objektadresse, "
            + "Dateiname) und bei einer Mappe ihren Inhalt, so weit der Baum ihn kennt. Rufe es auf, bevor du Namen, "
            + "Aktenzeichen oder Nummern aus der E-Akte nennst oder übernimmst.";
    static final String SCHEMA = "{\"type\":\"object\",\"properties\":{"
            + "\"ab\":{\"type\":\"integer\",\"description\":\"Zeichen, ab dem die Angaben weitergehen\"}}}";
    /** Hat der Benutzer seit dem Senden eine andere E-Akte-Verbindung gewählt. */
    public static final String OTHER_CONNECTION = "Der Benutzer hat inzwischen eine andere E-Akte-Verbindung gewählt; "
            + "die Frage galt der vorigen. Er soll sie dort neu stellen.";
    static final String NOTHING = "In der E-Akte ist nichts gewählt (keine Verbindung oder keine Auswahl im Baum).";

    /** Liest den gewählten Knoten; läuft auf dem EDT. */
    @FunctionalInterface
    public interface Selection {

        /**
         * @param contents auch den Inhalt einer gewählten Mappe
         * @return die Angaben, leer ohne Auswahl
         */
        String read(boolean contents);
    }

    private final Selection selection;
    private final ChatToolset inner;

    /**
     * @param selection der gewählte Knoten im Baum der E-Akte
     * @param inner     die übrigen Werkzeuge des Bereichs (Fristen), {@code null} ohne
     */
    public EakteChatTools(Selection selection, ChatToolset inner) {
        this.selection = Objects.requireNonNull(selection, "selection");
        this.inner = inner;
    }

    /** Die Regeln für die Systemnachricht. */
    public static List<String> rules() {
        return List.of("Namen von Mappen (Akten, Vorgängen) und Dokumenten der E-Akte übernimmst du wörtlich, mit "
                        + "Aktenzeichen und ungekürzt, aus " + SELECTION + " oder der Ansicht. Erfinde nie Namen, "
                        + "Aktenzeichen oder Nummern; steht etwas dort nicht, sag das.",
                "Meint der Benutzer „die Akte“, „den Vorgang“ oder „dieses Dokument“, "
                        + "ist der gewählte Knoten bzw. eine der Mappen darüber gemeint; lies sie mit " + SELECTION
                        + ".");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        List<AiChat.Tool> tools = new ArrayList<>();
        tools.add(new AiChat.Tool(SELECTION, DESCRIPTION, SCHEMA));
        if (inner != null) {
            tools.addAll(inner.definitions());
        }
        return tools;
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        if (SELECTION.equals(call.name())) {
            return "Liest die Auswahl in der E-Akte";
        }
        return inner == null ? "Werkzeug" : inner.describe(call);
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (!SELECTION.equals(call.name())) {
            return inner == null ? "Unbekanntes Werkzeug." : inner.run(call);
        }
        String text = read(true);
        if (text.isBlank()) {
            return NOTHING;
        }
        return DeckChatTools.page("Auswahl in der E-Akte", text,
                Math.max(0, DeckChatTools.arguments(call).path("ab").asInt(0)));
    }

    /** Der gewählte Knoten ohne Mappeninhalt (der steht im Baum der Ansicht) vor der Ansicht. */
    @Override
    public String viewContext() {
        String inherited = inner == null ? "" : inner.viewContext();
        String chosen = read(false);
        return inherited.isEmpty() ? chosen : chosen.isEmpty() ? inherited : chosen + "\n\n" + inherited;
    }

    @Override
    public String viewIdentity() {
        return inner == null ? "" : inner.viewIdentity();
    }

    @Override
    public void modelSelected(String model) {
        if (inner != null) inner.modelSelected(model);
    }

    @Override
    public void documents(com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools writing) {
        if (inner != null) inner.documents(writing);
    }

    @Override
    public String unfinished() {
        return inner == null ? "" : inner.unfinished();
    }

    @Override
    public void cancel() {
        if (inner != null) inner.cancel();
    }

    @Override
    public void questionEnded() {
        if (inner != null) inner.questionEnded();
    }

    /** Liest auf dem EDT, gleich von welchem Faden. */
    private String read(boolean contents) {
        if (SwingUtilities.isEventDispatchThread()) {
            return safe(selection.read(contents));
        }
        AtomicReference<String> result = new AtomicReference<>("");
        try {
            SwingUtilities.invokeAndWait(() -> result.set(safe(selection.read(contents))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (java.lang.reflect.InvocationTargetException e) {
            return "";
        }
        return result.get();
    }

    private static String safe(String text) {
        return text == null ? "" : text.strip();
    }
}
