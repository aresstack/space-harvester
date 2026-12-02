package com.aresstack.spaceharvester.mainframe.diagram;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Stellt die KI-Fragen eines Diagramms gleichzeitig statt nacheinander (Angelo 28.11.2026) und nach dem ersten
 * Zeichnen statt davor (Angelo 30.11.2026): In der ersten Runde sammelt er jede Frage und antwortet nichts
 * ({@code null}), das Diagramm steht sofort mit Blöcken und Nummern. {@link #run} stellt die Fragen dann, höchstens
 * {@link BlockLabelSummarizer#parallel()} auf einmal, die der Knoten zuerst, die der Nutzer gerade sieht. Jede weitere
 * Runde antwortet aus den bis dahin gekommenen Antworten; was noch fehlt, ist offen ({@link #open}).
 */
final class ParallelLabels implements BlockLabelSummarizer {

    private enum Style { LABEL, SENTENCE, DETAILS }

    private record Question(Style style, String code, int maxLength, String purpose) {
    }

    private final BlockLabelSummarizer target;
    /** Alle Fragen in der Reihenfolge des Zeichnens; zugleich die Warteschlange. */
    private final Set<Question> asked = new LinkedHashSet<>();
    /** Schon an einen Faden vergeben. */
    private final Set<Question> taken = new HashSet<>();
    /** Zu welchen Knoten eine Frage gehört (dieselbe Frage kann mehrere Knoten beschriften). */
    private final Map<Question, Set<String>> nodes = new ConcurrentHashMap<>();
    private final Map<Question, String> answers = new ConcurrentHashMap<>();
    private volatile boolean collecting = true;
    private volatile boolean finished;
    private volatile boolean cancelled;

    private final SourceDiagrams.Progress progress;

    ParallelLabels(BlockLabelSummarizer target) {
        this(target, null);
    }

    /** @param progress hört nach jeder Antwort, wie viele von allen Fragen beantwortet sind; darf {@code null} sein */
    ParallelLabels(BlockLabelSummarizer target, SourceDiagrams.Progress progress) {
        this.target = target;
        this.progress = progress;
    }

    @Override
    public boolean enabled() {
        return collecting || on();
    }

    @Override
    public int parallel() {
        return target.parallel();
    }

    @Override
    public String summarize(String code, int maxLength, String purpose) {
        return answer(null, new Question(Style.LABEL, code, maxLength, purpose));
    }

    @Override
    public String explain(String code, int maxLength, String purpose) {
        return answer(null, new Question(Style.SENTENCE, code, maxLength, purpose));
    }

    @Override
    public String describe(String code, int maxLength, String purpose) {
        return answer(null, new Question(Style.DETAILS, code, maxLength, purpose));
    }

    /** Wie {@link #summarize} oder {@link #explain} für den Knoten {@code node} ({@code null} = keiner). */
    String ask(String node, boolean sentence, String code, int maxLength, String purpose) {
        return answer(node, new Question(sentence ? Style.SENTENCE : Style.LABEL, code, maxLength, purpose));
    }

    /** Ob die Antwort auf diese Frage noch kommt: gestellt oder vorgemerkt, aber noch nicht beantwortet. */
    boolean open(boolean sentence, String code, int maxLength, String purpose) {
        Question question = new Question(sentence ? Style.SENTENCE : Style.LABEL, code, maxLength, purpose);
        return !finished && !answers.containsKey(question) && enabled();
    }

    /** Ob es überhaupt Fragen gibt. */
    boolean any() {
        synchronized (asked) {
            return !asked.isEmpty();
        }
    }

    private String answer(String node, Question question) {
        if (node != null) {
            nodes.computeIfAbsent(question, key -> ConcurrentHashMap.newKeySet()).add(node);
        }
        String answer = answers.get(question);
        if (answer != null) {
            return answer.isEmpty() ? null : answer;
        }
        if (!finished) {
            // Noch nicht dran: vormerken (eine Frage, die erst in einer späteren Runde auftaucht, kommt hinten an)
            synchronized (asked) {
                asked.add(question);
            }
            return null;
        }
        return on() ? ask(question) : null;
    }

    /** Stellt alle gesammelten Fragen gleichzeitig und wartet auf alle; danach antwortet er aus den Antworten. */
    void askAll() {
        run(null, null);
    }

    /**
     * Stellt die gesammelten Fragen, höchstens {@link #parallel()} gleichzeitig, und kehrt zurück, wenn alle
     * beantwortet sind oder {@link #cancel()} gerufen wurde.
     *
     * @param preferred die Knoten, die der Nutzer gerade sieht; ihre Fragen kommen zuerst dran. Wird vor jeder Frage
     *                  neu gelesen, aus den Fäden der KI; darf {@code null} sein
     * @param answered  nach jeder Antwort (aus einem Faden der KI); darf {@code null} sein
     */
    void run(Supplier<? extends Collection<String>> preferred, Runnable answered) {
        collecting = false;
        int total;
        synchronized (asked) {
            total = asked.size();
        }
        if (total == 0) {
            finished = true;
            return;
        }
        int threads = Math.max(1, Math.min(parallel(), total));
        ExecutorService pool = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "diagramm-ki");
            thread.setDaemon(true);
            return thread;
        });
        workers = pool;
        if (cancelled) {
            pool.shutdownNow();
        }
        try {
            AtomicInteger done = new AtomicInteger();
            tell(0, total);
            List<Callable<Void>> workers = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                workers.add(() -> {
                    Question question;
                    // Ausgeschaltet oder abgebrochen während der Arbeit: keine weiteren Fragen
                    while (!cancelled && on() && (question = next(preferred)) != null) {
                        String answer = ask(question);
                        answers.put(question, answer == null ? "" : answer);
                        tell(done.incrementAndGet(), total());
                        if (answered != null && !cancelled) {
                            try {
                                answered.run();
                            } catch (RuntimeException ignored) {
                                // wer zuhört, darf die Fragen nicht aufhalten
                            }
                        }
                    }
                    return null;
                });
            }
            for (Future<Void> worker : pool.invokeAll(workers)) {
                try {
                    worker.get();
                } catch (java.util.concurrent.ExecutionException ignored) {
                    // eine gescheiterte Frage lässt die einfache Beschriftung stehen
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            finished = true;
            pool.shutdownNow();
        }
    }

    /**
     * Hört auf: keine weiteren Fragen; eine laufende Frage und das Warten auf einen nicht erreichbaren Dienst werden
     * unterbrochen (die Beschriftung wiederholt sonst ohne Ende), ihre Antwort meldet niemand mehr.
     */
    void cancel() {
        cancelled = true;
        ExecutorService running = workers;
        if (running != null) {
            running.shutdownNow();
        }
    }

    /** Die Fäden der laufenden Fragen, {@code null} vor {@link #run}. */
    private volatile ExecutorService workers;

    private int total() {
        synchronized (asked) {
            return asked.size();
        }
    }

    /** Die nächste Frage: die erste eines Knotens, den der Nutzer sieht, sonst die erste in Zeichenreihenfolge. */
    private Question next(Supplier<? extends Collection<String>> preferred) {
        Collection<String> visible = visible(preferred);
        synchronized (asked) {
            Question first = null;
            for (Question question : asked) {
                if (taken.contains(question)) {
                    continue;
                }
                if (first == null) {
                    first = question;
                    if (visible.isEmpty()) {
                        break;
                    }
                }
                if (!Collections.disjoint(nodes.getOrDefault(question, Set.of()), visible)) {
                    first = question;
                    break;
                }
            }
            if (first != null) {
                taken.add(first);
            }
            return first;
        }
    }

    private static Collection<String> visible(Supplier<? extends Collection<String>> preferred) {
        if (preferred == null) {
            return List.of();
        }
        try {
            Collection<String> visible = preferred.get();
            return visible == null ? List.of() : visible;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private void tell(int done, int total) {
        if (progress != null) {
            try {
                progress.answered(done, total);
            } catch (RuntimeException ignored) {
                // die Anzeige des Fortschritts darf die Fragen nicht aufhalten
            }
        }
    }

    private boolean on() {
        try {
            return target.enabled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private String ask(Question question) {
        try {
            return switch (question.style()) {
                case LABEL -> target.summarize(question.code(), question.maxLength(), question.purpose());
                case SENTENCE -> target.explain(question.code(), question.maxLength(), question.purpose());
                case DETAILS -> target.describe(question.code(), question.maxLength(), question.purpose());
            };
        } catch (RuntimeException e) {
            return null;
        }
    }
}
