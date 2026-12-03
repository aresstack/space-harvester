package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;

import java.util.List;

/**
 * Die Tokenschätzung eines Turns, am KI-Dienst nachgemessen (Angelo 03.12.2026: HTTP 400, „Der Prompt umfasst 156761
 * Tokens“ bei 128000 Kontextlänge, nach vielen Werkzeugrunden über einer HAR-Datei). {@link ModelBudget#tokens} schätzt
 * nach Zeichen; für JSON, HAR-Dateien, Kennungen oder Base64 zählt ein echter Tokenizer deutlich mehr. Meldet der Dienst
 * die echte Zahl ({@code usage.prompt_tokens} nach einer Antwort oder die Zahl in seiner Ablehnung), rechnet der Turn
 * ab da mit ihr: Was schon gemessen ist, zählt mit dem gemessenen Wert, alles Neue mit dem höchsten bisher gemessenen
 * Verhältnis von echten zu geschätzten Tokens, nie unter 1 (die Schätzung bleibt die Untergrenze). Gilt je Turn, denn
 * das Verhältnis hängt vom Inhalt ab.
 */
final class TokenGauge {

    /** Die zuletzt gemessene Anfrage; {@code null}, solange nichts gemessen ist. */
    private List<AiChat.Message> measured;
    private long measuredEstimate;
    private long measuredTokens;
    /** Echte je geschätzte Token, höchster gemessener Wert, mindestens 1. */
    private double ratio = 1;

    /** Der Dienst meldet {@code tokens} echte Tokens für die Anfrage aus {@code messages} und {@code tools}. */
    synchronized void measured(List<AiChat.Message> messages, List<AiChat.Tool> tools, long tokens) {
        long estimate = ChatRoom.estimate(messages, tools);
        if (estimate <= 0 || tokens <= 0) {
            return;
        }
        if (measured != null && extendsMeasured(messages) && estimate > measuredEstimate
                && tokens > measuredTokens) {
            // Was seit der letzten Messung dazukam (meist Werkzeugergebnisse), hat sein eigenes Verhältnis.
            ratio = Math.max(ratio, (double) (tokens - measuredTokens) / (estimate - measuredEstimate));
        }
        ratio = Math.max(ratio, (double) tokens / estimate);
        measured = List.copyOf(messages);
        measuredEstimate = estimate;
        measuredTokens = tokens;
    }

    /**
     * Die Tokens der Anfrage aus {@code messages} und {@code tools}: Verlängert sie die gemessene Anfrage, deren echte
     * Zahl und das Neue mit dem gemessenen Verhältnis; sonst die ganze Schätzung mit diesem Verhältnis.
     */
    synchronized long tokens(List<AiChat.Message> messages, List<AiChat.Tool> tools) {
        long estimate = ChatRoom.estimate(messages, tools);
        if (measured != null && estimate >= measuredEstimate && extendsMeasured(messages)) {
            return measuredTokens + up(ratio * (estimate - measuredEstimate));
        }
        return up(ratio * estimate);
    }

    /** Echte je geschätzte Token, mindestens 1. */
    synchronized double ratio() {
        return ratio;
    }

    private boolean extendsMeasured(List<AiChat.Message> messages) {
        if (messages.size() < measured.size()) {
            return false;
        }
        for (int i = 0; i < measured.size(); i++) {
            if (!measured.get(i).equals(messages.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static long up(double tokens) {
        return (long) Math.ceil(tokens);
    }
}
