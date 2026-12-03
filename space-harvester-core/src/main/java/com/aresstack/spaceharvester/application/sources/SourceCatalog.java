package com.aresstack.spaceharvester.application.sources;

import java.util.List;
import java.util.Optional;

/** Die konfigurierten Quellen. */
public interface SourceCatalog {

    /** Alle Quellen in Konfigurationsreihenfolge. */
    List<HarvestSource> all();

    Optional<HarvestSource> find(String sourceId);

    /** Show an active source in the explorer unless configured otherwise. */
    default boolean showInExplorer(String sourceId) {
        return true;
    }

    /** Include an active source in implicit global searches unless configured otherwise. */
    default boolean includeInGlobalSearch(String sourceId) {
        return true;
    }

    /** Ob der Benutzer die aktive Quelle als Rechtsquelle markiert hat (ADR 0035 §5); Standard nein. */
    default boolean legalSource(String sourceId) {
        return false;
    }

    /** Die aktiven Quellen, die als Rechtsquelle markiert sind. */
    default List<HarvestSource> legalSources() {
        return all().stream().filter(source -> legalSource(source.id())).toList();
    }

    /** List active sources that participate in implicit global searches. */
    default List<HarvestSource> globalSearchSources() {
        return all().stream().filter(source -> includeInGlobalSearch(source.id())).toList();
    }

    /** Die Quellentypen, die der Katalog kennt, in Registrierungsreihenfolge (#187). */
    default List<SourceType> types() {
        return List.of();
    }
}
