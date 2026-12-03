package com.aresstack.spaceharvester.deck.metadata;

import java.util.List;
import java.util.Optional;

/**
 * Eine Seite einer Liste. OpenMetadata blättert mit Zeigern: {@link #after()} holt die nächste Seite.
 *
 * @param items die Einträge dieser Seite
 * @param after Zeiger auf die nächste Seite; {@code null} auf der letzten
 * @param total Gesamtzahl laut Server; {@code -1}, wenn er keine nennt
 */
public record MetadataPage<T>(List<T> items, String after, int total) {

    public MetadataPage {
        items = List.copyOf(items);
        after = after == null || after.isBlank() ? null : after;
    }

    public Optional<String> next() {
        return Optional.ofNullable(after);
    }
}
