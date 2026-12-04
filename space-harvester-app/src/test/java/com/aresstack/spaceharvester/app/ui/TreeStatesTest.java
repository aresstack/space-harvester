package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.application.holdings.HoldingCounts;
import com.aresstack.spaceharvester.application.holdings.HoldingState;
import com.aresstack.spaceharvester.application.holdings.IndexCoverage;
import com.aresstack.spaceharvester.application.holdings.IndexState;
import com.aresstack.spaceharvester.application.holdings.PageHolding;
import com.aresstack.spaceharvester.application.holdings.SpaceSummary;
import com.aresstack.spaceharvester.application.query.CacheGeneration;
import com.aresstack.spaceharvester.application.query.CacheState;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Die Bestandszeichen des Explorers wie bei OneDrive: je Seite ihr Zustand, je Knoten der Teilbaum, mit Zahlen im Tooltip. */
class TreeStatesTest {

    @Test
    void localIndexBadgesDoNotTreatCachedMetadataAsSearchableContent() {
        assertThat(TreeStates.indexLeaf(IndexState.INDEXED, false).glyph()).isEqualTo(Glyph.CHECK_CIRCLE);
        for (IndexState state : IndexState.values()) {
            if (state != IndexState.INDEXED) {
                assertThat(TreeStates.indexLeaf(state, false).glyph()).isNotEqualTo(Glyph.CHECK_CIRCLE);
            }
        }
        assertThat(TreeStates.indexLeaf(IndexState.INDEXED, true).kind()).isEqualTo(TreeStates.Kind.LOADING);
        var coverage = IndexCoverage.of(IndexState.INDEXED).plus(IndexCoverage.of(IndexState.FOLDER))
                .plus(IndexCoverage.of(IndexState.NO_TEXT));
        // Angelo 26.11., Entscheidung 4: Nicht Indexierbares (Bild ohne Text) verhindert grün nicht.
        assertThat(TreeStates.indexNode(coverage, false).kind()).isEqualTo(TreeStates.Kind.FULL);
        assertThat(TreeStates.indexNode(coverage, false).tooltip())
                .contains("1 von 1 indexierbaren Dateien", "1 ohne durchsuchbaren Text");
        var complete = IndexCoverage.of(IndexState.INDEXED).plus(IndexCoverage.of(IndexState.FOLDER));
        assertThat(TreeStates.indexNode(complete, false).kind()).isEqualTo(TreeStates.Kind.FULL);
    }

