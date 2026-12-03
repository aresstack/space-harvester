package com.aresstack.spaceharvester.deck.metadata;

import java.util.List;
import java.util.Objects;

/**
 * Eine Tabelle mit allem, was der Objektbrowser zeigt.
 *
 * @param table     die Tabelle in Kurzform (Name, FQN, Beschreibung)
 * @param tableType Art (etwa {@code Regular}, {@code View}); leer ohne
 * @param columns   Spalten mit Datentyp und Beschreibung
 * @param tags      Tags und Glossarbegriffe der Tabelle
 * @param owners    Verantwortliche (Benutzer oder Teams, Anzeigename)
 * @param domains   Domänen (Anzeigename)
 */
public record MetadataTableDetails(MetadataAsset table, String tableType, List<MetadataColumn> columns,
                                   List<String> tags, List<String> owners, List<String> domains) {

    public MetadataTableDetails {
        Objects.requireNonNull(table, "table");
        tableType = tableType == null ? "" : tableType;
        columns = List.copyOf(columns);
        tags = List.copyOf(tags);
        owners = List.copyOf(owners);
        domains = List.copyOf(domains);
    }
}
