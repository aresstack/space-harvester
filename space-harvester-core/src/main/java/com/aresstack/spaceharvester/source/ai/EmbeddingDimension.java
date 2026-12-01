package com.aresstack.spaceharvester.source.ai;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Die Vektorlänge des Embedding-Modells, wie es sie tatsächlich liefert, wie es der Adapter schon tut
 * ({@code OpenAiCompatibleEmbeddingAdapter#worldOf}); sonst scheitert bei einer abweichenden Einstellung jede Seite
 * endlos an der Prüfung im Embedding-Prozessor (Angelo 01.12.2026). Bis zur ersten Antwort gilt der eingestellte Wert; liefert
 * das Modell einheitlich eine andere Länge, gilt ab dann diese, und die Abweichung steht einmal im Log. Die
 * Modellversion der Embeddings enthält die Länge, ältere Ergebnisse gelten danach als veraltet.
 */
final class EmbeddingDimension {

    private static final System.Logger LOG = System.getLogger(EmbeddingDimension.class.getName());

    private final String model;
    private final int configured;
    private final AtomicInteger current;
    private final AtomicBoolean reported = new AtomicBoolean();

    EmbeddingDimension(String model, int configured) {
        this.model = model;
        this.configured = configured;
        this.current = new AtomicInteger(configured);
    }

    int get() {
        return current.get();
    }

    /**
     * Übernimmt die Länge der gelieferten Vektoren, wenn alle gleich lang sind; ungleich lange oder leere bleiben
     * Sache der Prüfung im Embedding-Prozessor.
     *
     * @return die Vektoren unverändert
     */
    List<float[]> adopt(List<float[]> vectors) {
        if (vectors == null || vectors.isEmpty() || vectors.get(0) == null) {
            return vectors;
        }
        int length = vectors.get(0).length;
        if (length < 1 || length == current.get()) {
            return vectors;
        }
        for (float[] vector : vectors) {
            if (vector == null || vector.length != length) {
                return vectors;
            }
        }
        current.set(length);
        if (reported.compareAndSet(false, true)) {
            LOG.log(System.Logger.Level.WARNING, "Embedding-Modell {0} liefert Vektoren der Länge {1}, eingestellt "
                    + "ist die Dimension {2}; es gilt {1}", model, length, configured);
        }
        return vectors;
    }
}
