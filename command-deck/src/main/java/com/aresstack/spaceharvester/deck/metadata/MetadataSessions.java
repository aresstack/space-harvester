package com.aresstack.spaceharvester.deck.metadata;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Anwendungsfall „OpenMetadata-Sitzungen“ des Command Deck: verbinden, auflisten, trennen. Eine Sitzung entsteht nur
 * auf ausdrücklichen Wunsch (Klick auf den Bereich oder „Neue Verbindung“) und überlebt jeden Wechsel von Bereich und
 * Perspektive. Aufbau wie {@code SqlLabSessions}.
 */
public final class MetadataSessions {

    private final MetadataServer server;
    private final Executor background;
    private final List<MetadataSession> sessions = new CopyOnWriteArrayList<>();
    private final List<Consumer<MetadataSession>> openedObservers = new CopyOnWriteArrayList<>();
    private final AtomicInteger counter = new AtomicInteger();

    public MetadataSessions(MetadataServer server, Executor background) {
        this.server = Objects.requireNonNull(server, "server");
        this.background = Objects.requireNonNull(background, "background");
    }

    /** Verbindet im Hintergrund; die Sitzung wird sofort gemeldet (CONNECTING). */
    public MetadataSession open(MetadataProfile profile) {
        Objects.requireNonNull(profile, "profile");
        MetadataSession session = new MetadataSession("metadata-" + counter.incrementAndGet(), profile, server,
                background);
        sessions.add(session);
        openedObservers.forEach(observer -> observer.accept(session));
        session.connect();
        return session;
    }

    /** Die Anmeldeverfahren, die der Server anbietet; das erste ist die Vorgabe. */
    public List<MetadataLogin> logins() {
        return server.logins();
    }

    public List<MetadataSession> all() {
        return List.copyOf(sessions);
    }

    public void close(MetadataSession session) {
        session.disconnect();
        sessions.remove(session);
    }

    public void closeAll() {
        sessions.forEach(MetadataSession::disconnect);
    }

    public void onOpened(Consumer<MetadataSession> observer) {
        openedObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** Ein lesbarer Grund: die Meldung, bei fremden Fehlern mit ihrer Art davor. */
    public static String describe(Throwable error) {
        Throwable cause = error;
        while (!(cause instanceof MetadataException) && cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage() == null || cause.getMessage().isBlank()
                ? cause.getClass().getSimpleName() : cause.getMessage();
        return cause instanceof java.io.IOException || cause instanceof IllegalStateException
                ? message : cause.getClass().getSimpleName() + ": " + message;
    }
}
