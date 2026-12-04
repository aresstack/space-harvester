package com.aresstack.spaceharvester.deck.metadata;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Eine OpenMetadata-Sitzung des Command Deck: Zustand der Verbindung und der Katalog zum Lesen. Fehlt beim Lesen die
 * Anmeldung, wechselt die Sitzung nach {@link MetadataState#LOGIN_REQUIRED}, und die Oberfläche bietet das erneute
 * Anmelden an. Aufbau wie {@code SqlLabSession}, ohne Ausführen.
 */
public final class MetadataSession {

    private final String id;
    private final MetadataProfile profile;
    private final MetadataServer server;
    private final Executor background;
    private final List<Consumer<MetadataSession>> observers = new CopyOnWriteArrayList<>();
    private final Object connectLock = new Object();
    private final MetadataCatalog watchedCatalog = new WatchedCatalog();
    private volatile MetadataState state = MetadataState.CONNECTING;
    private volatile String failure;
    private volatile String step;
    private volatile MetadataConnection connection;
    /** Der laufende Verbindungsversuch; ein überholter Versuch (getrennt, neu verbunden) verwirft sein Ergebnis. */
    private Object attempt;
    private Thread connecting;

    MetadataSession(String id, MetadataProfile profile, MetadataServer server, Executor background) {
        this.id = id;
        this.profile = profile;
        this.server = server;
        this.background = background;
    }

    public String id() {
        return id;
    }

    public MetadataProfile profile() {
        return profile;
    }

    public MetadataState state() {
        return state;
    }

    /** Grund, solange die Sitzung im Zustand FAILED oder LOGIN_REQUIRED ist. */
    public Optional<String> failure() {
        MetadataState now = state;
        return now == MetadataState.FAILED || now == MetadataState.LOGIN_REQUIRED ? Optional.ofNullable(failure)
                : Optional.empty();
    }

    /** Was beim Verbinden gerade geschieht, solange verbunden wird. */
    public Optional<String> step() {
        return state == MetadataState.CONNECTING ? Optional.ofNullable(step) : Optional.empty();
    }

    /** Die Version des Servers, sobald verbunden; leer, wenn er keine nennt. */
    public String serverVersion() {
        MetadataConnection open = connection;
        return open == null ? "" : open.serverVersion();
    }

    /** Der Katalog zum Lesen, sobald verbunden. */
    public Optional<MetadataCatalog> catalog() {
        return connection == null ? Optional.empty() : Optional.of(watchedCatalog);
    }

    /** Meldet jede Änderung des Zustands, im Thread der Änderung. */
    public void observe(Consumer<MetadataSession> observer) {
        observers.add(Objects.requireNonNull(observer, "observer"));
    }

    /**
     * Verbindet neu, mit neuer Anmeldung: nach einem Fehler, nach abgelaufener Anmeldung oder nach dem Trennen. Die
     * Sitzung bleibt dieselbe. Während verbunden wird, geschieht nichts.
     */
    public void reconnect() {
        synchronized (connectLock) {
            if (attempt != null) {
                return;
            }
        }
        release();
        connect();
    }

    /**
     * Trennt; danach liefert die Sitzung keinen Katalog mehr. Ein laufendes Verbinden bricht ab; eine Verbindung,
     * die danach noch zustande kommt, wird geschlossen und nie gezeigt.
     */
    public void disconnect() {
        synchronized (connectLock) {
            attempt = null;
            if (connecting != null) {
                connecting.interrupt();
            }
        }
        release();
        if (state != MetadataState.FAILED) {
            change(MetadataState.DISCONNECTED, null);
        }
    }

    /** Verbindet im Hintergrund. */
    void connect() {
        Object mine = new Object();
        synchronized (connectLock) {
            attempt = mine;
        }
        step = null;
        change(MetadataState.CONNECTING, null);
        background.execute(() -> connect(mine));
    }

    private void connect(Object mine) {
        synchronized (connectLock) {
            if (attempt != mine) {
                return;
            }
            connecting = Thread.currentThread();
        }
        MetadataConnection open = null;
        Exception problem = null;
        try {
            open = server.connect(profile, hint -> {
                step = hint;
                changed();
            });
        } catch (IOException | RuntimeException e) {
            problem = e;
        }
        boolean current;
        synchronized (connectLock) {
            current = attempt == mine;
            if (current) {
                attempt = null;
                // Wie in SqlLabSession: Das Ergebnis gilt unter derselben Sperre, unter der das Trennen den Versuch
                // verwirft. Entweder ist er schon verworfen (dann wird unten geschlossen), oder das Trennen findet die
                // Verbindung vor und schließt sie.
                if (problem == null) {
                    connection = open;
                    state = MetadataState.CONNECTED;
                    failure = null;
                } else {
                    state = MetadataState.FAILED;
                    failure = MetadataSessions.describe(problem);
                }
            }
            connecting = null;
            // Ein Abbruch, der diesen Thread unterbrochen hat, soll die nächste Aufgabe des Threads nicht treffen.
            Thread.interrupted();
        }
        if (open != null && (!current || problem != null)) {
            open.close();
        }
        if (current) {
            changed();
        }
    }

    private void release() {
        MetadataConnection open = connection;
        connection = null;
        if (open != null) {
            open.close();
        }
    }

    private void change(MetadataState next, String reason) {
        state = next;
        failure = reason;
        changed();
    }

    private void noticed(MetadataException problem) {
        if (problem.reason() == MetadataException.Reason.LOGIN_REQUIRED && state == MetadataState.CONNECTED) {
            change(MetadataState.LOGIN_REQUIRED, problem.getMessage());
        }
    }

    private void changed() {
        observers.forEach(observer -> observer.accept(this));
    }

    /** Ein Aufruf des Katalogs. */
    @FunctionalInterface
    private interface Reading<T> {
        T from(MetadataCatalog catalog) throws IOException;
    }

    /** Der Katalog der offenen Verbindung: liest nur und meldet der Sitzung, wenn die Anmeldung fehlt. */
    private final class WatchedCatalog implements MetadataCatalog {

        private <T> T read(Reading<T> reading) throws IOException {
            MetadataConnection open = connection;
            if (open == null) {
                throw new MetadataException(MetadataException.Reason.UNREACHABLE, "Nicht verbunden");
            }
            try {
                return reading.from(open.catalog());
            } catch (MetadataException e) {
                noticed(e);
                throw e;
            }
        }

        @Override
        public MetadataPage<MetadataAsset> list(MetadataEntityType type, Map<String, String> filters, String after)
                throws IOException {
            return read(catalog -> catalog.list(type, filters, after));
        }

        @Override
        public MetadataAsset asset(MetadataEntityType type, String fqn) throws IOException {
            return read(catalog -> catalog.asset(type, fqn));
        }

        @Override
        public MetadataTableDetails table(String fqn) throws IOException {
            return read(catalog -> catalog.table(fqn));
        }

        @Override
        public String entityJson(MetadataEntityType type, String fqn) throws IOException {
            return read(catalog -> catalog.entityJson(type, fqn));
        }

        @Override
        public String lineageJson(MetadataEntityType type, String fqn, int upstream, int downstream)
                throws IOException {
            return read(catalog -> catalog.lineageJson(type, fqn, upstream, downstream));
        }

        @Override
        public String versionsJson(MetadataEntityType type, String id) throws IOException {
            return read(catalog -> catalog.versionsJson(type, id));
        }

        @Override
        public List<MetadataAsset> searchTables(String text, int limit) throws IOException {
            return read(catalog -> catalog.searchTables(text, limit));
        }
    }
}
