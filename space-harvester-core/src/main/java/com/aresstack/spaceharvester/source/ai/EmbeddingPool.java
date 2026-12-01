package com.aresstack.spaceharvester.source.ai;

import com.aresstack.enterpriseai.embedding.api.EmbeddingBatch;
import com.aresstack.enterpriseai.embedding.api.EmbeddingException;
import com.aresstack.enterpriseai.embedding.api.EmbeddingFailureKind;
import com.aresstack.enterpriseai.embedding.openai.EmbeddingInputMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.BiFunction;
import com.aresstack.spaceharvester.ai.AiServiceSettings;

/**
 * Die Embedding-Anfragen der Aufbereitung (Angelo 30.11.2026: „Warum dauert das so lange?“). Der unveränderte
 * {@code OpenAiCompatibleEmbeddingAdapter} schickt im Standard je Text eine Anfrage und von einem Adapter nur eine zur
 * Zeit; die KI-Aufbereitung einer Seite schickte so Hunderte Anfragen streng nacheinander, gleich was {@code ai.parallel}
 * sagt.
 *
 * <ul>
 *   <li><b>Gleichzeitig:</b> {@code parallel} Plätze ({@code ai.parallel}), je Platz ein eigener Adapter mit seiner
 *       Spur. Ein Aufruf belegt einen Platz, bis seine Anfragen beantwortet sind; mehr als {@code parallel} Anfragen der
 *       Aufbereitung sind nie unterwegs.</li>
 *   <li><b>Gebündelt:</b> Ein OpenAI-kompatibler Endpunkt nimmt {@code "input": [...]}. Ob dieser es tut, prüft der
 *       erste Aufruf mit mindestens zwei verschiedenen Texten, allein und vor allen anderen: Liefert der Dienst je Text
 *       einen eigenen Vektor, gehen ab dann bis zu {@code ai.embedding-batch} Texte je Anfrage hinaus. Lehnt er die Liste ab
 *       ({@code REJECTED}), liefert die falsche Anzahl oder für alle Texte denselben Vektor, bleibt es bei einem Text je
 *       Anfrage wie bisher; der Aufruf wird dann sofort einzeln wiederholt. Ein Netz- oder Dienstfehler entscheidet
 *       nichts: Der nächste Aufruf prüft erneut.</li>
 * </ul>
 * <b>Freigabe:</b> Unmittelbar bevor eine Anfrage hinausgeht, also nach dem Warten auf einen Platz oder auf die
 * Prüfung der Form, fragt der Pool {@code beforeSend}; wirft es, geht nichts hinaus (ADR 0015: eine vor dem Entzug der
 * Freigabe eingereihte Berechnung schickt danach nichts mehr an den Dienst).
 * <p>Suchanfragen gehen über einen eigenen Adapter außerhalb der Plätze und warten so nie hinter der Aufbereitung; die
 * offene Ansicht behält ihren Vorrang über {@code Foreground} beim Aufrufer.
 */
final class EmbeddingPool {

    private static final System.Logger LOG = System.getLogger(EmbeddingPool.class.getName());

    /** Ob der Endpunkt Listen annimmt: noch offen, ja oder nein. */
    enum Mode { UNKNOWN, ARRAY, SINGLE }

    /** Ein Adapter je Platz und Form; {@code (Form, Platz)} → Port. */
    private final BiFunction<EmbeddingInputMode, Integer, Port> ports;
    private final Port[] singles;
    private final Port[] arrays;
    private final BlockingQueue<Integer> free;
    private final Runnable beforeSend;
    private final Object probing = new Object();
    private volatile Mode mode = Mode.UNKNOWN;
    private final int batch;

    /** Was der Pool von einem Adapter braucht. */
    interface Port {
        EmbeddingBatch embed(List<String> texts);
    }

    EmbeddingPool(int parallel, BiFunction<EmbeddingInputMode, Integer, Port> ports) {
        this(parallel, AiServiceSettings.DEFAULT_EMBEDDING_BATCH, ports, () -> { });
    }

    /** Wie oben; {@code beforeSend} läuft unmittelbar vor jeder Anfrage und verhindert sie, wenn es wirft. */
    EmbeddingPool(int parallel, BiFunction<EmbeddingInputMode, Integer, Port> ports, Runnable beforeSend) {
        this(parallel, AiServiceSettings.DEFAULT_EMBEDDING_BATCH, ports, beforeSend);
    }

