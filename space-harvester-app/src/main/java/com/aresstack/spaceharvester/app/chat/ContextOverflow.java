package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChatException;
import com.aresstack.spaceharvester.app.runtime.ModelBudget;

import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Was der Chat tut, wenn eine Anfrage die Kontextlänge des Modells sprengt (Angelo 03.12.2026: „Auf jeden Fall kann das
 * nicht sein, dass er einfach abbricht … da muss die KI imstande sein, das entsprechende Häppchen zu zerlegen“). Statt
 * abzubrechen, geht Älteres nur noch als Verweis mit, den das Modell bei Bedarf selbst neu liest: frühere
 * Werkzeugergebnisse, ältere Nachrichten des Chats, die offene Seite, zuletzt die Frage selbst. Nichts wird gekürzt
 * (Angelo 02.12.2026: eine Seite geht vollständig oder nur als Bezug mit). Die Antwort trägt danach einen sichtbaren
 * Hinweis mit der nötigen Kontextlänge.
 *
 * <p>Hier stehen die Bausteine ohne Zustand: die Zahlen aus der Ablehnung des Dienstes, die Verweistexte und der
 * Hinweis. Wann was ausgelagert wird, entscheidet {@link ChatTurn}.
 */
final class ContextOverflow {

    /** So beginnt der Hinweis unter der Antwort; diese Zeile geht nie zurück an das Modell. */
    static final String NOTICE_HEAD = "> **Hinweis zur Kontextlänge:**";

    /** Werkzeug, mit dem das Modell ausgelagerte Nachrichten des Chats liest. */
    static final String READ_MESSAGE = "nachricht_lesen";

    /** So beginnt jeder Verweis an Stelle eines ausgelagerten Inhalts. */
    static final String REFERENCE = "[Hinweis des Clients: ausgelagert]";

    private static final Locale GERMAN = Locale.GERMANY;
    /** Zahlen mit oder ohne Tausenderpunkt/-komma. */
    private static final String NUMBER = "(\\d{1,3}(?:[.,  ]\\d{3})+|\\d+)";

    /** Die Tokens der abgelehnten Anfrage, wie Dienste sie nennen (kipitz deutsch, vLLM, OpenAI, llama.cpp, TGI). */
    private static final Pattern[] PROMPT = {
            Pattern.compile("prompt umfasst\\s+" + NUMBER, Pattern.CASE_INSENSITIVE),
            Pattern.compile(NUMBER + "\\s+(?:tokens?\\s+)?in the messages", Pattern.CASE_INSENSITIVE),
            Pattern.compile("messages resulted in\\s+" + NUMBER, Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:request|prompt) has\\s+" + NUMBER + "\\s+(?:input\\s+)?tokens",
                    Pattern.CASE_INSENSITIVE),
            Pattern.compile("request \\(" + NUMBER + "\\s+tokens\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("given:\\s*" + NUMBER + "\\s+`?inputs`?\\s+tokens", Pattern.CASE_INSENSITIVE),
            Pattern.compile(NUMBER + "\\s+(?:prompt|input)\\s+tokens", Pattern.CASE_INSENSITIVE),
    };

    /** Die Kontextlänge des Modells, wie Dienste sie in der Ablehnung nennen. */
    private static final Pattern[] CONTEXT = {
            Pattern.compile("kontextlänge des modells von\\s+" + NUMBER, Pattern.CASE_INSENSITIVE),
            Pattern.compile("maximum context length is\\s+" + NUMBER, Pattern.CASE_INSENSITIVE),
            Pattern.compile("context (?:length|window|size) (?:of|is)\\s+" + NUMBER, Pattern.CASE_INSENSITIVE),
            Pattern.compile("context size \\(" + NUMBER + "\\s+tokens\\)", Pattern.CASE_INSENSITIVE),
    };

