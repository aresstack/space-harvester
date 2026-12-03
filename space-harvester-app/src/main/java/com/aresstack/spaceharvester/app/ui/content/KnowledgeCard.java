package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel;
import com.aresstack.enterpriseai.ui.comic.bubble.AnimatedThoughtBubblePanel;
import com.aresstack.spaceharvester.app.ui.Texts;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Die gelbe Gedankenblase einer Antwort, wie die Recherchekarte {@code ChatResearchCard} im Enterprise AI Client
 * (Angelo 24.11.2026): Sie erscheint sofort mit dem Senden, zeigt das Wissen der Frage (Bereich oder interne Suche),
 * die Schritte und einen Balken über die Arbeitsschritte (die Quellen stehen nur als blaue Links darunter, Angelo
 * 24.11.2026), und platzt, sobald die Antwort schreibt. Vorher
 * steht keine vorläufige Antwortblase und keine Zeile über dem Eingabefeld. Bereichssuche und interne Suche zeigen sie
 * gleich; ohne Wissen heißt sie „Werkzeugaufrufe“. Seit Angelo 30.11.2026 gehört sie nur den Werkzeugaufrufen: Sie
 * erscheint mit dem ersten Schritt; die Arbeitsanzeige davor und die Gedanken zeigt {@link ThoughtLine}. Nur auf dem EDT.
 */
final class KnowledgeCard {

    /** Wie im EAC, wenn die Frage Wissen aus dem Bestand bekommt (Bereich oder interne Suche). */
    static final String KNOWLEDGE_TITLE = "Internes Wissen durchsuchen";
    /** Ohne Wissen aus dem Bestand: nur Werkzeugaufrufe (etwa der Perspektive). */
    static final String TITLE = "Werkzeugaufrufe";
    /** So viele erledigte Schritte stehen höchstens in der Blase; ältere fallen heraus, die Bilanz zählt alle. */
    static final int SHOWN_STEPS = 8;

    private final String title;
    private final BiFunction<String, String, AgentActivityBubblePanel> open;
    private AgentActivityBubblePanel bubble;
    private String knowledge = "";
    private final Deque<String> steps = new ArrayDeque<>();
    private int stepsDone;
    private String current;
    private int released;
    private List<String> sources = List.of();
    private int done;
    private int total;
    /** Die laufende Suche in den Wissensquellen: fertige von allen Suchanfragen; 0 von 0 ohne laufende Suche. */
    private int searchDone;
    private int searchTotal;
    private boolean finished;

    /**
     * @param withKnowledge ob die Frage Wissen aus dem Bestand bekommt
     * @param open          legt die Blase mit Titel und Text im Verlauf an
     */
    KnowledgeCard(boolean withKnowledge, BiFunction<String, String, AgentActivityBubblePanel> open) {
        this.title = withKnowledge ? KNOWLEDGE_TITLE : TITLE;
        // Keine festen Sätze wie „Überlegt …“ (Angelo 30.11.2026): Die Blase zeigt nur, was tatsächlich läuft.
        this.current = "";
        this.open = open;
    }

    String title() {
        return title;
    }

    /** Die Wissenszeile („Wissen: Space … · 2515 Seiten · 1 davon nicht geladen“), oben in der Blase. */
    void knowledge(String line) {
        knowledge = line == null ? "" : line.strip();
        update();
    }

    /** Zeigt die Blase; einmal. */
    void open() {
        if (bubble == null && !finished) {
            bubble = open.apply(title, body());
        }
    }

    /** Nichts läuft gerade (das Modell arbeitet an der nächsten Runde): keine Zeile statt eines festen Satzes. */
    void idle() {
        current = "";
        update();
    }

    /**
     * Was gerade läuft. Die gelbe Blase gehört nur den Werkzeugaufrufen (Angelo 30.11.2026): Sie erscheint mit dem
     * ersten Schritt, nicht schon beim Senden.
     */
    void step(String what) {
        if (what != null && !what.isBlank()) {
            current = what.strip();
            if (bubble == null) {
                open();
            }
            update();
        }
    }

    /** Ein Schritt ist fertig: er wandert in die Liste. */
    void stepDone(String what) {
        if (what == null || what.isBlank()) {
            return;
        }
        stepsDone++;
        steps.addLast(what.strip());
        while (steps.size() > SHOWN_STEPS) {
            steps.removeFirst();
        }
        update();
    }

