package com.aresstack.spaceharvester.deck.metadata;

import java.util.List;
import java.util.Objects;

/**
 * Eine Spalte einer Tabelle mit ihrer fachlichen Beschreibung.
 *
 * @param name        Name
 * @param dataType    Datentyp, wie der Server ihn anzeigt (etwa {@code varchar(20)}); leer ohne
 * @param description fachliche Beschreibung (Markdown); leer ohne
 * @param tags        Tags und Glossarbegriffe (vollqualifiziert)
 * @param constraint  Schlüssel oder Bedingung (etwa {@code PRIMARY_KEY}); leer ohne
 * @param children    Unterspalten (Struktur-Typen); meist leer
 */
public record MetadataColumn(String name, String dataType, String description, List<String> tags, String constraint,
                             List<MetadataColumn> children) {

    public MetadataColumn {
        Objects.requireNonNull(name, "name");
        dataType = dataType == null ? "" : dataType;
        description = description == null ? "" : description;
        tags = List.copyOf(tags);
        constraint = constraint == null ? "" : constraint;
        children = List.copyOf(children);
    }
}
