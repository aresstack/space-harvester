package com.aresstack.spaceharvester.ai;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Ein {@link AiChat}, der vorübergehende Fehler (keine Verbindung, Zeit abgelaufen, Dienst überlastet oder mit 5xx)
 * nie als Ende meldet, sondern dieselbe Anfrage unbegrenzt wiederholt, mit verdoppelter Wartezeit bis
 * {@link ModelRetry#MAX_BACKOFF_MILLIS} (Angelo 30.11.2026: „KI-Fehler nie abbrechen, exponentiell bis Maximalwert
 * unbegrenzt wiederholen“; 02.12.2026: {@code SocketTimeoutException} im Chat). Vor jeder Wartezeit erfährt der Hörer
 * Grund und Dauer ({@link Listener#retrying}), damit die Oberfläche „neuer Versuch in N s“ zeigt; kam vor dem Fehler
 * schon Text, beginnt der neue Versuch von vorn ({@link Listener#restarted}). Ein Abbruch wirkt jederzeit, auch
 * während der Wartezeit, und endet mit genau einem {@code cancelled}. Andere Fehler (abgelehnte Anfrage, Anmeldung,
 * leere Antwort) gehen sofort weiter, denn dieselbe Anfrage gäbe dasselbe Ergebnis.
 *
 * <p>Gewartet wird auf einem Zeitgeber, nie auf dem Faden des Aufrufers oder des Adapters.
 */
public final class RetryingAiChat implements AiChat {

    private static final System.Logger LOG = System.getLogger(RetryingAiChat.class.getName());

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(work -> {
        Thread thread = new Thread(work, "ai-chat-retry");
        thread.setDaemon(true);
        return thread;
    });

    private final AiChat delegate;
    private final LongSupplier firstBackoffMillis;

    RetryingAiChat(AiChat delegate, LongSupplier firstBackoffMillis) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.firstBackoffMillis = Objects.requireNonNull(firstBackoffMillis, "firstBackoffMillis");
    }

    /** {@code chat} mit Wiederholung; schon wiederholende Chats bleiben, wie sie sind. */
    public static AiChat of(AiChat chat) {
        if (chat instanceof RetryingAiChat) {
            return chat;
        }
        return new RetryingAiChat(chat, () -> ModelRetry.defaultBackoffMillis);
    }

    /** Ob Warten hilft: keine Verbindung, Dienst überlastet oder mit Fehler (5xx), Schlüssel kurz nicht lesbar. */
    public static boolean transientFailure(AiChatException error) {
        return switch (error.kind()) {
            case TRANSPORT, RATE_LIMITED, PROVIDER_ERROR, CREDENTIALS_UNAVAILABLE -> true;
            default -> false;
        };
    }

    @Override
    public Task stream(Request request, Listener listener) {
        Run run = new Run(request, Objects.requireNonNull(listener, "listener"));
        run.attempt();
        return run::cancel;
    }

    /** Eine Anfrage über alle ihre Versuche; genau ein Abschluss an den Hörer. */
    private final class Run {

        private final Request request;
        private final Listener listener;
        private int failed;
        private boolean done;
        private boolean cancelRequested;
        private Task current;
        private ScheduledFuture<?> pending;

        Run(Request request, Listener listener) {
            this.request = request;
            this.listener = listener;
        }

        void attempt() {
            AtomicBoolean shown = new AtomicBoolean();
            Task task = delegate.stream(request, new Listener() {
                @Override
                public void delta(String text) {
                    if (open()) {
                        shown.set(true);
                        listener.delta(text);
                    }
                }

                @Override
                public void reasoning(String text) {
                    if (open()) {
                        shown.set(true);
                        listener.reasoning(text);
                    }
                }

                @Override
                public void loading() {
                    if (open()) {
                        listener.loading();
                    }
                }

                @Override
                public void measured(int promptTokens) {
                    if (open()) {
                        listener.measured(promptTokens);
                    }
                }

                @Override
                public void completed(String text) {
                    finish(() -> listener.completed(text));
                }

                @Override
                public void toolCalls(String text, List<ToolCall> calls) {
                    finish(() -> listener.toolCalls(text, calls));
                }

                @Override
                public void cancelled() {
                    finish(listener::cancelled);
                }

                @Override
                public void failed(AiChatException error) {
                    if (!transientFailure(error)) {
                        finish(() -> listener.failed(error));
                        return;
                    }
                    retryLater(error, shown.get());
                }
            });
            boolean cancelNow;
            synchronized (this) {
                current = task;
                cancelNow = cancelRequested && !done;
            }
            if (cancelNow) {
                task.cancel();
            }
        }

        private void retryLater(AiChatException error, boolean shown) {
            long wait;
            synchronized (this) {
                if (done) {
                    return;
                }
                if (cancelRequested) {
                    done = true;
                    wait = -1;
                } else {
                    wait = ModelRetry.backoffMillis(failed, firstBackoffMillis.getAsLong());
                    failed++;
                }
            }
            if (wait < 0) {
                listener.cancelled();
                return;
            }
            // Nur die Art ins Log, nie Text, Antwort oder Schlüssel.
            LOG.log(System.Logger.Level.WARNING, "Chat-Anfrage gescheitert (" + error.kind() + "), neuer Versuch in "
                    + wait + " ms");
            if (shown) {
                listener.restarted();
            }
            listener.retrying(new Retry(error.getMessage(), wait));
            synchronized (this) {
                if (done) {
                    return;
                }
                if (!cancelRequested) {
                    pending = TIMER.schedule(this::again, wait, TimeUnit.MILLISECONDS);
                    return;
                }
                done = true;
            }
            listener.cancelled();
        }

        private void again() {
            boolean cancelled;
            synchronized (this) {
                if (done) {
                    return;
                }
                pending = null;
                cancelled = cancelRequested;
                done = cancelled;
            }
            if (cancelled) {
                listener.cancelled();
                return;
            }
            listener.retrying(null);
            attempt();
        }

        void cancel() {
            Task task;
            boolean waiting;
            synchronized (this) {
                if (done || cancelRequested) {
                    return;
                }
                cancelRequested = true;
                waiting = pending != null && pending.cancel(false);
                if (waiting) {
                    done = true;
                }
                task = current;
            }
            if (waiting) {
                listener.cancelled();
            } else if (task != null) {
                task.cancel();
            }
        }

        private synchronized boolean open() {
            return !done;
        }

        private void finish(Runnable terminal) {
            synchronized (this) {
                if (done) {
                    return;
                }
                done = true;
            }
            terminal.run();
        }
    }
}
