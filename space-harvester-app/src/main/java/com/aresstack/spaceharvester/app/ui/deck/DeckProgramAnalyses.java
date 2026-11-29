package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.content.ProgramAnalyses;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;

import java.util.Objects;
import java.util.Optional;

/**
 * Hängt die Programmanalyse der rechten Seitenleiste an den Editor, der im Command Deck gerade zu sehen ist
 * (Angelo 28.11.2026): anderer Editor, anderes Programm; neue Gliederung (nach dem Tippen), neue Analyse. Ohne Editor
 * zeigt sie den Hinweis, dass kein Programm offen ist. Nur auf dem EDT.
 */
public final class DeckProgramAnalyses {

    private final CommandDeck deck;
    private final ProgramAnalyses analyses;
    private final Runnable outlineChanged = this::show;
    private DocumentEditor followed;

    private DeckProgramAnalyses(CommandDeck deck, ProgramAnalyses analyses) {
        this.deck = deck;
        this.analyses = analyses;
    }

    /** Lässt {@code analyses} immer dem gezeigten Editor von {@code deck} folgen. */
    public static DeckProgramAnalyses bind(CommandDeck deck, ProgramAnalyses analyses) {
        DeckProgramAnalyses binding = new DeckProgramAnalyses(Objects.requireNonNull(deck, "deck"),
                Objects.requireNonNull(analyses, "analyses"));
        deck.onShownEditor(binding::follow);
        binding.follow();
        return binding;
    }

    /** Das Programm eines Editors, wie die Analysen und die Chat-Werkzeuge es lesen. */
    public static ProgramAnalyses.Program program(DocumentEditor editor) {
        return new ProgramAnalyses.Program(editor, editor.session().name(), editor.language(), editor.outline(), editor.text(),
                editor::goToLine);
    }

    /** Das Programm des gerade gezeigten Editors. */
    public static Optional<ProgramAnalyses.Program> shownProgram(CommandDeck deck) {
        return deck.shownEditor().map(DeckProgramAnalyses::program);
    }

    private void follow() {
        DocumentEditor now = deck.shownEditor().orElse(null);
        if (now != followed) {
            if (followed != null) {
                followed.removeOutlineObserver(outlineChanged);
            }
            followed = now;
            if (now != null) {
                now.onOutline(outlineChanged);
            }
        }
        show();
    }

    private void show() {
        analyses.program(followed == null ? null : program(followed));
    }
}