    /**
     * Wie oben; {@code batch} Texte je gebündelter Anfrage ({@code ai.embedding-batch}), {@code beforeSend} läuft
     * unmittelbar vor jeder Anfrage und verhindert sie, wenn es wirft.
     */
    EmbeddingPool(int parallel, int batch, BiFunction<EmbeddingInputMode, Integer, Port> ports, Runnable beforeSend) {
        this.batch = batch;
        this.beforeSend = Objects.requireNonNull(beforeSend, "beforeSend");
        if (parallel < 1) {
            throw new IllegalArgumentException("parallel muss mindestens 1 sein");
        }
        this.ports = Objects.requireNonNull(ports, "ports");
        this.singles = new Port[parallel];
        this.arrays = new Port[parallel];
        this.free = new ArrayBlockingQueue<>(parallel);
        for (int i = 0; i < parallel; i++) {
            free.add(i);
        }
    }

    Mode mode() {
        return mode;
    }

    /** Bettet die Texte auf einem freien Platz ein; wartet, bis einer frei ist. */
    EmbeddingBatch embed(List<String> texts) {
        int slot;
        try {
            slot = free.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EmbeddingException(EmbeddingFailureKind.UNAVAILABLE, "embedding request interrupted", e);
        }
        try {
            Mode now = mode;
            if (now == Mode.UNKNOWN && probeable(texts)) {
                synchronized (probing) {
                    now = mode;
                    if (now == Mode.UNKNOWN) {
                        beforeSend.run();
                        return probe(slot, texts);
                    }
                }
            }
            beforeSend.run();
            return port(now == Mode.ARRAY ? EmbeddingInputMode.ARRAY_UNVERIFIED : EmbeddingInputMode.SINGLE_STRING,
                    slot).embed(texts);
        } finally {
            free.add(slot);
        }
    }

    /** Der erste Aufruf mit mehreren verschiedenen Texten: als Liste, und je nach Antwort die Form für alle. */
    private EmbeddingBatch probe(int slot, List<String> texts) {
        EmbeddingBatch batch;
        try {
            batch = port(EmbeddingInputMode.ARRAY_UNVERIFIED, slot).embed(texts);
        } catch (EmbeddingException e) {
            // Ein zu langer Text sagt nichts über Listen (Angelo 01.12.2026); der nächste Aufruf prüft erneut.
            if (e.kind() != EmbeddingFailureKind.REJECTED && e.kind() != EmbeddingFailureKind.INVALID_RESPONSE
                    || ContextFit.tooLong(e)) {
                throw e;
            }
            return single(slot, texts, e.kind().name());
        }
        if (allEqual(batch)) {
            return single(slot, texts, "gleicher Vektor für verschiedene Texte");
        }
        mode = Mode.ARRAY;
        LOG.log(System.Logger.Level.INFO, "Embedding-Dienst nimmt Listen an: bis zu {0} Texte je Anfrage, {1} "
                + "Anfragen zugleich", batch, singles.length);
        return batch;
    }

    private EmbeddingBatch single(int slot, List<String> texts, String reason) {
        mode = Mode.SINGLE;
        LOG.log(System.Logger.Level.INFO, "Embedding-Dienst nimmt keine Listen an ({0}): ein Text je Anfrage, {1} "
                + "Anfragen zugleich", reason, singles.length);
        return port(EmbeddingInputMode.SINGLE_STRING, slot).embed(texts);
    }

    private synchronized Port port(EmbeddingInputMode form, int slot) {
        Port[] ports = form == EmbeddingInputMode.ARRAY_UNVERIFIED ? arrays : singles;
        if (ports[slot] == null) {
            ports[slot] = this.ports.apply(form, slot);
        }
        return ports[slot];
    }

    private static boolean probeable(List<String> texts) {
        return new HashSet<>(texts).size() >= 2;
    }

    /** Ob der Dienst für alle Texte denselben Vektor geliefert hat (dann bettete er nicht je Text ein). */
    private static boolean allEqual(EmbeddingBatch batch) {
        List<float[]> vectors = new ArrayList<>(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            vectors.add(batch.get(i).values());
        }
        return vectors.size() >= 2 && vectors.stream().allMatch(vector -> Arrays.equals(vector, vectors.get(0)));
    }
}
