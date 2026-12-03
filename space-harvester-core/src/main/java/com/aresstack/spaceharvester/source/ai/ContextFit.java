package com.aresstack.spaceharvester.source.ai;

import com.aresstack.enterpriseai.embedding.api.EmbeddingException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Bringt jeden Text unter die Kontextlänge des Embedding-Modells (Angelo 01.12.2026, PowerShell-Test: HTTP 400
 * {@code context_length_exceeded}, „962 Tokens … Kontextlänge des Modells von 512 Tokens“). Die Grenze steht nirgends
 * fest: Lehnt der Dienst einen Text als zu lang ab, wird er an einer Wortgrenze halbiert, beide Hälften werden
 * eingebettet und ihre Vektoren nach Textlänge gemittelt (und wieder auf Länge 1 gebracht, wenn das Modell
 * normierte Vektoren liefert). Die kürzeste abgelehnte Länge merkt sich die Instanz; längere Texte werden danach
 * gleich geteilt, statt erneut abgelehnt zu werden. Gilt für Satz-, Abschnitts- und Suchtexte.
 */
final class ContextFit {

    private static final System.Logger LOG = System.getLogger(ContextFit.class.getName());

    /** Fehlercode OpenAI-kompatibler Dienste für zu lange Eingaben, vom Adapter in die Meldung übernommen. */
    static final String CONTEXT_LENGTH_EXCEEDED = "context_length_exceeded";

    /** Abweichung von 1, bis zu der Teilvektoren als normiert gelten. */
    private static final double UNIT_TOLERANCE = 1e-3;

    /** Kürzeste Zeichenzahl, die der Dienst als zu lang abgelehnt hat. */
    private final AtomicInteger tooLong = new AtomicInteger(Integer.MAX_VALUE);
    private final AtomicInteger reported = new AtomicInteger();

    /** Je Text ein Vektor; zu lange Texte werden geteilt und ihre Teilvektoren gemittelt. */
    List<float[]> embed(List<String> texts, Function<List<String>, List<float[]>> call) {
        boolean fits = texts.stream().allMatch(text -> text.length() < tooLong.get());
        if (fits) {
            try {
                return call.apply(texts);
            } catch (RuntimeException e) {
                if (!tooLong(e)) {
                    throw e;
                }
                if (texts.size() == 1) {
                    remember(texts.get(0).length());
                }
            }
        }
        if (texts.size() == 1) {
            return List.of(split(texts.get(0), call));
        }
        // Gemischt: was passt, gebündelt; zu Langes einzeln, damit ein Text nicht die übrigen aufhält.
        List<float[]> result = new ArrayList<>(Collections.nCopies(texts.size(), null));
        List<String> fitting = new ArrayList<>();
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            if (texts.get(i).length() < tooLong.get()) {
                fitting.add(texts.get(i));
                at.add(i);
            } else {
                result.set(i, embed(List.of(texts.get(i)), call).get(0));
            }
        }
        if (!fitting.isEmpty()) {
            List<float[]> vectors = fitting.size() == texts.size() ? singly(fitting, call) : embed(fitting, call);
            for (int i = 0; i < at.size(); i++) {
                result.set(at.get(i), vectors.get(i));
            }
        }
        return result;
    }

    /** Alle passten der Länge nach, die Liste wurde trotzdem abgelehnt: jeden Text einzeln. */
    private List<float[]> singly(List<String> texts, Function<List<String>, List<float[]>> call) {
        List<float[]> result = new ArrayList<>(texts.size());
        for (String text : texts) {
            result.add(embed(List.of(text), call).get(0));
        }
        return result;
    }

    private float[] split(String text, Function<List<String>, List<float[]>> call) {
        if (text.length() < 2) {
            throw new IllegalStateException("Text lässt sich nicht weiter teilen");
        }
        int cut = cut(text);
        String left = text.substring(0, cut);
        String right = text.substring(cut);
        float[] a = embed(List.of(left), call).get(0);
        float[] b = embed(List.of(right), call).get(0);
        return mean(a, left.length(), b, right.length());
    }

    /** Teilt nahe der Mitte an einem Leerraum, sonst genau in der Mitte. */
    static int cut(String text) {
        int middle = text.length() / 2;
        for (int offset = 0; offset < middle; offset++) {
            if (Character.isWhitespace(text.charAt(middle - offset))) {
                return Math.max(1, middle - offset);
            }
            if (middle + offset < text.length() && Character.isWhitespace(text.charAt(middle + offset))) {
                return middle + offset;
            }
        }
        return middle;
    }

    static float[] mean(float[] a, int weightA, float[] b, int weightB) {
        if (a.length != b.length) {
            return a.clone();
        }
        double total = (double) weightA + weightB;
        float[] mean = new float[a.length];
        for (int i = 0; i < a.length; i++) {
            mean[i] = (float) ((a[i] * (double) weightA + b[i] * (double) weightB) / total);
        }
        if (unit(a) && unit(b)) {
            double norm = Math.sqrt(squares(mean));
            if (norm > 0) {
                for (int i = 0; i < mean.length; i++) {
                    mean[i] = (float) (mean[i] / norm);
                }
            }
        }
        return mean;
    }

    private static boolean unit(float[] vector) {
        return Math.abs(Math.sqrt(squares(vector)) - 1) < UNIT_TOLERANCE;
    }

    private static double squares(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += (double) v * v;
        }
        return sum;
    }

    private void remember(int length) {
        int before = tooLong.getAndAccumulate(length, Math::min);
        if (length < before && reported.getAndIncrement() == 0) {
            LOG.log(System.Logger.Level.INFO, "Embedding-Modell lehnt Texte ab {0} Zeichen als zu lang ab "
                    + "(context_length_exceeded); längere Texte werden geteilt", length);
        }
    }

    /** Ob der Dienst die Eingabe als zu lang abgelehnt hat (Code in der Meldung des Adapters). */
    static boolean tooLong(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable each = failure; each != null && seen.add(each); each = each.getCause()) {
            if (each instanceof EmbeddingException && each.getMessage() != null
                    && each.getMessage().contains(CONTEXT_LENGTH_EXCEEDED)) {
                return true;
            }
        }
        return false;
    }
}