    /** Die Antwortreserve der abgelehnten Anfrage. */
    private static final Pattern[] ANSWER = {
            Pattern.compile(NUMBER + "\\s+tokens sind für die antwort reserviert", Pattern.CASE_INSENSITIVE),
            Pattern.compile(NUMBER + "\\s+(?:tokens?\\s+)?in the completion", Pattern.CASE_INSENSITIVE),
    };

    private static final Pattern ANY_NUMBER = Pattern.compile(NUMBER);

    private ContextOverflow() {
    }

    /**
     * Die Tokens der abgelehnten Anfrage aus der Meldung des Dienstes; ohne erkennbare Angabe die größte Zahl über der
     * Kontextlänge (eher zu viel als zu wenig), sonst leer.
     */
    static OptionalLong promptTokens(AiChatException error, long contextTokens) {
        String text = messages(error);
        OptionalLong named = first(text, PROMPT);
        if (named.isPresent()) {
            return named;
        }
        long largest = -1;
        Matcher m = ANY_NUMBER.matcher(text);
        while (m.find()) {
            long value = number(m.group(1));
            if (contextTokens > 0 && value > contextTokens) {
                largest = Math.max(largest, value);
            }
        }
        return largest > 0 ? OptionalLong.of(largest) : OptionalLong.empty();
    }

    /** Die Kontextlänge des Modells aus der Meldung des Dienstes, sofern er sie nennt. */
    static OptionalLong contextTokens(AiChatException error) {
        return first(messages(error), CONTEXT);
    }

    /** Die Antwortreserve der abgelehnten Anfrage aus der Meldung des Dienstes, sofern er sie nennt. */
    static OptionalLong answerTokens(AiChatException error) {
        return first(messages(error), ANSWER);
    }

