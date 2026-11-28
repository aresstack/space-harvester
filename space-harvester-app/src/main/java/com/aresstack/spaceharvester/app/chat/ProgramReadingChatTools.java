package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.app.ui.content.ProgramAnalyses;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReader;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.swing.SwingUtilities;

/**
 * Die Programmanalyse des Command Deck als Werkzeuge des Chats (Angelo 28.11.2026: „Kann die KI auf die Analysen
 * zugreifen?“): dieselben drei Ansichten wie in der Analysen-Leiste rechts, für das Programm im gerade gezeigten
 * Editor (Natural oder COBOL). Gelesen wird beim Aufruf aus Text und Gliederung des Editors; es gibt nichts zu
 * indexieren. Legt sich um die Werkzeuge des Bereichs ({@code base}), wie die MVS-Diagnose.
 */
public final class ProgramReadingChatTools implements ChatToolset {

    public static final String DATA = "analysis_program_data_objects";
    public static final String IDENTIFIERS = "analysis_program_identifiers";
    public static final String RULES = "analysis_program_business_rules";

    static final String NO_PROGRAM = "Im Command Deck ist gerade kein Editor mit einem Programm zu sehen. Bitte den "
            + "Benutzer, in NDV, FTP oder Dateien ein Natural- oder COBOL-Programm zu öffnen.";
    static final String READING = "Der Editor liest das Programm gerade noch (Gliederung wird berechnet). Das ist "
            + "kein Fehler; in einem Moment dasselbe Werkzeug erneut aufrufen.";
    static final String NOTE = "Statische, lexikalische Analyse des Programmtexts; keine Laufzeit- oder "
            + "Pfadaussage. Zeilen beziehen sich auf den Editor.";
    private static final String PAGING = "\"ab\":{\"type\":\"integer\",\"description\":\"Zeichen, ab dem die "
            + "Ausgabe weitergeht\"}";

    private final ChatToolset base;
    private final Supplier<Optional<ProgramAnalyses.Program>> program;

    /**
     * @param base    die Werkzeuge des Bereichs; {@code null} ohne
     * @param program das Programm des gerade gezeigten Editors, abgefragt auf dem EDT
     */
    public ProgramReadingChatTools(ChatToolset base, Supplier<Optional<ProgramAnalyses.Program>> program) {
        this.base = base;
        this.program = Objects.requireNonNull(program, "program");
    }

    @Override
    public List<AiChat.Tool> definitions() {
        List<AiChat.Tool> tools = new ArrayList<>(base == null ? List.of() : base.definitions());
        tools.add(new AiChat.Tool(DATA, "Datenobjekte des offenen Natural- oder COBOL-Programms: Name, Bereich "
                + "(LOCAL, PARAMETER, WORKING-STORAGE …), Stufe, Format/PIC, Anfangswert, Gruppe, Zeile der "
                + "Deklaration und die Zeilen, in denen es gesetzt bzw. gelesen wird. Mit name=<Teil> nur passende.",
                "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"description\":\"Teil des "
                        + "Namens, ohne Groß/klein\"}," + PAGING + "}}"));
        tools.add(new AiChat.Tool(IDENTIFIERS, "Wortbestandteile der Bezeichner des offenen Programms (z. B. KUNDE "
                + "aus #KUNDEN-NR), mit Zahl der Verwendungen im Ablaufteil und den Bezeichnern, die sie enthalten. "
                + "Hilft, das Fachvokabular des Programms zu erkennen.",
                "{\"type\":\"object\",\"properties\":{" + PAGING + "}}"));
        tools.add(new AiChat.Tool(RULES, "Stellen des offenen Programms, die Fachlogik tragen: Entscheidungen (IF), "
                + "Fallunterscheidungen und Fälle (EVALUATE/WHEN, DECIDE/VALUE), Wiederholungen, Berechnungen und "
                + "benannte Zustände (COBOL-88-Stufen, in Bedingungen als Feld = Wert aufgelöst), je mit Zeile und "
                + "beteiligten Datenobjekten.",
                "{\"type\":\"object\",\"properties\":{" + PAGING + "}}"));
        return List.copyOf(tools);
    }

    private static boolean own(String name) {
        return DATA.equals(name) || IDENTIFIERS.equals(name) || RULES.equals(name);
    }

    @Override
    public String describe(AiChat.ToolCall call) {
        if (!own(call.name())) {
            return base == null ? "Werkzeug" : base.describe(call);
        }
        return switch (call.name()) {
            case DATA -> "Datenobjekte des Programms werden gelesen …";
            case IDENTIFIERS -> "Bezeichner des Programms werden gelesen …";
            default -> "Fachregeln des Programms werden gelesen …";
        };
    }

