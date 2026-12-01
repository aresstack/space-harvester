package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.deck.editor.DocumentException;
import com.aresstack.spaceharvester.deck.editor.DocumentHash;
import com.aresstack.spaceharvester.deck.editor.DocumentStore;
import com.aresstack.spaceharvester.deck.editor.EditorDocument;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.editor.SaveResult;

import java.awt.BorderLayout;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * The Java code of the shown test case in Proving Ground's centre (ADR 0050, step 1): the shared editor of the Command
 * Deck ({@link DocumentEditor}, language Java), always visible while a test case is chosen. A recorded test case shows
 * its JUnit export; its first edit makes it a test case written in Java ({@code onFirstEdit}), from then on the code is
 * its source and is saved with Ctrl+S ({@code write}).
 */
final class CaseCode extends JPanel {

    /** Writes the code of a test case written in Java (to its {@code .java} file). */
    @FunctionalInterface
    interface Writer {
        void write(String location, String text) throws java.io.IOException;
    }

    /** The ending of a Gherkin file; such a file keeps its name (no {@code .java} added). */
    static final String FEATURE = ".feature";

    private final Store store = new Store();
    private Runnable onEdit = () -> { };
    /** The line to jump to once the text is loaded (0 = none). */
    private int pendingLine;
    private final EditorSessions sessions;
    private EditorSession session;
    private DocumentEditor editor;
    private boolean java;
    private Consumer<String> onFirstEdit = text -> { };
    private final Consumer<EditorSession> watch = changed -> SwingUtilities.invokeLater(this::changed);

    CaseCode(Executor background) {
        super(new BorderLayout());
        setOpaque(false);
        sessions = new EditorSessions(background);
    }

    /**
     * Shows {@code text} as the code of the test case at {@code location} ({@code name} ends in {@code .java}).
     *
     * @param java        whether the test case is written in Java already (then edits are saved to {@code write})
     * @param onFirstEdit for a recorded one: called once with the edited text on its first edit; null = the code is
     *                    only shown (a recorded test case others use as a precondition)
     */
    void show(String location, String name, String text, boolean java, Writer write, Consumer<String> onFirstEdit) {
        clear();
        store.texts.put(location, text);
        store.writer = write;
        store.writable = java || onFirstEdit != null;
        this.java = java;
        this.onFirstEdit = onFirstEdit == null ? edited -> { } : onFirstEdit;
        session = sessions.open(store, location, name);
        session.observe(watch);
        editor = new DocumentEditor(session);
        editor.codeOnly();
        editor.onTextEdited(() -> onEdit.run());
        DocumentEditor loaded = editor;
        editor.onFilled(() -> {
            if (pendingLine > 0) {
                // the text came in after the jump was asked for (the editor loads in the background)
                int line = pendingLine;
                pendingLine = 0;
                loaded.showLineAtTop(line);
            }
        });
        add(editor, BorderLayout.CENTER);
        revalidate();
        repaint();
    }

    /** Removes the code (no test case shown). */
    void clear() {
        pendingLine = 0;
        if (session != null) {
            session.unobserve(watch);
            sessions.close(session);
            store.texts.remove(session.location());
        }
        session = null;
        if (editor != null) {
            remove(editor);
        }
        editor = null;
        revalidate();
        repaint();
    }

    /** From now on the shown test case is written in Java: its edits go to {@code write}. */
    void nowJava() {
        java = true;
    }

    boolean shown() {
        return editor != null;
    }

    boolean java() {
        return java;
    }

    /** The code as it stands in the editor. */
    String text() {
        return editor == null ? "" : editor.text();
    }

    /** Whether the editor has changes not saved yet. */
    /** Where the shown text is stored (relative to the project), or null when nothing is shown. */
    String shownLocation() {
        return session == null ? null : session.location();
    }

    boolean dirty() {
        return session != null && session.dirty();
    }

    /** Saves the editor's text (a test case written in Java). */
    void save() {
        if (session != null && java) {
            session.save();
        }
    }

    DocumentEditor editor() {
        return editor;
    }

    void goToLine(int line) {
        if (editor != null && line > 0) {
            editor.goToLine(line);
        }
    }

    /**
     * Shows {@code line} (from 1) at the top with the caret on it and highlighted, without taking the focus; waits for
     * the text if needed.
     */
    /** Whether the caret's line is highlighted (off while the shown code has nothing to do with the choice). */
    void highlightCaretLine(boolean on) {
        if (editor != null) {
            editor.highlightCaretLine(on);
        }
    }

    void showLine(int line) {
        if (editor != null && line > 0) {
            if (!editor.filled()) {
                pendingLine = line; // still loading: jump as soon as the text is there
            } else {
                editor.showLineAtTop(line);
            }
        }
    }

    void problems(List<DocumentEditor.LineProblem> problems) {
        if (editor != null) {
            editor.lineProblems(problems);
        }
    }

    int caret() {
        return editor == null ? 0 : editor.caretOffset();
    }

    void insert(int offset, String code) {
        if (editor != null) {
            editor.insertAt(offset, code);
        }
    }

    /** Called on the Swing thread after every change of the text. */
    void onEdit(Runnable observer) {
        onEdit = observer == null ? () -> { } : observer;
    }

    private void changed() {
        if (session != null && !java && store.writable && session.dirty()) {
            java = true;
            onFirstEdit.accept(editor.text());
        }
    }

    /** The texts the editor shows; saving goes to the writer, only for test cases written in Java. */
    private final class Store implements DocumentStore {

        private final Map<String, String> texts = new ConcurrentHashMap<>();
        private volatile Writer writer;
        private volatile boolean writable = true;

        @Override
        public boolean writable() {
            return writable;
        }

        @Override
        public EditorDocument load(String location) throws DocumentException {
            String text = texts.get(location);
            if (text == null) {
                throw new DocumentException("Kein Testfall gezeigt");
            }
            return document(location, text);
        }

        @Override
        public SaveResult save(EditorDocument loaded, String text, boolean overwrite) throws DocumentException {
            try {
                writer.write(loaded.location(), text);
            } catch (java.io.IOException broken) {
                throw new DocumentException(broken.getMessage(), broken);
            }
            texts.put(loaded.location(), text);
            return new SaveResult.Saved(document(loaded.location(), text));
        }

        @Override
        public String id() {
            return "proving-ground";
        }

        private EditorDocument document(String location, String text) {
            String name = location.substring(location.lastIndexOf('/') + 1);
            return new EditorDocument(location, name.endsWith(".java") || name.endsWith(FEATURE) ? name : name + ".java",
                    text, "UTF-8", "\n",
                    DocumentHash.of(text.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