    @Test
    void failedOrLockedFilesKeepAFolderBelowGreen() {
        var failed = IndexCoverage.of(IndexState.INDEXED).plus(IndexCoverage.of(IndexState.FAILED))
                .plus(IndexCoverage.of(IndexState.NO_TEXT));
        assertThat(TreeStates.indexNode(failed, false).kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        assertThat(TreeStates.indexNode(failed, false).tooltip())
                .contains("1 von 2 indexierbaren Dateien", "1 Extraktion fehlgeschlagen");
        var locked = IndexCoverage.of(IndexState.INDEXED).plus(IndexCoverage.of(IndexState.LOCKED));
        assertThat(TreeStates.indexNode(locked, false).kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        var notYet = IndexCoverage.of(IndexState.INDEXED).plus(IndexCoverage.of(IndexState.NOT_INDEXED));
        assertThat(TreeStates.indexNode(notYet, false).kind()).isEqualTo(TreeStates.Kind.PARTIAL);
    }

    @Test
    void aLeafShowsItsOwnStateAndLoadingWinsOverEverything() {
        assertThat(TreeStates.leaf(HoldingState.LOCAL, false).glyph()).isEqualTo(Glyph.CHECK_CIRCLE);
        assertThat(TreeStates.leaf(HoldingState.LOCAL, false).tooltip()).isEqualTo(TreeStates.TIP_LOCAL);
        assertThat(TreeStates.leaf(HoldingState.REMOTE, false).glyph()).isEqualTo(Glyph.CLOUD);
        assertThat(TreeStates.leaf(HoldingState.OUTDATED, false).glyph()).isEqualTo(Glyph.WARNING);
        assertThat(TreeStates.leaf(HoldingState.LOCKED, false).glyph()).isEqualTo(Glyph.LOCK);
        assertThat(TreeStates.leaf(HoldingState.REMOTE, true).glyph()).isEqualTo(Glyph.SYNC);
        assertThat(TreeStates.leaf(HoldingState.LOCAL, true).kind()).isEqualTo(TreeStates.Kind.LOADING);
    }

    @Test
    void aNodeIsFullHalfOrEmptyAndNamesTheNumbers() {
        assertThat(TreeStates.node(null, false).glyph()).isEqualTo(Glyph.CIRCLE_EMPTY);
        assertThat(TreeStates.node(null, false).tooltip()).isEqualTo(TreeStates.TIP_UNKNOWN);
        TreeStates.Badge empty = TreeStates.node(new HoldingCounts(2010, 0, 0, 0), false);
        assertThat(empty.glyph()).isEqualTo(Glyph.CIRCLE_EMPTY);
        assertThat(empty.tooltip()).isEqualTo("0 von 2010 Seiten lokal");
        TreeStates.Badge partial = TreeStates.node(new HoldingCounts(2010, 176, 8, 2), false);
        assertThat(partial.glyph()).isEqualTo(Glyph.CIRCLE_HALF);
        assertThat(partial.tooltip()).isEqualTo("184 von 2010 Seiten lokal, 8 veraltet (neuere Version in der Quelle, Inhalt nicht geladen), 2 gesperrt");
        TreeStates.Badge full = TreeStates.node(new HoldingCounts(12, 12, 0, 0), false);
        assertThat(full.glyph()).isEqualTo(Glyph.CIRCLE_FULL);
        assertThat(full.kind()).isEqualTo(TreeStates.Kind.FULL);
        // Alles da, aber etwas veraltet: halb in Orange, damit man es sieht.
        TreeStates.Badge stale = TreeStates.node(new HoldingCounts(12, 10, 2, 0), false);
        assertThat(stale.glyph()).isEqualTo(Glyph.CIRCLE_HALF);
        assertThat(stale.color()).isEqualTo(Comic.ORANGE);
        // Gesperrte zählen nicht als fehlend.
        assertThat(TreeStates.node(new HoldingCounts(12, 10, 0, 2), false).kind()).isEqualTo(TreeStates.Kind.FULL);
        TreeStates.Badge loading = TreeStates.node(new HoldingCounts(12, 3, 0, 0), true);
        assertThat(loading.glyph()).isEqualTo(Glyph.SYNC);
        assertThat(loading.tooltip()).isEqualTo("3 von 12 Seiten lokal · wird geladen");
    }

    /**
     * Der Gesamtstand der Kopfzeile (Angelo, 16.11.2026): grün nur, wenn jede Quelle und jeder bekannte Space
     * inventarisiert und vollständig ist; ein voller Space neben nicht geladenen macht den Stand nicht grün.
     */
    @Test
    void theOverallStateIsFullOnlyWhenEverySpaceOfEverySourceIsComplete() {
        CacheGeneration synced = new CacheGeneration("g1", CacheState.values()[0], Instant.EPOCH, Instant.EPOCH);
        SpaceSummary full = new SpaceSummary("a", "ACC", synced, new HoldingCounts(12, 12, 0, 0));
        SpaceSummary none = new SpaceSummary("a", "ADM", null, HoldingCounts.ZERO);
        SpaceSummary half = new SpaceSummary("b", "DEV", synced, new HoldingCounts(10, 4, 0, 0));
        Map<String, Set<String>> noLoading = Map.of();
        // Ein voller Space, ein Space ohne Inventur: halb, nicht grün.
        TreeStates.Badge mixed = TreeStates.all(List.of("a"), Map.of(TreeStates.key("a", "ACC"), full,
                TreeStates.key("a", "ADM"), none), noLoading, Map.of());
        assertThat(mixed.kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        assertThat(mixed.tooltip()).isEqualTo("12 von 12 Seiten lokal · " + TreeStates.TIP_NOT_ALL);
        // Ein voller Space, aber der Baum kennt einen weiteren ohne Stand: halb.
        assertThat(TreeStates.all(List.of("a"), Map.of(TreeStates.key("a", "ACC"), full), noLoading,
                Map.of("a", Set.of("ACC", "XYZ"))).kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        // Eine zweite Quelle ganz ohne Stand: halb.
        assertThat(TreeStates.all(List.of("a", "b"), Map.of(TreeStates.key("a", "ACC"), full), noLoading,
                Map.of()).kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        // Alles inventarisiert und vollständig: grün.
        assertThat(TreeStates.all(List.of("a"), Map.of(TreeStates.key("a", "ACC"), full), noLoading,
                Map.of("a", Set.of("ACC"))).kind()).isEqualTo(TreeStates.Kind.FULL);
        // Zwei Quellen, eine halb: Summe halb.
        TreeStates.Badge two = TreeStates.all(List.of("a", "b"), Map.of(TreeStates.key("a", "ACC"), full,
                TreeStates.key("b", "DEV"), half), noLoading, Map.of());
        assertThat(two.kind()).isEqualTo(TreeStates.Kind.PARTIAL);
        assertThat(two.tooltip()).isEqualTo("16 von 22 Seiten lokal");
        // Ohne jeden Stand: leer; mit laufendem Download: Kreispfeile.
        assertThat(TreeStates.all(List.of("a"), Map.of(), noLoading, Map.of()).kind())
                .isEqualTo(TreeStates.Kind.EMPTY);
        assertThat(TreeStates.all(List.of("a"), Map.of(TreeStates.key("a", "ACC"), full),
                Map.of(TreeStates.key("a", "ADM"), Set.of("p1")), Map.of()).kind()).isEqualTo(TreeStates.Kind.LOADING);
    }

    @Test
    void loadingPagesMarkTheirAncestors() {
        Map<String, PageHolding> pages = Map.of(
                "root", new PageHolding("root", null, HoldingState.LOCAL, new HoldingCounts(4, 2, 0, 0)),
                "a", new PageHolding("a", "root", HoldingState.LOCAL, new HoldingCounts(2, 1, 0, 0)),
                "a1", new PageHolding("a1", "a", HoldingState.REMOTE, new HoldingCounts(1, 0, 0, 0)),
                "b", new PageHolding("b", "root", HoldingState.REMOTE, new HoldingCounts(1, 0, 0, 0)));
        assertThat(TreeStates.ancestors(pages, Set.of("a1"))).containsExactlyInAnyOrder("a", "root");
        assertThat(TreeStates.ancestors(pages, Set.of("b"))).containsExactly("root");
        assertThat(TreeStates.ancestors(pages, Set.of("unbekannt"))).isEmpty();
    }

    @Test
    void aRunningSyncNamesWhatItFoundSoFar() {
        // Angelo 04.12.2026: Während der Inventur lädt noch keine Seite; der Baum zeigt den Abgleich mit seinen Zahlen.
        com.aresstack.spaceharvester.application.jobs.JobStatus running = sync(
                com.aresstack.spaceharvester.application.jobs.JobState.RUNNING,
                new com.aresstack.spaceharvester.application.jobs.JobProgress(120, 30, 0, 0));
        assertThat(TreeStates.running(running)).isTrue();
        assertThat(TreeStates.syncTip(running)).isEqualTo("Abgleich läuft: 120 Einträge gefunden, 30 erledigt");
        com.aresstack.spaceharvester.application.jobs.JobStatus queued = sync(
                com.aresstack.spaceharvester.application.jobs.JobState.QUEUED,
                com.aresstack.spaceharvester.application.jobs.JobProgress.NONE);
        assertThat(TreeStates.running(queued)).isTrue();
        assertThat(TreeStates.syncTip(queued)).isEqualTo("Abgleich wartet");
        assertThat(TreeStates.running(sync(com.aresstack.spaceharvester.application.jobs.JobState.PAUSED,
                com.aresstack.spaceharvester.application.jobs.JobProgress.NONE))).isFalse();
    }

    private static com.aresstack.spaceharvester.application.jobs.JobStatus sync(
            com.aresstack.spaceharvester.application.jobs.JobState state,
            com.aresstack.spaceharvester.application.jobs.JobProgress progress) {
        return new com.aresstack.spaceharvester.application.jobs.JobStatus("job-1",
                com.aresstack.spaceharvester.application.jobs.JobType.SYNC, "sp", "site", "app", state, progress,
                null, false, Instant.EPOCH, Instant.EPOCH, null, null, null, Map.of(), false, false, null);
    }
}
