package com.aresstack.spaceharvester.application.query;

import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.PageTextProjector;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.snapshot.SnapshotRepository;
import com.aresstack.spaceharvester.application.sources.PageMetadata;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Hält den {@link PageTextIndex} beim Ablegen von Seiten nach (#180): Lesetext aus dem ersten Projektor, der das Format
 * der Payload kennt; unveränderte Projektionen werden übersprungen, eine nicht mehr projizierbare Seite fällt aus dem
 * Index. Fehler bleiben hier: der Index ist neu aufbaubar und hält kein Ablegen und keinen Abgleich auf.
 */
public final class PageTextIndexing {

    private static final System.Logger LOG = System.getLogger(PageTextIndexing.class.getName());

    private final List<PageTextProjector> projectors;
    private final PageTextIndex index;
    private final LocalPageSections localSections;

    public PageTextIndexing(List<PageTextProjector> projectors, PageTextIndex index) {
        this(projectors, index, null);
    }

    public PageTextIndexing(List<PageTextProjector> projectors, PageTextIndex index, LocalPageSections localSections) {
        this.projectors = List.copyOf(projectors);
        this.index = Objects.requireNonNull(index, "index");
        this.localSections = localSections;
    }

    /** Der Index, den diese Indizierung füllt. */
    public PageTextIndex index() {
        return index;
    }

    /** @return ob die Seite neu indiziert wurde */
    public boolean index(PageSnapshot snapshot) {
        return index(snapshot, snapshot.metadata());
    }

    /**
     * Wie {@link #index(PageSnapshot)}, mit den aktuellen Kopfdaten: nach einer Umbenennung oder Verschiebung ohne neue
     * Version trägt die abgelegte Payload noch die alten, der Index soll Titel und Space der aktuellen führen.
     *
     * @return ob die Seite neu indiziert wurde
     */
    public boolean index(PageSnapshot snapshot, PageMetadata current) {
        return indexed(snapshot, current) == Indexed.WRITTEN;
    }

    /** Was {@link #indexed} mit einer Seite getan hat. */
    private enum Indexed {
        /** Neu in den Index geschrieben. */
        WRITTEN,
        /** Der Index führt schon diesen Stand. */
        UNCHANGED,
        /** Die Payload hat keinen Lesetext; die Seite steht nicht im Index. */
        WITHOUT_TEXT,
        /** Gescheitert; ein späterer Aufruf versucht es wieder. */
        FAILED
    }

    private Indexed indexed(PageSnapshot snapshot, PageMetadata current) {
        try {
            if (localSections != null && localSections.supports(snapshot)) {
                return localSections.index(snapshot, current, index) ? Indexed.WRITTEN : Indexed.UNCHANGED;
            }
            Optional<PageText> text = projection(snapshot);
            if (text.isEmpty()) {
                index.remove(snapshot.key());
                return Indexed.WITHOUT_TEXT;
            }
            // Titel und Space gehören zum Stand des Eintrags: ändern sie sich, wird neu indiziert.
            String input = entryState(text.get().inputSha256(), current);
            String mediaType = mediaType(snapshot, current);
            // Gleicher Stand, aber ohne oder mit anderem Medientyp (Einträge vor dem Artenfilter): einmal nachschreiben.
            if (index.inputSha256(snapshot.key()).filter(input::equals).isPresent()
                    && (mediaType == null || mediaType.isEmpty()
                    || index.mediaType(snapshot.key()).filter(mediaType::equals).isPresent())
                    && index.headingsKnown(snapshot.key())) {
                return Indexed.UNCHANGED;
            }
            index.put(new PageTextIndex.Entry(snapshot.key(), current.partitionKey(), current.title(),
                    text.get().text(), input, mediaType, 0,
                    text.get().sections().stream()
                            .map(section -> new PageTextIndex.Heading(section.heading(), section.start())).toList()));
            return Indexed.WRITTEN;
        } catch (RuntimeException e) {
            // Ohne Meldung: sie könnte Text der Seite enthalten.
            LOG.log(System.Logger.Level.WARNING, "Volltextindex einer Seite in {0} nicht aktualisiert ({1})",
                    snapshot.key().sourceId(), e.getClass().getName());
            return Indexed.FAILED;
        }
    }

    /**
     * Der Medientyp für die Art des Dokuments ({@link DocumentKind}): der von der Quelle gemeldete (#964, auch ohne
     * Dateiendung), sonst der der abgelegten Payload.
     */
    private static String mediaType(PageSnapshot snapshot, PageMetadata current) {
        String reported = current.attributes().get(PageMetadata.REMOTE_MEDIA_TYPE);
        return reported != null && !reported.isBlank() ? reported : snapshot.payload().mediaType();
    }

    /**
     * Version einer Seite im Cache für das Laden der Suchtreffer (ADR 0013): gleiche Version heißt nur dann „nichts zu
     * laden“, wenn auch der Volltextindex die Seite führt. Fehlt sie dort, etwa nach einem abgebrochenen Indizieren
     * oder einem neu aufgebauten Index, wird sie aus dem Cache nachindiziert. Maßgeblich ist die Version der
     * abgelegten Payload: Kopfdaten können neuer sein (Katalogabgleich ohne Inhaltsabruf, ADR 0014).
     *
     * <p>Die Payload liest nur das Nachindizieren (Angelo 03.12.2026: Die Suche hält nicht alles im Speicher). Die
     * Suche fragt hier je Treffer und Stapel; bis dahin las jede Frage den ganzen Snapshot, bei einer abgelegten Datei
     * das ganze Original, nur für seine Versionsnummer. Führt der Index die Seite, genügt {@code stored}; eine Payload
     * ohne Lesetext merkt sich {@link #withoutText}, damit sie nicht bei jeder Frage neu gelesen wird.
     *
     * @param stored    Stand des gespeicherten Snapshots ohne Payload ({@link SnapshotRepository#findStored})
     * @param snapshots der gespeicherte Snapshot mit Payload, nur zum Nachindizieren gelesen
     * @return die Version der Payload im Cache, leer, wenn die Seite dort fehlt oder ihre Version unbekannt ist
     */
    public Optional<String> cachedVersion(PageKey key, Function<PageKey, Optional<PageHeader>> headers,
                                          Function<PageKey, Optional<SnapshotRepository.StoredState>> stored,
                                          Function<PageKey, Optional<PageSnapshot>> snapshots) {
        Optional<PageHeader> header = headers.apply(key);
        if (header.isEmpty()) {
            return Optional.empty();
        }
        try {
            Optional<SnapshotRepository.StoredState> state = stored.apply(key);
            if (state.isEmpty()) {
                return Optional.empty();
            }
            if (index.inputSha256(key).isPresent() || knownWithoutText(key, state.get())) {
                return Optional.ofNullable(state.get().revision());
            }
            Optional<PageSnapshot> snapshot = snapshots.apply(key);
            if (snapshot.isEmpty()) {
                return Optional.empty();
            }
            Indexed outcome = indexed(snapshot.get(), header.get().metadata());
            if (outcome == Indexed.WRITTEN) {
                flush();
            } else if (outcome == Indexed.WITHOUT_TEXT) {
                rememberWithoutText(key, snapshot.get().payload().rawSha256());
            }
            return Optional.ofNullable(snapshot.get().revision());
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Volltextindex einer Seite in {0} nicht prüfbar ({1})",
                    key.sourceId(), e.getClass().getName());
            return Optional.empty();
        }
    }

    /** So viele Seiten ohne Lesetext merkt sich {@link #withoutText}; die ältesten fallen heraus. */
    static final int REMEMBERED_WITHOUT_TEXT = 4096;

    /**
     * Seiten, deren abgelegte Payload keinen Lesetext hat (etwa ein Bild oder ein Archiv), mit dem Hash dieser
     * Payload: Der Volltextindex führt sie nie, und ohne dieses Merken läse {@link #cachedVersion} ihre Payload bei
     * jeder Frage wieder ganz. Nur Schlüssel und Hash, begrenzt auf {@link #REMEMBERED_WITHOUT_TEXT} Einträge.
     */
    private final Map<PageKey, String> withoutText = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<PageKey, String> eldest) {
            return size() > REMEMBERED_WITHOUT_TEXT;
        }
    };

    private boolean knownWithoutText(PageKey key, SnapshotRepository.StoredState state) {
        synchronized (withoutText) {
            return state.rawSha256().equals(withoutText.get(key));
        }
    }

    private void rememberWithoutText(PageKey key, String rawSha256) {
        synchronized (withoutText) {
            withoutText.put(key, rawSha256);
        }
    }

    /** Entfernt eine Seite, die es im Cache nicht mehr gibt. */
    public void remove(PageKey key) {
        try {
            index.remove(key);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Seite in {0} nicht aus dem Volltextindex entfernt ({1})",
                    key.sourceId(), e.getClass().getName());
        }
    }

    /** Macht die Änderungen dauerhaft. */
    public void flush() {
        try {
            index.flush();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Volltextindex nicht gesichert ({0})", e.getClass().getName());
        }
    }

    /**
     * Der Stand eines Eintrags ({@link PageTextIndex.Entry#inputSha256()}) zu einer Textprojektion: ihr Eingabe-Hash
     * samt Space und Titel. Damit prüft etwa die Relevanzsuche, ob Stellen eines Embeddings zum abgelegten Text gehören.
     */
    public static String entryState(String input, PageMetadata current) {
        return entryState(input, current.partitionKey(), current.title());
    }

    /** Calculate the same index stamp without loading the cached payload. */
    public static String entryState(String input, String spaceKey, String title) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((input + "\n" + spaceKey + "\n"
                    + title).getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 fehlt", e);
        }
    }

    private Optional<PageText> projection(PageSnapshot snapshot) {
        for (PageTextProjector projector : projectors) {
            Optional<PageText> text;
            try {
                text = projector.project(snapshot);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
            if (text.isPresent()) {
                return text;
            }
        }
        return Optional.empty();
    }
}
