package com.aresstack.spaceharvester.application.changelog;

import com.aresstack.spaceharvester.application.assets.DocumentTextException;
import com.aresstack.spaceharvester.application.convert.SpaceNames;
import com.aresstack.spaceharvester.application.enrichment.PageText;
import com.aresstack.spaceharvester.application.enrichment.PageTextProjector;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * {@link SummaryMaterial} aus den gespeicherten Fassungen im Cache: Lesetext über die Projektoren der Volltextsuche,
 * Space-Name aus der Payload ({@code space.name}). Lädt nichts nach.
 */
public final class SnapshotSummaryMaterial implements SummaryMaterial {

    private final Function<PageKey, Optional<PageSnapshot>> snapshots;
    private final PageTextProjector projector;

    public SnapshotSummaryMaterial(Function<PageKey, Optional<PageSnapshot>> snapshots, PageTextProjector projector) {
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.projector = Objects.requireNonNull(projector, "projector");
    }

    @Override
    public Optional<String> text(PageKey page) {
        Optional<PageSnapshot> snapshot;
        try {
            snapshot = snapshots.apply(page);
        } catch (RuntimeException e) {
            // Payload fehlt, ist beschädigt oder verletzt ihr Format: kein Auszug, die Seite geht nur mit Titel ein.
            return Optional.empty();
        }
        if (snapshot.isEmpty()) {
            return Optional.empty();
        }
        while (true) {
            try {
                return projector.project(snapshot.get()).map(PageText::text);
            } catch (DocumentTextException e) {
                // Alle Plätze der Textextraktion belegt (Dateiquellen, mehrere Leseschritte zugleich): erneut anstellen,
                // die Extraktion wartet selbst auf einen freien Platz. Nie die Seite ohne Inhalt weitergeben, nur weil
                // gerade andere Dokumente gelesen werden. Abgebrochen (Unterbrechung): kein Auszug.
                if (e.reason() != DocumentTextException.Reason.BUSY || Thread.currentThread().isInterrupted()) {
                    return Optional.empty();
                }
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        }
    }

    @Override
    public Optional<String> spaceName(PageKey page, String spaceKey) {
        try {
            return snapshots.apply(page).flatMap(snapshot -> SpaceNames.of(snapshot, spaceKey));
        } catch (RuntimeException e) {
            // Nie die Anzeige der Zusammenfassung kosten (Payload fehlt im Cache o. ä.): dann der Schlüssel.
            return Optional.empty();
        }
    }
}
