package com.aresstack.spaceharvester.application.enrichment.embedding;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Die zuletzt eingebetteten Sätze je Modell (Angelo 30.11.2026: „Warum dauert das so lange?“). Die Prozessoren
 * {@code embedding} (Absätze als Stücke, {@link EmbeddingProcessor#withPassages}) und {@code passages} zerlegen
 * dieselbe Seite mit derselben {@code PassageSegmentation} und betteten dafür jeden Satz getrennt ein, also doppelt.
 * Hier liegen die Vektoren des ersten Laufs, damit der zweite keinen Satz mehr an den Dienst schickt. Auch Sätze, die
 * auf vielen Seiten gleich lauten, gehen so nur einmal hinaus.
 *
 * <p>Begrenzt nach Speicher, nicht nach Anzahl: höchstens {@link #MAX_FLOATS} Werte zusammen, die am längsten nicht
 * gefragten fallen zuerst heraus. Schlüssel ist das Modell samt Dimension und der Satz selbst; ein anderes Modell
 * findet nie einen Vektor eines früheren. Nur im Speicher, nie auf der Platte.
 */
final class SentenceVectors {

    /**
     * Höchstens so viele Werte zusammen (16 MB bei 4 Byte je Wert): Platz für die Sätze vieler Seiten auch bei großen
     * Modellen (1024 Dimensionen, rund 3900 Sätze), während die Seiten eines Teils der KI-Aufbereitung nacheinander
     * {@code embedding} und {@code passages} rechnen.
     */
    static final long MAX_FLOATS = 4_000_000L;

    private final long maxFloats;
    private final Map<String, float[]> vectors = new LinkedHashMap<>(16, 0.75f, true);
    private long floats;

    SentenceVectors() {
        this(MAX_FLOATS);
    }

    SentenceVectors(long maxFloats) {
        if (maxFloats < 1) {
            throw new IllegalArgumentException("maxFloats muss positiv sein");
        }
        this.maxFloats = maxFloats;
    }

    /** Der Vektor des Satzes für dieses Modell als Kopie, oder {@code null}. */
    synchronized float[] get(String model, String sentence) {
        float[] found = vectors.get(key(model, sentence));
        return found == null ? null : found.clone();
    }

    /** Merkt sich den Vektor (als Kopie); ein Vektor über der ganzen Grenze bleibt draußen. */
    synchronized void put(String model, String sentence, float[] vector) {
        Objects.requireNonNull(vector, "vector");
        if (vector.length > maxFloats) {
            return;
        }
        float[] previous = vectors.put(key(model, sentence), vector.clone());
        floats += vector.length - (previous == null ? 0 : previous.length);
        var oldest = vectors.entrySet().iterator();
        while (floats > maxFloats && oldest.hasNext()) {
            floats -= oldest.next().getValue().length;
            oldest.remove();
        }
    }

    /** Wie viele Sätze gerade gemerkt sind (Tests). */
    synchronized int size() {
        return vectors.size();
    }

    private static String key(String model, String sentence) {
        return Objects.requireNonNull(model, "model") + '\n' + Objects.requireNonNull(sentence, "sentence");
    }
}
