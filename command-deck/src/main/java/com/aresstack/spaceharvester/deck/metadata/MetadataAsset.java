package com.aresstack.spaceharvester.deck.metadata;

import java.util.Objects;

/**
 * Ein Metadatenobjekt in Kurzform, wie es Listen und Suche liefern.
 *
 * @param type          Art des Objekts
 * @param id            Kennung beim Server (UUID als Text)
 * @param name          Name
 * @param fqn           vollqualifizierter Name (eindeutig je Art), etwa {@code dienst.datenbank.schema.tabelle}
 * @param displayName   Anzeigename; leer ohne
 * @param description   fachliche Beschreibung (Markdown, wie gepflegt); leer ohne
 */
public record MetadataAsset(MetadataEntityType type, String id, String name, String fqn, String displayName,
                            String description) {

    public MetadataAsset {
        Objects.requireNonNull(type, "type");
        id = id == null ? "" : id;
        name = name == null ? "" : name;
        fqn = fqn == null || fqn.isEmpty() ? name : fqn;
        displayName = displayName == null ? "" : displayName;
        description = description == null ? "" : description;
    }

    /** Was im Baum steht: der Anzeigename, sonst der Name. */
    public String label() {
        return displayName.isBlank() ? name : displayName;
    }
}