    /** Die Meldung samt den Meldungen ihrer Ursachen, eine je Zeile. */
    private static String messages(AiChatException error) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t.getMessage() != null) {
                all.append(t.getMessage()).append('\n');
            }
        }
        return all.toString();
    }

    private static OptionalLong first(String text, Pattern[] patterns) {
        for (Pattern pattern : patterns) {
            Matcher m = pattern.matcher(text);
            if (m.find()) {
                long value = number(m.group(1));
                if (value > 0) {
                    return OptionalLong.of(value);
                }
            }
        }
        return OptionalLong.empty();
    }

    private static long number(String digits) {
        String plain = digits.replaceAll("[^0-9]", "");
        try {
            return plain.isEmpty() ? -1 : Long.parseLong(plain);
        } catch (NumberFormatException tooLarge) {
            return Long.MAX_VALUE;
        }
    }

    // ------------------------------------------------------------------ Verweise an das Modell

    /**
     * Statt eines Werkzeugergebnisses: wie groß es war und wie das Modell es wieder bekommt. Den Aufruf selbst (Name,
     * Argumente) sieht das Modell in seiner eigenen Nachricht davor.
     */
    static String toolReference(String tool, long tokens, int number) {
        // Nie „rufe das Werkzeug erneut auf“: Manche Werkzeuge ändern etwas (Dokument anlegen, Browser-Aktion), und ein
        // zweiter Aufruf liefert nicht dasselbe. Der Client hält das Ergebnis und gibt es unverändert zurück.
        return REFERENCE + " Das Ergebnis dieses Aufrufs" + (tool == null || tool.isBlank() ? "" : " von "
                + tool) + " (ca. " + format(tokens) + " Tokens) ist hier ausgelassen, weil die Anfrage sonst die "
                + "Kontextlänge des Modells überschreitet. Rufe das Werkzeug deshalb nicht erneut auf; lies das "
                + "Ergebnis bei Bedarf unverändert mit " + READ_MESSAGE + " (nummer " + number
                + ", abschnittsweise mit ab).";
    }

    /**
     * Statt einer früheren Nachricht des Chats: welche es war und, mit Werkzeugen ({@code readable}), wie das Modell
     * sie liest.
     */
    static String messageReference(int number, boolean user, long tokens, boolean readable) {
        return REFERENCE + " " + (user ? "Frühere Frage" : "Frühere Antwort") + " Nr. " + number + " (ca. "
                + format(tokens) + " Tokens) ist hier ausgelassen, weil die Anfrage sonst die Kontextlänge des Modells "
                + "überschreitet." + (readable ? " Lies sie bei Bedarf mit " + READ_MESSAGE + " (nummer " + number
                + ")." : "");
    }

    /** Statt der Frage selbst, wenn sie allein zu groß ist: das Modell liest sie abschnittsweise. */
    static String questionReference(int number, long tokens) {
        return REFERENCE + " Die Frage des Benutzers ist mit ca. " + format(tokens) + " Tokens zu lang für "
                + "eine Anfrage an dich. Lies sie vollständig mit " + READ_MESSAGE + " (nummer " + number
                + ", abschnittsweise mit ab) und beantworte sie dann.";
    }

    /** Ob {@code text} ein Verweis an Stelle eines ausgelagerten Inhalts ist. */
    static boolean isReference(String text) {
        return text != null && text.startsWith(REFERENCE);
    }

    // ------------------------------------------------------------------ Hinweis an den Benutzer

    /**
     * Was in einem Turn ausgelagert wurde, für den Hinweis. {@code excerpts} sind Suchauszüge, die ohne Werkzeuge nicht
     * mehr in den Kontextblock passten; ohne Werkzeuge liest das Modell nichts nach.
     */
    record Offloaded(int toolResults, int messages, boolean openPage, boolean question, int excerpts) {

        static final Offloaded NONE = new Offloaded(0, 0, false, false, 0);

        boolean any() {
            return toolResults > 0 || messages > 0 || openPage || question || excerpts > 0;
        }

        Offloaded plus(Offloaded more) {
            return new Offloaded(toolResults + more.toolResults, messages + more.messages, openPage || more.openPage,
                    question || more.question, excerpts + more.excerpts);
        }
    }

    /**
     * Der Hinweis unter der Antwort (Angelo 03.12.2026: „Nachricht wurde zerlegt … Es wird empfohlen, die Kontextlänge
     * zu erhöhen, mit einem entsprechenden Hinweiswert, was gebraucht würde“): eine Zeile, die mit
     * {@link #NOTICE_HEAD} beginnt.
     *
     * @param needed   die größte gemessene oder geschätzte Tokenzahl einer Anfrage dieses Turns
     * @param budget   Kontextlänge und Antwortreserve des Modells
     * @param done     was ausgelagert wurde
     * @param readable ob das Modell Ausgelagertes per Werkzeug neu lesen kann (Weg mit Werkzeugen)
     */
    static String notice(long needed, ModelBudget budget, Offloaded done, boolean readable) {
        StringBuilder b = new StringBuilder(NOTICE_HEAD).append(" Die Anfrage brauchte ca. ").append(format(needed))
                .append(" Tokens");
        if (budget != null) {
            b.append("; das Modell fasst ").append(format(budget.contextTokens())).append(", davon ")
                    .append(format(budget.answerTokens())).append(" für die Antwort");
        }
        b.append(". Damit sie trotzdem passt, ");
        if (readable) {
            b.append(plural(done) ? "gingen " : "ging ").append(things(done))
                    .append(" nur noch als Verweis mit; das Modell kann sie bei Bedarf selbst neu lesen.");
        } else {
            b.append(plural(done) ? "blieben " : "blieb ").append(things(done)).append(" weg.");
        }
        if (budget != null) {
            b.append(" Empfohlen: eine Kontextlänge von mindestens ca. ").append(format(recommended(needed, budget)))
                    .append(" Tokens (ein Modell mit größerem Kontext oder die Einstellung des KI-Dienstes).");
        }
        return b.toString();
    }

    /**
     * Die Meldung, wenn auch ohne alles Auslagerbare nichts passt: nötige und vorhandene Kontextlänge und was hilft.
     */
    static String failure(long needed, ModelBudget budget, Offloaded done) {
        StringBuilder b = new StringBuilder("Die Anfrage passt nicht in die Kontextlänge des Modells");
        if (budget == null) {
            b.append(", und die Kontextlänge ist nicht bekannt");
            if (needed > 0) {
                b.append(" (die Anfrage hatte ca. ").append(format(needed)).append(" Tokens)");
            }
            return b.append(". Bitte die Kontextlänge des Modells unter Einstellungen › KI-Dienst › Modelle eintragen; "
                    + "dann geht Älteres nur noch als Verweis mit, statt dass die Anfrage scheitert.").toString();
        }
        if (done.any()) {
            b.append(", auch nachdem ").append(things(done)).append(" nur noch als Verweis ")
                    .append(plural(done) ? "mitgingen" : "mitging");
        }
        b.append('.');
        if (needed > 0) {
            b.append(" Sie bräuchte ca. ").append(format(needed)).append(" Tokens; das Modell fasst ")
                    .append(format(budget.contextTokens())).append(", davon ").append(format(budget.answerTokens()))
                    .append(" für die Antwort.");
            b.append(" Abhilfe: eine Kontextlänge von mindestens ca. ").append(format(recommended(needed, budget)))
                    .append(" Tokens (ein Modell mit größerem Kontext oder die Einstellung des KI-Dienstes)");
        } else {
            b.append(" Abhilfe: ein Modell mit größerer Kontextlänge");
        }
        b.append("; steht unter Einstellungen › KI-Dienst › Modelle eine größere Kontextlänge als die des Dienstes, "
                + "dort korrigieren.");
        return b.toString();
    }

    /** Die Antwort ohne den Hinweis zur Kontextlänge (für den Verlauf an das Modell). */
    static String withoutNotice(String answer) {
        if (answer == null || !answer.contains(NOTICE_HEAD)) {
            return answer;
        }
        StringBuilder kept = new StringBuilder();
        for (String line : answer.split("\n", -1)) {
            if (!line.startsWith(NOTICE_HEAD)) {
                kept.append(line).append('\n');
            }
        }
        return kept.toString().strip();
    }

    /** Nötige Kontextlänge: Anfrage plus Antwortreserve, aufgerundet auf volle Tausend. */
    static long recommended(long needed, ModelBudget budget) {
        long total = needed + budget.answerTokens();
        long step = 1000;
        return (total + step - 1) / step * step;
    }

    /** Was ausgelagert wurde, in Worten. */
    private static String things(Offloaded done) {
        java.util.List<String> parts = parts(done);
        if (parts.isEmpty()) {
            return "nichts";
        }
        return parts.size() == 1 ? parts.get(0)
                : String.join(", ", parts.subList(0, parts.size() - 1)) + " und " + parts.get(parts.size() - 1);
    }

    private static boolean plural(Offloaded done) {
        return parts(done).size() > 1 || done.toolResults() > 1 || done.messages() > 1 || done.excerpts() > 1;
    }

    private static java.util.List<String> parts(Offloaded done) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (done.toolResults() > 0) {
            parts.add(done.toolResults() == 1 ? "ein Werkzeugergebnis" : done.toolResults() + " Werkzeugergebnisse");
        }
        if (done.messages() > 0) {
            parts.add(done.messages() == 1 ? "eine frühere Nachricht" : done.messages() + " frühere Nachrichten");
        }
        if (done.openPage()) {
            parts.add("die offene Seite");
        }
        if (done.question()) {
            parts.add("die Frage selbst");
        }
        if (done.excerpts() > 0) {
            parts.add(done.excerpts() == 1 ? "ein Suchauszug" : done.excerpts() + " Suchauszüge");
        }
        return parts;
    }

    static String format(long tokens) {
        return String.format(GERMAN, "%,d", tokens);
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }
}
