package com.aresstack.spaceharvester.deck.sqllab;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Anwendungsfall „SQL-Lab-Sitzungen“ des Command Deck: verbinden, auflisten, trennen. Eine Sitzung entsteht nur auf
 * ausdrücklichen Wunsch (Klick auf den Bereich oder „Neue Verbindung“) und überlebt jeden Wechsel von Bereich und
 * Perspektive.
 */
public final class SqlLabSessions {

    private final SqlLabServer server;
    private final Executor background;
    private final UserActionCheck userAction;
    private final List<SqlLabSession> sessions = new CopyOnWriteArrayList<>();
    private final List<Consumer<SqlLabSession>> openedObservers = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();

    /**
     * @param userAction prüft für jede Ausführung, ob der Nutzer sie gerade auslöst ({@link SqlLabSession#run})
     */
    public SqlLabSessions(SqlLabServer server, Executor background, UserActionCheck userAction) {
        this.server = Objects.requireNonNull(server, "server");
        this.background = Objects.requireNonNull(background, "background");
        this.userAction = Objects.requireNonNull(userAction, "userAction");
    }

    /**
     * Verbindet im Hintergrund und liest dabei die Datenbankverbindungen. Die Sitzung wird sofort gemeldet
     * (CONNECTING).
     */
    public SqlLabSession open(SqlLabProfile profile) {
        Objects.requireNonNull(profile, "profile");
        SqlLabSession session = new SqlLabSession("sqllab-" + counter.incrementAndGet(), profile, server, background,
                userAction);
        sessions.add(session);
        openedObservers.forEach(observer -> observer.accept(session));
        session.connect();
        return session;
    }

    /** Die Anmeldeverfahren, die der Server anbietet; das erste ist die Vorgabe. */
    public List<SqlLabLogin> logins() {
        return server.logins();
    }

    public List<SqlLabSession> all() {
        return List.copyOf(sessions);
    }

    public void close(SqlLabSession session) {
        session.disconnect();
        sessions.remove(session);
    }

    public void closeAll() {
        sessions.forEach(SqlLabSession::disconnect);
    }

    public void onOpened(Consumer<SqlLabSession> observer) {
        openedObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** Ein lesbarer Grund: die Meldung, bei fremden Fehlern mit ihrer Art davor. */
    public static String describe(Throwable error) {
        Throwable cause = error;
        while (!(cause instanceof SqlLabException) && cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage() == null || cause.getMessage().isBlank()
                ? cause.getClass().getSimpleName() : cause.getMessage();
        return cause instanceof java.io.IOException || cause instanceof IllegalStateException
                ? message : cause.getClass().getSimpleName() + ": " + message;
    }
}