    @Override
    public String run(AiChat.ToolCall call) {
        if (!own(call.name())) {
            return base == null ? "Unbekanntes Werkzeug." : base.run(call);
        }
        var arguments = DeckChatTools.arguments(call);
        int from = Math.max(0, arguments.path("ab").asInt(0));
        Optional<ProgramAnalyses.Program> shown = onEdt(program);
        if (shown == null || shown.isEmpty()) {
            return NO_PROGRAM;
        }
        ProgramAnalyses.Program current = shown.get();
        if (current.outline().isEmpty()) {
            return READING;
        }
        if (!ProgramReader.supports(current.outline().get().language())) {
            return current.name() + ": Für " + current.outline().get().language().label() + " gibt es keine "
                    + "Programmanalyse; sie liest nur Natural- und COBOL-Programme.";
        }
        ProgramReading reading = ProgramReader.read(current.outline().get(), current.text());
        String text = switch (call.name()) {
            case DATA -> data(reading, arguments.path("name").asText(""));
            case IDENTIFIERS -> identifiers(reading);
            default -> rules(reading);
        };
        return DeckChatTools.page(title(call.name()) + " von " + current.name() + ". " + NOTE, text, from);
    }

    private static String title(String tool) {
        return switch (tool) {
            case DATA -> "Datenobjekte";
            case IDENTIFIERS -> "Wortbestandteile der Bezeichner";
            default -> "Fachregeln";
        };
    }

    static String data(ProgramReading reading, String filter) {
        String needle = filter == null ? "" : filter.trim().toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (ProgramReading.DataObject item : reading.dataObjects()) {
            if (!needle.isEmpty() && !item.name().toUpperCase(Locale.ROOT).contains(needle)) {
                continue;
            }
            out.append(item.name());
            List<String> facts = new ArrayList<>();
            if (!item.area().isEmpty()) facts.add(item.area());
            if (!item.level().isEmpty()) facts.add("Stufe " + item.level());
            if (!item.format().isEmpty()) facts.add("Format " + item.format());
            if (!item.value().isEmpty()) facts.add("Wert " + item.value());
            if (!item.parent().isEmpty()) facts.add("in " + item.parent());
            facts.add(item.line() <= 0 ? "deklariert im Copybook" : "deklariert Zeile " + item.line());
            facts.add("gesetzt " + lines(item.writes()));
            facts.add("gelesen " + lines(item.reads()));
            out.append(" | ").append(String.join(" | ", facts)).append('\n');
        }
        return out.isEmpty() ? (needle.isEmpty() ? "Keine Datenobjekte deklariert." : "Kein Datenobjekt passt.")
                : out.toString();
    }

    static String identifiers(ProgramReading reading) {
        if (reading.words().isEmpty()) {
            return "Keine Bezeichner gefunden.";
        }
        return reading.words().stream().map(word -> word.word() + " | " + word.occurrences() + " Verwendungen | "
                + String.join(", ", word.identifiers())).collect(Collectors.joining("\n"));
    }

    static String rules(ProgramReading reading) {
        if (reading.rules().isEmpty()) {
            return "Keine Entscheidungen, Fälle, Wiederholungen oder Berechnungen gefunden.";
        }
        return reading.rules().stream().map(rule -> (rule.line() <= 0 ? "Copybook" : "Zeile " + rule.line())
                + " | " + rule.kind().label() + " | " + rule.meaning()
                + (rule.objects().isEmpty() ? "" : " | Datenobjekte: " + String.join(", ", rule.objects())))
                .collect(Collectors.joining("\n"));
    }

    private static String lines(List<Integer> lines) {
        return lines.isEmpty() ? "nie" : "in Zeile " + lines.stream().map(String::valueOf)
                .collect(Collectors.joining(", "));
    }

    private static <T> T onEdt(Supplier<T> supplier) {
        if (SwingUtilities.isEventDispatchThread()) {
            return supplier.get();
        }
        AtomicReference<T> result = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> result.set(supplier.get()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
        return result.get();
    }

    @Override
    public String viewContext() {
        return base == null ? "" : base.viewContext();
    }

    @Override
    public String viewIdentity() {
        return base == null ? "" : base.viewIdentity();
    }

    @Override
    public void modelSelected(String model) {
        if (base != null) {
            base.modelSelected(model);
        }
    }

    @Override
    public void cancel() {
        if (base != null) {
            base.cancel();
        }
    }
}
