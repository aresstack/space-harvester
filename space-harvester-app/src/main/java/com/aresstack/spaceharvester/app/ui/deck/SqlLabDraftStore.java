package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.deck.editor.DocumentException;
import com.aresstack.spaceharvester.deck.editor.DocumentHash;
import com.aresstack.spaceharvester.deck.editor.DocumentStore;
import com.aresstack.spaceharvester.deck.editor.EditorDocument;
import com.aresstack.spaceharvester.deck.editor.SaveResult;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ablage der SQL-Entwürfe für den gemeinsamen Editor: nur im Speicher, je Entwurf eine Adresse. Sie spricht mit
 * keinem Server; Speichern (Strg+S) merkt sich den Text nur als Stand des Entwurfs.
 */
final class SqlLabDraftStore implements DocumentStore {

    /** Endung der Entwürfe: An ihr erkennt der Editor SQL (Hervorhebung). */
    static final String EXTENSION = ".sql";
    private static final String CHARSET = StandardCharsets.UTF_8.name();
    private static final String LINE_ENDING = "\n";

    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();

    private record Draft(String title, String text) {
    }

    /** Legt den Text eines Entwurfs ab, bevor der Editor ihn öffnet. */
    void put(String location, String title, String text) {
        drafts.put(location, new Draft(title, text == null ? "" : text));
    }

    void remove(String location) {
        drafts.remove(location);
    }

    /** Der Name, unter dem der Editor den Entwurf führt. */
    static String documentName(String title) {
        return title + EXTENSION;
    }

    @Override
    public EditorDocument load(String location) throws DocumentException {
        Draft draft = drafts.get(location);
        if (draft == null) {
            throw new DocumentException("Den Entwurf gibt es nicht mehr.");
        }
        return document(location, draft);
    }

    @Override
    public SaveResult save(EditorDocument loaded, String text, boolean overwrite) throws DocumentException {
        Draft draft = drafts.get(loaded.location());
        if (draft == null) {
            throw new DocumentException("Den Entwurf gibt es nicht mehr.");
        }
        Draft saved = new Draft(draft.title(), text);
        drafts.put(loaded.location(), saved);
        return new SaveResult.Saved(document(loaded.location(), saved));
    }

    @Override
    public String id() {
        return "sql-lab";
    }

    private static EditorDocument document(String location, Draft draft) {
        return new EditorDocument(location, documentName(draft.title()), draft.text(), CHARSET, LINE_ENDING,
                DocumentHash.of(draft.text().getBytes(StandardCharsets.UTF_8)));
    }
}
