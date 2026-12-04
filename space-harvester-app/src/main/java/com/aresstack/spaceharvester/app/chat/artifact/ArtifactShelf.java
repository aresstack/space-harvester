package com.aresstack.spaceharvester.app.chat.artifact;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Die Ordnung des Benutzers über den Artefakten eines Projekts (ADR 0053 §5): Ordner mit Namen und Kindern, Einträge mit
 * der Kennung eines Artefakts und Kindern (ein Artefakt unter einem Dokument ist dessen Anhang). Sie steht in einer
 * eigenen Datei neben den Artefakten ({@value #FILE}); die Artefakte selbst bleiben flach im {@link ChatArtifactStore},
 * der Record {@link ChatArtifact} bekommt kein Feld (#1737), und die Werkzeuge der KI sehen keine Ordner.
 *
 * <p>Ein Artefakt ohne Eintrag steht oben in der obersten Ebene, in der Reihenfolge, die der Aufrufer angibt (neueste
 * zuerst). So erscheint alles, was der Chat anlegt, ohne dass die Datei geschrieben wird. Einträge zu Artefakten, die es
 * nicht mehr gibt, fallen beim Lesen weg; ihre Kinder rücken an ihre Stelle.
 *
 * <p>Jede Änderung wird sofort geschrieben und gemeldet ({@link #onChange}); gelesen wird nur auf Meldung, nie per
 * Zeitgeber. Thread-sicher über eine gemeinsame Sperre.
 */
public final class ArtifactShelf {

    /** Die Datei der Ordnung im Artefakt-Ordner des Projekts. */
    public static final String FILE = "artifact-tree.json";
    /** Vorsilbe der Kennung eines Ordners; Artefakt-Kennungen beginnen mit einem Großbuchstaben (D, G, B). */
    static final String FOLDER_PREFIX = "ordner-";

    private static final Object LOCK = new Object();
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final List<Consumer<Path>> LISTENERS = new CopyOnWriteArrayList<>();
    private static final System.Logger LOG = System.getLogger(ArtifactShelf.class.getName());

    private ArtifactShelf() {
    }

    /** Ein Knoten der Ordnung: Ordner oder Eintrag eines Artefakts. */
    public sealed interface Node permits Folder, Entry {
        /** Kennung im Baum: die des Ordners bzw. die Kennung des Artefakts. */
        String id();

        List<Node> children();
    }

    /** Ein Ordner mit Namen; nur der Benutzer legt ihn an. */
    public record Folder(String id, String name, List<Node> children) implements Node {
        public Folder {
            children = List.copyOf(children);
        }
    }

    /** Ein Artefakt; seine Kinder sind seine Anhänge. */
    public record Entry(String id, List<Node> children) implements Node {
        public Entry {
            children = List.copyOf(children);
        }
    }

    /** Wie ein Knoten in der Datei steht. */
    private record Stored(String folder, String name, String artifact, List<Stored> children) {
    }

    /** Meldet jede Änderung mit dem Artefakt-Ordner, dessen Ordnung sich geändert hat. */
    public static AutoCloseable onChange(Consumer<Path> listener) {
        Objects.requireNonNull(listener, "listener");
        LISTENERS.add(listener);
        return () -> LISTENERS.remove(listener);
    }

    /** Trägt einen Zuhörer von {@link #onChange} wieder aus. */
    public static void forget(Consumer<Path> listener) {
        LISTENERS.remove(listener);
    }

    /** Ob {@code id} einen Ordner bezeichnet (und kein Artefakt). */
    public static boolean isFolder(String id) {
        return id != null && id.startsWith(FOLDER_PREFIX);
    }

    /**
     * Der Baum, wie die Seitenleiste ihn zeigt: oben die Artefakte ohne Eintrag in der Reihenfolge von {@code live},
     * darunter die gespeicherte Ordnung; Einträge zu Artefakten, die nicht in {@code live} stehen, fallen weg, und ihre
     * Kinder rücken an ihre Stelle.
     *
     * @param owner der Artefakt-Ordner des Projekts; {@code null} ohne Datenordner
     * @param live  die Kennungen der vorhandenen Artefakte, neueste zuerst
     */
    public static List<Node> tree(Path owner, List<String> live) {
        synchronized (LOCK) {
            return resolve(read(owner), live);
        }
    }

    /**
     * Die Anhänge eines Artefakts: die Artefakte direkt unter seinem Eintrag, in ihrer Reihenfolge. Gibt es einen nicht
     * mehr ({@code exists}), rücken seine Kinder an seine Stelle, wie im Baum.
     */
    public static List<String> attachments(Path owner, String artifactId, java.util.function.Predicate<String> exists) {
        synchronized (LOCK) {
            Node entry = find(read(owner), artifactId);
            if (!(entry instanceof Entry)) {
                return List.of();
            }
            List<String> found = new ArrayList<>();
            collectAttachments(entry.children(), exists, found);
            return found;
        }
    }

    private static void collectAttachments(List<Node> level, java.util.function.Predicate<String> exists,
                                           List<String> into) {
        for (Node node : level) {
            if (node instanceof Entry && exists.test(node.id())) {
                into.add(node.id());
            } else if (node instanceof Entry) {
                collectAttachments(node.children(), exists, into);
            }
        }
    }

    /** Neuer Ordner in {@code parentId} ({@code null} = oberste Ebene); die Kennung des neuen Ordners. */
    public static String createFolder(Path owner, List<String> live, String parentId, String name) {
        if (owner == null || (parentId != null && !isFolder(parentId))) {
            return null;
        }
        String id = FOLDER_PREFIX + UUID.randomUUID();
        synchronized (LOCK) {
            List<Node> roots = resolve(read(owner), live);
            Folder folder = new Folder(id, name == null || name.isBlank() ? "Neuer Ordner" : name.strip(), List.of());
            List<Node> changed = parentId == null ? append(roots, folder, -1) : insertInto(roots, parentId, List.of(folder), -1);
            if (changed == null || !write(owner, changed)) {
                return null;
            }
        }
        notifyChanged(owner);
        return id;
    }

    /** Benennt einen Ordner um; leere Namen und Artefakte (die benennt der Speicher um) bleiben, wie sie sind. */
    public static void rename(Path owner, List<String> live, String folderId, String name) {
        if (owner == null || !isFolder(folderId) || name == null || name.isBlank()) {
            return;
        }
        boolean written;
        synchronized (LOCK) {
            List<Node> roots = resolve(read(owner), live);
            written = write(owner, map(roots, node -> node instanceof Folder folder && folder.id().equals(folderId)
                    ? new Folder(folder.id(), name.strip(), folder.children()) : node));
        }
        if (written) {
            notifyChanged(owner);
        }
    }

    /**
     * Nimmt einen Knoten aus der Ordnung: einen Ordner oder den Eintrag eines Artefakts (das Artefakt selbst löscht der
     * Speicher). Sein Inhalt rückt an seine Stelle, eine Ebene hoch.
     */
    public static void remove(Path owner, List<String> live, String id) {
        if (owner == null || id == null) {
            return;
        }
        boolean written;
        synchronized (LOCK) {
            List<Node> roots = read(owner);
            if (find(roots, id) == null) {
                return;
            }
            written = write(owner, unwrap(roots, id));
        }
        if (written) {
            notifyChanged(owner);
        }
    }

    /**
     * Verschiebt {@code ids} als Block in Baumreihenfolge nach {@code targetId} ({@code null} = oberste Ebene, sonst ein
     * Ordner oder ein Dokument) an Position {@code index} ({@code -1} = ans Ende), gezählt vor dem Herausnehmen.
     * Abgelehnt ({@code false}): ein Ordner unter ein Artefakt, ein Knoten in sich selbst oder seinen Unterbaum, ein
     * Ziel, das es nicht gibt.
     *
     * @param holders die Artefakte, die Anhänge tragen dürfen (die Dokumente)
     */
    public static boolean move(Path owner, List<String> live, Collection<String> holders, List<String> ids,
                               String targetId, int index) {
        if (owner == null || ids == null || ids.isEmpty()) {
            return false;
        }
        synchronized (LOCK) {
            List<Node> roots = resolve(read(owner), live);
            if (targetId != null) {
                Node target = find(roots, targetId);
                if (target == null || (target instanceof Entry && !holders.contains(targetId))) {
                    return false;
                }
                if (target instanceof Entry && ids.stream().anyMatch(ArtifactShelf::isFolder)) {
                    return false;
                }
                for (String id : ids) {
                    Node moved = find(roots, id);
                    if (moved == null || find(List.of(moved), targetId) != null) {
                        return false;
                    }
                }
            }
            // Die Einfügemarke zählt vor dem Herausnehmen: bewegte Geschwister vor ihr verschieben sie nach vorn.
            List<Node> siblings = targetId == null ? roots : find(roots, targetId).children();
            int shift = 0;
            if (index >= 0) {
                for (int i = 0; i < Math.min(index, siblings.size()); i++) {
                    if (ids.contains(siblings.get(i).id())) {
                        shift++;
                    }
                }
            }
            List<Node> taken = new ArrayList<>();
            List<Node> rest = take(roots, Set.copyOf(ids), taken);
            List<Node> ordered = new ArrayList<>();
            for (String id : ids) {
                taken.stream().filter(node -> node.id().equals(id)).findFirst().ifPresent(ordered::add);
            }
            int at = index < 0 ? -1 : index - shift;
            List<Node> changed = targetId == null ? insertAll(rest, ordered, at) : insertInto(rest, targetId, ordered, at);
            if (changed == null || !write(owner, changed)) {
                return false;
            }
        }
        notifyChanged(owner);
        return true;
    }

    /**
     * Artefakte ziehen in ein anderes Projekt ({@link ChatArtifactStore#moveToProject}): Im alten fallen ihre Einträge
     * weg (Kinder rücken hoch), im neuen stehen sie mit den neuen Kennungen oben, Anhänge unter ihrem Dokument, wenn
     * beide mitziehen. Ordner werden nicht mitgenommen.
     */
    public static void moved(Path from, Path to, Map<String, String> renamed) {
        if (renamed == null || renamed.isEmpty()) {
            return;
        }
        boolean fromChanged = false;
        boolean toChanged = false;
        synchronized (LOCK) {
            Map<String, String> parents = new LinkedHashMap<>();
            if (from != null) {
                List<Node> roots = read(from);
                collectParents(roots, null, renamed.keySet(), parents);
                List<Node> rest = roots;
                for (String old : renamed.keySet()) {
                    if (find(rest, old) != null) {
                        rest = unwrap(rest, old);
                        fromChanged = true;
                    }
                }
                if (fromChanged) {
                    write(from, rest);
                }
            }
            if (to != null && !parents.isEmpty()) {
                List<String> tops = new ArrayList<>();
                for (Map.Entry<String, String> each : parents.entrySet()) {
                    String parent = each.getValue();
                    if (parent == null || !renamed.containsKey(parent)) {
                        tops.add(each.getKey());
                    }
                }
                List<Node> added = new ArrayList<>();
                for (String old : tops) {
                    added.add(entry(old, renamed, parents));
                }
                List<Node> roots = read(to);
                List<Node> merged = new ArrayList<>(added);
                merged.addAll(roots);
                toChanged = write(to, merged);
            }
        }
        if (fromChanged) {
            notifyChanged(from);
        }
        if (toChanged) {
            notifyChanged(to);
        }
    }

    // ------------------------------------------------------------------ intern

    /** Der Eintrag mit neuer Kennung samt den mitziehenden Anhängen darunter. */
    private static Entry entry(String old, Map<String, String> renamed, Map<String, String> parents) {
        List<Node> kids = new ArrayList<>();
        for (Map.Entry<String, String> each : parents.entrySet()) {
            if (old.equals(each.getValue()) && renamed.containsKey(each.getKey())) {
                kids.add(entry(each.getKey(), renamed, parents));
            }
        }
        return new Entry(renamed.get(old), kids);
    }

    /** Merkt zu jedem gesuchten Eintrag sein Elternteil (Kennung oder {@code null}); nicht eingeordnete zuletzt. */
    private static void collectParents(List<Node> level, String parent, Set<String> wanted, Map<String, String> into) {
        for (Node node : level) {
            if (node instanceof Entry && wanted.contains(node.id())) {
                into.put(node.id(), parent);
            }
            collectParents(node.children(), node.id(), wanted, into);
        }
        if (parent == null) {
            for (String id : wanted) {
                into.putIfAbsent(id, null);
            }
        }
    }

    private static List<Node> resolve(List<Node> stored, List<String> live) {
        Set<String> present = new LinkedHashSet<>(live == null ? List.of() : live);
        Set<String> placed = new LinkedHashSet<>();
        List<Node> kept = prune(stored, present, placed);
        List<Node> roots = new ArrayList<>();
        for (String id : present) {
            if (!placed.contains(id)) {
                roots.add(new Entry(id, List.of()));
            }
        }
        roots.addAll(kept);
        return roots;
    }

    /** Lässt Einträge ohne Artefakt (und doppelte) weg; ihre Kinder rücken an ihre Stelle. */
    private static List<Node> prune(List<Node> level, Set<String> present, Set<String> placed) {
        List<Node> kept = new ArrayList<>();
        for (Node node : level) {
            List<Node> children = prune(node.children(), present, placed);
            if (node instanceof Folder folder) {
                kept.add(new Folder(folder.id(), folder.name(), children));
            } else if (present.contains(node.id()) && placed.add(node.id())) {
                kept.add(new Entry(node.id(), children));
            } else {
                kept.addAll(children);
            }
        }
        return kept;
    }

    private static Node find(List<Node> level, String id) {
        for (Node node : level) {
            if (node.id().equals(id)) {
                return node;
            }
            Node inner = find(node.children(), id);
            if (inner != null) {
                return inner;
            }
        }
        return null;
    }

    /** Nimmt den Knoten {@code id} heraus; seine Kinder stehen an seiner Stelle. */
    private static List<Node> unwrap(List<Node> level, String id) {
        List<Node> result = new ArrayList<>();
        for (Node node : level) {
            if (node.id().equals(id)) {
                result.addAll(node.children());
            } else {
                result.add(with(node, unwrap(node.children(), id)));
            }
        }
        return result;
    }

    /** Nimmt die Knoten {@code ids} samt Unterbaum heraus und sammelt sie in {@code taken}. */
    private static List<Node> take(List<Node> level, Set<String> ids, List<Node> taken) {
        List<Node> result = new ArrayList<>();
        for (Node node : level) {
            if (ids.contains(node.id())) {
                taken.add(node);
            } else {
                result.add(with(node, take(node.children(), ids, taken)));
            }
        }
        return result;
    }

    private static List<Node> insertInto(List<Node> level, String targetId, List<Node> added, int index) {
        boolean[] found = new boolean[1];
        List<Node> result = insertInto(level, targetId, added, index, found);
        return found[0] ? result : null;
    }

    private static List<Node> insertInto(List<Node> level, String targetId, List<Node> added, int index,
                                         boolean[] found) {
        List<Node> result = new ArrayList<>();
        for (Node node : level) {
            if (node.id().equals(targetId)) {
                found[0] = true;
                result.add(with(node, insertAll(node.children(), added, index)));
            } else {
                result.add(with(node, insertInto(node.children(), targetId, added, index, found)));
            }
        }
        return result;
    }

    private static List<Node> append(List<Node> level, Node added, int index) {
        return insertAll(level, List.of(added), index);
    }

    private static List<Node> insertAll(List<Node> level, List<Node> added, int index) {
        List<Node> result = new ArrayList<>(level);
        int at = index < 0 || index > result.size() ? result.size() : index;
        result.addAll(at, added);
        return result;
    }

    private static Node with(Node node, List<Node> children) {
        return node instanceof Folder folder ? new Folder(folder.id(), folder.name(), children)
                : new Entry(node.id(), children);
    }

    private static List<Node> map(List<Node> level, java.util.function.UnaryOperator<Node> change) {
        List<Node> result = new ArrayList<>();
        for (Node node : level) {
            Node changed = change.apply(node);
            result.add(with(changed, map(changed.children(), change)));
        }
        return result;
    }

    private static List<Node> read(Path owner) {
        if (owner == null) {
            return List.of();
        }
        Path file = owner.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        try {
            List<Stored> stored = JSON.readValue(Files.readString(file), new TypeReference<List<Stored>>() { });
            return stored == null ? List.of() : fromStored(stored);
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Ordnung der Artefakte nicht lesbar: " + e.getClass().getSimpleName());
            return List.of();
        }
    }

    private static List<Node> fromStored(List<Stored> level) {
        List<Node> result = new ArrayList<>();
        for (Stored each : level) {
            if (each == null) {
                continue;
            }
            List<Node> children = fromStored(each.children() == null ? List.of() : each.children());
            if (each.folder() != null && isFolder(each.folder())) {
                result.add(new Folder(each.folder(), each.name() == null ? "" : each.name(), children));
            } else if (each.artifact() != null && !each.artifact().isBlank()) {
                result.add(new Entry(each.artifact(), children));
            } else {
                result.addAll(children);
            }
        }
        return result;
    }

    private static List<Stored> toStored(List<Node> level) {
        List<Stored> result = new ArrayList<>();
        for (Node node : level) {
            List<Stored> children = toStored(node.children());
            result.add(node instanceof Folder folder ? new Stored(folder.id(), folder.name(), null, children)
                    : new Stored(null, null, node.id(), children));
        }
        return result;
    }

    private static boolean write(Path owner, List<Node> roots) {
        try {
            Files.createDirectories(owner);
            Path file = owner.resolve(FILE);
            Path temp = owner.resolve(FILE + ".tmp");
            Files.writeString(temp, JSON.writeValueAsString(toStored(roots)));
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Ordnung der Artefakte nicht gespeichert: "
                    + e.getClass().getSimpleName());
            return false;
        }
    }

    private static void notifyChanged(Path owner) {
        for (Consumer<Path> listener : LISTENERS) {
            listener.accept(owner);
        }
    }
}
