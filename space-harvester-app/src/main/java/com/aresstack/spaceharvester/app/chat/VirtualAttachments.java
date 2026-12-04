package com.aresstack.spaceharvester.app.chat;

import java.awt.datatransfer.DataFlavor;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Elemente aus den Bäumen des Command Deck (E-Akte, Dateien, FTP, NDV) als virtuelle Dateianhänge des Chats (Angelo
 * 03.12.2026: „alles aus dem Baum als virtuellen Dateianhang an den Chat“). Es wird nichts kopiert: Ein Element bekommt
 * eine feste, nicht vorhandene Adresse mit seinem Namen und läuft damit wie jeder Dateianhang durch Pille, Frage
 * („(Anhang: Name)“), Verlauf und {@link AttachmentChatTools}. Den Text liefert der Bereich, aus dem es stammt, und zwar
 * derselbe, den seine Textansicht zeigt (Angelo: „der Textbereich soll sich um die Erkennung kümmern“); gelesen wird
 * erst, wenn das Modell den Anhang anfordert, nie auf dem EDT.
 *
 * <p>Die Zuordnung gilt bis zum Programmende; nach einem Neustart fallen die Elemente aus älteren Chats weg wie
 * gelöschte Dateien.
 */
public final class VirtualAttachments {

    /** Liest den Text eines Elements; darf blockieren (Netz), läuft nie auf dem EDT. */
    @FunctionalInterface
    public interface Text {
        String read() throws Exception;
    }

    /**
     * Ein Element aus einem Baum.
     *
     * @param name   Name mit Endung, wie der Baum ihn zeigt; so heißt der Anhang
     * @param origin Bereich, etwa „E-Akte“ oder „FTP“
     * @param id     eindeutige Adresse im Bereich (Pfad, Dataset, Objekt); dasselbe Element ist nur einmal angehängt
     * @param text   der Text, wie die Textansicht des Bereichs ihn zeigt
     * @param owner  die Verbindung bzw. Ablage, aus der es stammt (etwa zwei FTP-Server mit demselben Dataset), damit
     *               gleiche Adressen verschiedener Verbindungen getrennt bleiben; {@code null}, wenn die Adresse allein
     *               eindeutig ist
     * @param about  was der Baum über das Element weiß und das Modell zum Text braucht (etwa die Mappen darüber und
     *               die Angaben des Servers), steht vor dem Text; leer ohne
     */
    public record Item(String name, String origin, String id, Text text, Object owner, String about) {

        public Item {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(text, "text");
            about = about == null ? "" : about.strip();
        }

        public Item(String name, String origin, String id, Text text, Object owner) {
            this(name, origin, id, text, owner, "");
        }

        public Item(String name, String origin, String id, Text text) {
            this(name, origin, id, text, null, "");
        }
    }

    /** Die aus einem Baum gezogenen Elemente, in Baumreihenfolge. */
    public record Drop(List<Item> items) {

        public Drop {
            items = List.copyOf(items);
        }
    }

    /** Format der gezogenen Elemente (nur innerhalb der App). */
    public static final DataFlavor FLAVOR = new DataFlavor(Drop.class, "Elemente aus dem Command Deck");

    /** Unter diesem Ordner liegen die (nie angelegten) Adressen; er wird nie beschrieben. */
    private static final Path ROOT = Path.of(System.getProperty("java.io.tmpdir"), "space-harvester-virtuell");

    private static final Map<Path, Item> ITEMS = new ConcurrentHashMap<>();

    private VirtualAttachments() {
    }

    /**
     * Die Adresse des Elements, unter der es als Anhang läuft: gleich für dasselbe Element (Bereich und Adresse),
     * verschieden für gleichnamige aus verschiedenen Mappen oder Verbindungen; der letzte Teil ist der Name.
     */
    public static Path register(Item item) {
        String key = item.origin() + "\n" + item.id()
                + (item.owner() == null ? "" : "\n" + System.identityHashCode(item.owner()));
        Path path = ROOT.resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString())
                .resolve(fileName(item.name()));
        ITEMS.put(path, item);
        return path;
    }

    /** Das Element hinter einer Adresse, wenn es eines ist. */
    public static Optional<Item> item(Path path) {
        return path == null ? Optional.empty() : Optional.ofNullable(ITEMS.get(path));
    }

    /** Ob {@code path} ein virtueller Anhang dieser Sitzung ist. */
    public static boolean isVirtual(Path path) {
        return item(path).isPresent();
    }

    /** Der Name als Dateiname: Zeichen, die kein Dateisystem mag, werden zu „_“. */
    static String fileName(String name) {
        String cleaned = name.strip().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (cleaned.isEmpty() || cleaned.equals(".") || cleaned.equals("..")) {
            cleaned = "_";
        }
        try {
            Path.of(cleaned);
            return cleaned;
        } catch (InvalidPathException unusable) {
            return cleaned.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
        }
    }

    /**
     * Der Text des Elements, davor was der Baum über es weiß ({@link Item#about()}); scheitert das Lesen, ein Hinweis
     * mit Grund statt einer Ausnahme, die Angaben aus dem Baum bleiben.
     */
    static String read(Item item) {
        return about(item) + body(item);
    }

    /** Die Angaben aus dem Baum mit Trennzeile zum Text; leer ohne. */
    private static String about(Item item) {
        return item.about().isEmpty() ? "" : item.about() + "\n\nText des Dokuments:\n";
    }

    private static String body(Item item) {
        try {
            String text = item.text().read();
            return text == null ? "" : text;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AttachmentChatTools.UNREADABLE;
        } catch (Exception e) {
            String reason = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName()
                    : e.getMessage().strip();
            return "(nicht lesbar aus " + item.origin() + ": " + reason + ")";
        }
    }
}
