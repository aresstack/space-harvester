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

    /**
     * Der Stand eines Ergebnisses ohne das Ergebnis selbst: alles, woran sich entscheidet, ob es aktuell ist und wozu
     * es gehört. Die Payload eines Embeddings ist ein Vielfaches des Seitentexts; wer nur den Stand braucht (die Suche
     * je Treffer), liest sie so nicht mit.
     *
     * @param revision   Version des Snapshots, aus dem das Ergebnis entstand, oder {@code null}
     * @param extraction Stand der Extraktion bei einem Dokument, sonst {@code null}
     */
    record State(PageKey key, String processorId, String processorVersion, String inputSha256, String revision,
                 Enrichment.Status status, DocumentKey document, int section, String extraction) {

        public static State of(Enrichment enrichment) {
            return new State(enrichment.key(), enrichment.processorId(), enrichment.processorVersion(),
                    enrichment.inputSha256(), enrichment.revision(), enrichment.status(), enrichment.document(),
                    enrichment.section(), enrichment.extraction());
        }
    }

    /**
     * Der Stand des Ergebnisses eines Prozessors für eine Seite; eine Ablage mit eigenem Index liest die Payload
     * nicht.
     */
    default java.util.Optional<State> findState(PageKey key, String processorId) {
        return find(key, processorId).map(State::of);
    }

    /**
     * Der Stand des Ergebnisses eines Prozessors für einen Abschnitt eines Dokuments; siehe
     * {@link #findState(PageKey, String)}.
     */
    default java.util.Optional<State> findState(DocumentKey document, int section, String processorId) {
        return find(document).stream()
                .filter(found -> found.section() == section && processorId.equals(found.processorId()))
                .findFirst().map(State::of);
    }

    /**
     * Die Ergebnisse eines Prozessors für ein Dokument, aufsteigend nach Abschnitt, ohne die Payloads der anderen
     * Prozessoren zu lesen.
     */
    default List<Enrichment> find(DocumentKey document, String processorId) {
        return find(document).stream().filter(found -> processorId.equals(found.processorId())).toList();
    }

    /**
     * Die Stände aller Ergebnisse einer Seite ohne die Ergebnisse selbst, in der Folge von {@link #find(PageKey)}. Für
     * alles, was nur wissen muss, welche Prozessoren ein Ergebnis haben und in welchem Stand; siehe
     * {@link #findState(PageKey, String)}.
     */
    default List<State> findStates(PageKey key) {
        return find(key).stream().map(State::of).toList();
    }

    /**
     * Die Stände aller Ergebnisse eines Dokuments ohne die Ergebnisse selbst, in der Folge von
     * {@link #find(DocumentKey)}.
     */
    default List<State> findStates(DocumentKey document) {
        return find(document).stream().map(State::of).toList();
    }

    /**
     * Die Stände aller Ergebnisse der Anhänge und enthaltenen Dateien einer Seite ohne die Ergebnisse selbst, in der
     * Folge von {@link #findDocuments(PageKey)}.
     */
    default List<State> findDocumentStates(PageKey key) {
        return findDocuments(key).stream().map(State::of).toList();
    }

    /**
     * Die Stände aller Ergebnisse eines Anhangs samt seinen enthaltenen Dateien, oder des lokalen Originals samt seinen
     * Teilen, ohne die Ergebnisse selbst und ohne die übrigen Anhänge der Seite zu lesen: alles, was
     * {@link #removeDocument(DocumentKey)} für diesen Anhang entfernte.
     *
     * @param attachment der Anhang oder das lokale Original; eine enthaltene Datei steht für ihren Anhang
     */
    default List<State> findStatesWithin(DocumentKey attachment) {
        return findDocumentStates(attachment.page()).stream().filter(state -> within(attachment, state.document()))
                .toList();
    }

    /** Ob ein Dokument zu diesem Anhang oder lokalen Original gehört, es selbst eingeschlossen. */
    static boolean within(DocumentKey attachment, DocumentKey document) {
        return document.page().equals(attachment.page()) && document.localOriginal() == attachment.localOriginal()
                && document.attachmentId().equals(attachment.attachmentId());
    }

    /**
     * Die Ergebnisse eines Abschnitts eines Dokuments, aufsteigend nach {@link Enrichment#processorId()}, ohne die
     * übrigen Abschnitte zu lesen; für die Seite selbst ihr einziger Abschnitt 0.
     */
    default List<Enrichment> find(DocumentKey document, int section) {
        return find(document).stream().filter(found -> found.section() == section).toList();
    }

    /** Das Ergebnis eines Prozessors für einen Abschnitt eines Dokuments, ohne ein anderes zu lesen. */
    default java.util.Optional<Enrichment> find(DocumentKey document, int section, String processorId) {
        return find(document).stream()
                .filter(found -> found.section() == section && processorId.equals(found.processorId())).findFirst();
    }

    /**
     * Das ähnlichste Stück des Embeddings der Seite selbst zum Anfragevektor, nur aus einem erfolgreichen Ergebnis
     * genau dieser Prozessorversion; bei Gleichstand das frühere Stück. Exakt verglichen, nicht genähert. Eine Ablage
     * mit eigenem Vektorindex antwortet aus ihm, ohne die Payload zu lesen und ihre Vektoren neu zu zerlegen.
     *
     * @param query auf Länge 1 normierter Anfragevektor
     */
    default java.util.Optional<EmbeddedChunk> bestChunk(PageKey key, String processorVersion, float[] query) {
        return com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddedChunks.ofPage(this, key,
                processorVersion, query);
    }

    /**
     * Das ähnlichste Stück aus den Embeddings der Dokumente einer Seite (Anhänge, enthaltene Dateien, lokales
     * Original), wie {@link #bestChunk}; bei Gleichstand das Stück des früher gespeicherten Ergebnisses.
     *
     * @param accepted welche Ergebnisse zählen, etwa nur die zur aktuellen Extraktion eines lokalen Originals
     */
    default java.util.Optional<EmbeddedChunk> bestDocumentChunk(PageKey key, String processorVersion, float[] query,
                                                                java.util.function.Predicate<State> accepted) {
        return com.aresstack.spaceharvester.application.enrichment.embedding.EmbeddedChunks.ofDocuments(this, key,
                processorVersion, query, accepted);
    }

    /**
     * Ein Stück eines Embeddings mit seiner Ähnlichkeit zur Anfrage.
     *
     * @param result     Stand des Ergebnisses, aus dem das Stück stammt
     * @param similarity Kosinusähnlichkeit zwischen -1 und 1
     * @param charStart  erstes Zeichen im Lesetext
     * @param charEnd    Ende (exklusiv)
     */
    record EmbeddedChunk(State result, double similarity, int charStart, int charEnd) {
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