    void released(int count) {
        released += Math.max(0, count);
        update();
    }

    /** Die Quellen der Antwort; die Blase zählt sie nur in der Bilanz, die Links stehen darunter. */
    void sources(List<String> titles) {
        sources = titles == null ? List.of() : List.copyOf(titles);
        update();
    }

    /**
     * Fortschritt der Arbeit: {@code done} gelesene von {@code total} gefundenen Seiten (Angelo 24.11.2026: keine feste
     * Höchstzahl); ohne Treffer kein Balken. Beide Zahlen wachsen nur.
     */
    void progress(int done, int total) {
        this.total = Math.max(this.total, Math.max(0, total));
        this.done = Math.max(this.done, Math.min(done, this.total));
        update();
    }

    /**
     * Stand der laufenden Suche in den Wissensquellen (Angelo 30.11.2026: der Balken stand während der Suche still):
     * Solange sie läuft, zeigt der Balken ihre fertigen von allen Suchanfragen, danach wieder die Seiten.
     * {@code total == 0}: die Suche ist fertig.
     */
    void searching(int finished, int total) {
        searchTotal = Math.max(0, total);
        searchDone = Math.max(0, Math.min(finished, searchTotal));
        update();
    }

    /** Die Antwort schreibt (oder der Turn endet): Die Blase platzt mit der Bilanz. */
    void finish(boolean cancelled) {
        finish(cancelled, null);
    }

    /**
     * Wie {@link #finish(boolean)}; {@code afterBurst} läuft, sobald die Blase fertig geplatzt ist (wie
     * {@code ChatTranscriptPanel.applyActivity} im EAC), ohne laufende Blase sofort. Nur der erste Aufruf zählt.
     */
    void finish(boolean cancelled, Runnable afterBurst) {
        if (finished) {
            return;
        }
        finished = true;
        done = total;
        if (bubble != null && bubble.getVisualState() == AnimatedThoughtBubblePanel.VisualState.RUNNING) {
            if (cancelled) {
                bubble.cancel(summary(true), afterBurst);
            } else {
                bubble.completeSuccessfully(summary(false), afterBurst);
            }
        } else if (afterBurst != null) {
            afterBurst.run();
        }
    }

    /** Die Blase im Verlauf oder {@code null}, solange sie nicht offen ist. */
    AgentActivityBubblePanel bubble() {
        return bubble;
    }

    boolean finished() {
        return finished;
    }

    /** „Recherche abgeschlossen · 3 Schritte · 2 Quellen · 2 Seiten für KI freigegeben“. */
    String summary(boolean cancelled) {
        StringBuilder text = new StringBuilder(cancelled ? "Abgebrochen" : "Recherche abgeschlossen");
        if (stepsDone > 0) {
            text.append(" · ").append(Texts.count(stepsDone, "Schritt", "Schritte"));
        }
        if (!sources.isEmpty()) {
            text.append(" · ").append(Texts.count(sources.size(), "Quelle", "Quellen"));
        }
        if (released > 0) {
            text.append(" · ").append(Texts.count(released, "Seite", "Seiten")).append(" für KI freigegeben");
        }
        return text.toString();
    }

    String body() {
        StringBuilder text = new StringBuilder(knowledge);
        for (String step : steps) {
            text.append(text.isEmpty() ? "" : "\n").append(step);
        }
        if (!current.isEmpty()) {
            text.append(text.isEmpty() ? "" : "\n").append(current);
        }
        if (released > 0) {
            text.append(text.isEmpty() ? "" : "\n").append(Texts.count(released, "Seite", "Seiten"))
                    .append(" für KI freigegeben");
        }
        if (searchTotal > 0) {
            text.append(" [[bar:").append(searchDone).append('/').append(searchTotal).append("]]");
        } else if (total > 0) {
            text.append(" [[bar:").append(done).append('/').append(total).append("]]");
        }
        return text.toString();
    }

    private void update() {
        if (bubble != null && !finished
                && bubble.getVisualState() == AnimatedThoughtBubblePanel.VisualState.RUNNING) {
            bubble.updateActivity(title, body());
        }
    }
}
