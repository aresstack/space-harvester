package com.aresstack.spaceharvester.application.enrichment;

import com.aresstack.spaceharvester.application.assets.DocumentKey;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import java.util.List;

/**
 * Port der Ablage. Ergebnisse liegen getrennt von Payload und Kopfdaten; Schreiben eines Ergebnisses ändert weder die
 * Seite noch andere Ergebnisse.
 */
public interface EnrichmentStore {

    /** Ersetzt das Ergebnis desselben Prozessors für dieselbe Seite. */
    void save(Enrichment enrichment);

    /** Alle Ergebnisse einer Seite, aufsteigend nach {@link Enrichment#processorId()}. */
    List<Enrichment> find(PageKey key);

    /**
     * Das Ergebnis eines Prozessors für eine Seite, ohne die Ergebnisse der anderen zu lesen. Für alles, was je Treffer
     * nur ein Ergebnis braucht (etwa die Absätze für den Auszug): {@link #find(PageKey)} liest jedes Ergebnis der Seite
     * samt Payload, also auch alle Vektoren ihres Embeddings.
     */
    default java.util.Optional<Enrichment> find(PageKey key, String processorId) {
        return find(key).stream().filter(found -> processorId.equals(found.processorId())).findFirst();
    }

    /** Entfernt alle Ergebnisse einer Seite samt ihren Dokumenten, z. B. wenn die Seite aus dem Cache entfernt wurde. */
    void removeAll(PageKey key);

    /**
     * Entfernt das Ergebnis eines Prozessors für eine Seite samt Vektoren, Begriffen und Fakten, etwa wenn der Prozessor
     * die Seite nicht mehr bearbeitet (Freigabe entzogen, ADR 0015); ohne Ergebnis nichts.
     */
    void remove(PageKey key, String processorId);

    /**
     * Alle Ergebnisse eines Anhangs oder einer enthaltenen Datei (ADR 0026, Punkt 10), aufsteigend nach Abschnitt und
     * {@link Enrichment#processorId()}; für die Seite selbst wie {@link #find(PageKey)}. {@link #find(PageKey)} liefert
     * nie Ergebnisse von Dokumenten.
     */
    List<Enrichment> find(DocumentKey document);

    /**
     * Entfernt alle Ergebnisse eines Dokuments, aller Abschnitte und Prozessoren; für einen Anhang auch die seiner
     * enthaltenen Dateien. Für die Seite selbst nur ihre eigenen Ergebnisse (wie {@link #removeAll(PageKey)} ohne die
     * Dokumente). {@link #removeAll(PageKey)} entfernt die Seite samt allen ihren Dokumenten.
     */
    void removeDocument(DocumentKey document);

    /**
     * Alle Ergebnisse der Anhänge und enthaltenen Dateien einer Seite, ohne die der Seite selbst; etwa um nach dem
     * Neulesen zu entfernen, was es nicht mehr gibt (ADR 0026, Schlüsselform Punkt 5).
     */
    List<Enrichment> findDocuments(PageKey key);

    /** Entfernt die Ergebnisse eines Abschnitts eines Anhangs oder einer enthaltenen Datei, aller Prozessoren. */
    void removeSection(DocumentKey document, int section);

    /**
     * Die Seiten mit einem Ergebnis dieses Prozessors (nur Ergebnisse der Seiten selbst, keine Dokumente), etwa um
     * Urteile des Prüfschritts auch ohne Analyse wiederzufinden.
     */
    List<PageKey> pagesWith(String processorId);

    /** Restrict dependency maintenance to the changed knowledge source. */
    default List<PageKey> pagesWith(String sourceId, String processorId) {
        return pagesWith(processorId).stream().filter(key -> sourceId.equals(key.sourceId())).toList();
    }

    /** Macht die bisherigen Änderungen dauerhaft, wenn die Ablage sie bündelt. */
    default void flush() {
    }
}
