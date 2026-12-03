package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;

import java.util.Optional;

/**
 * Dauerhafte Ablage fertiger Analyseergebnisse (Paket 4c, ADR 0035 §6), je Dokumentstand mit ETag. Nach einem
 * Neustart liest die Dokumentanalyse ein vorhandenes Ergebnis von hier, statt neu zu analysieren.
 */
public interface DocumentAnalysisArchive {

    /** Das abgelegte Ergebnis zu genau diesem Dokumentstand. */
    Optional<DocumentAnalysis> load(DocumentRef document);

    /** Legt ein fertiges Ergebnis ab; ältere Fassungen desselben Dokuments fallen weg. */
    void save(DocumentAnalysis analysis);

    /** Nichts dauerhaft: Ergebnisse liegen nur im Arbeitsspeicher. */
    DocumentAnalysisArchive NONE = new DocumentAnalysisArchive() {
        @Override
        public Optional<DocumentAnalysis> load(DocumentRef document) {
            return Optional.empty();
        }

        @Override
        public void save(DocumentAnalysis analysis) {
        }
    };
}
