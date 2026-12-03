package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.eakte.EakteLink;
import com.aresstack.spaceharvester.deck.eakte.EakteProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Die Favoriten der E-Akte: mit dem Stern gemerkte Mappen und Dokumente, als {@link EakteLink} ({@code eakte:} plus
 * WebDAV-Adresse) im Application State, wie die Lesezeichen der anderen Bereiche. Ein Favorit gehört zum Server seines
 * Links; jede Sitzung zeigt nur die Favoriten ihres Servers. Alle Browser des Bereichs teilen sich einen Speicher und
 * hören auf Änderungen ({@link #onChange}). Auf dem EDT.
 */
final class EakteFavorites {

    static final String KEY = "deck.eakte.favorites";
    private static final String SEPARATOR = "\t";
    private static final String FOLDER = "M";
    private static final String DOCUMENT = "D";

    /**
     * Ein Favorit.
     *
     * @param link   wohin er zeigt
     * @param folder Mappe statt Dokument
     * @param name   was die Favoriten-Perle zeigt (Name beim Merken)
     */
    record Favorite(EakteLink link, boolean folder, String name) {

        Favorite {
            Objects.requireNonNull(link, "link");
            name = name == null || name.isBlank() ? link.href() : name.strip().replace(SEPARATOR, " ");
        }

        String line() {
            return link.value() + SEPARATOR + (folder ? FOLDER : DOCUMENT) + SEPARATOR + name;
        }

        static Optional<Favorite> parse(String line) {
            String[] parts = line.split(SEPARATOR, 3);
            return EakteLink.parse(parts[0]).map(link -> new Favorite(link, parts.length > 1 && FOLDER.equals(parts[1]),
                    parts.length > 2 ? parts[2] : null));
        }
    }

    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    /** Alle Favoriten, in der Reihenfolge des Merkens. */
    List<Favorite> all() {
        String saved = AppState.shared().get(KEY);
        if (saved == null || saved.isBlank()) {
            return List.of();
        }
        return saved.lines().filter(line -> !line.isBlank()).map(Favorite::parse).flatMap(Optional::stream).toList();
    }

    /** Die Favoriten auf dem Server von {@code profile}. */
    List<Favorite> of(EakteProfile profile) {
        return all().stream().filter(favorite -> favorite.link().on(profile)).toList();
    }

    /** Ob {@code href} auf dem Server von {@code profile} ein Favorit ist. */
    boolean contains(EakteProfile profile, String href) {
        return find(profile, href).isPresent();
    }

    /** Merkt den Eintrag als Favoriten oder nimmt ihn heraus; {@code true}, wenn er danach ein Favorit ist. */
    boolean toggle(EakteProfile profile, String href, boolean folder, String name) {
        List<Favorite> next = new ArrayList<>(all());
        Optional<Favorite> known = find(profile, href);
        boolean marked = known.isEmpty();
        if (known.isPresent()) {
            next.remove(known.get());
        } else {
            next.add(new Favorite(EakteLink.of(profile, href), folder, name));
        }
        AppState.shared().put(KEY, next.isEmpty() ? null
                : String.join("\n", next.stream().map(Favorite::line).toList()));
        listeners.forEach(Runnable::run);
        return marked;
    }

    /** Meldet jede Änderung (auch aus einem anderen Browser des Bereichs). */
    void onChange(Runnable listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    private Optional<Favorite> find(EakteProfile profile, String href) {
        return of(profile).stream().filter(favorite -> EakteLink.same(favorite.link().href(), href)).findFirst();
    }
}
