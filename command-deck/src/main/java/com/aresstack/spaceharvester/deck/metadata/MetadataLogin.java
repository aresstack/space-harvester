package com.aresstack.spaceharvester.deck.metadata;

import java.util.Objects;

/**
 * Ein Anmeldeverfahren, das der Adapter anbietet. Das Fachmodell kennt nur Kennung und Namen; was das Verfahren tut,
 * weiß allein der Adapter. Das Verbindungsformular zeigt die Auswahl erst, wenn es mehr als eines gibt.
 *
 * @param id    Kennung, mit der ein {@link MetadataProfile} das Verfahren nennt
 * @param label Name für die Auswahl
 */
public record MetadataLogin(String id, String label) {

    public MetadataLogin {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(label, "label");
    }
}
