package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.bubble.ActivitySymbol;
import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ein festes Symbol je Werkzeug auf der Werkzeugkarte im Chat (Angelo 01.12.2026): „jedem Werkzeug ein eigenes Symbol
 * zuordnen, also festzuordnen, was der User dann auch ändern kann … über einen Hashwert festmachen“.
 *
 * <p>Die Sammlung besteht aus den mitgelieferten SVG-Symbolen und den selbst erzeugten in
 * {@code <Benutzerordner>/.space-harvester/tool-symbols/}. Welches Symbol ein Werkzeug bekommt, bestimmt ein
 * Hashwert: Für jedes Symbol ergibt SHA-256 aus Werkzeugname und Symbolname eine Zahl, das Werkzeug nimmt das Symbol
 * mit der größten, das noch kein anderes Werkzeug hat (Rendezvous-Hashing). Beim ersten Aufruf wird das so
 * bestimmte Symbol festgehalten: Neue Symbole in der Sammlung oder neue Werkzeuge ändern es nicht mehr. Reicht die
 * Sammlung nicht, teilen sich Werkzeuge ein Symbol, bis der Nutzer eines erzeugt. Eine eigene Wahl des Nutzers geht
 * immer vor.</p>
 *
 * <p>Gemerkt werden in {@code tool-symbols.json} die gesehenen Werkzeuge (Name, zuletzt gezeigte Tätigkeit, festes
 * Symbol) und die eigene Wahl. Geschrieben wird nie auf dem Event-Thread.</p>
 */
public final class ToolSymbols {

    static final String FILE_PROPERTY = "space-harvester.tool-symbols";
    static final String FILE_NAME = "tool-symbols.json";
    static final String FOLDER_NAME = "tool-symbols";
    /** Vorsilbe der selbst erzeugten Symbole. */
    static final String GENERATED_PREFIX = "erzeugt-";
    /** Die mitgelieferte Sammlung unter {@code /tool-symbols/} im Klassenpfad. */
    static final List<String> BUNDLED = List.of("schraubenschluessel", "hammer", "schraubendreher", "lupe", "zange",
            "saege", "pinsel", "lineal", "schere", "taschenlampe", "zirkel", "schluessel", "werkzeugkasten", "stift",
            "bohrmaschine", "schaufel", "zahnrad", "trichter", "magnet", "wasserwaage");

    private static final Logger LOG = Logger.getLogger(ToolSymbols.class.getName());
    private static final ObjectMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
    private static ToolSymbols shared;

    /** Ein Symbol der Sammlung. */
    public record Symbol(String id, byte[] svg, boolean generated) {
    }

    /** Ein gesehenes Werkzeug: sein Name für das Modell und die zuletzt gezeigte Tätigkeit. */
    public record Tool(String name, String label) {
    }

    private final Path file;
    private final Path folder;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "tool-symbols-writer");
        thread.setDaemon(true);
        return thread;
    });
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private final Map<String, Symbol> symbols = new LinkedHashMap<>();
    /** Gesehene Werkzeuge in der Reihenfolge ihres ersten Auftretens: Name → zuletzt gezeigte Tätigkeit. */
    private final Map<String, String> seen = new LinkedHashMap<>();
    /** Das beim ersten Aufruf über den Hashwert festgehaltene Symbol je Werkzeug. */
    private final Map<String, String> fixed = new HashMap<>();
    private final Map<String, String> chosen = new HashMap<>();
    private final Map<String, SvgActivitySymbol> painters = new HashMap<>();

    ToolSymbols(Path file, Path folder) {
        this.file = file;
        this.folder = folder;
        for (String id : BUNDLED) {
            byte[] svg = bundled(id);
            if (svg != null) {
                symbols.put(id, new Symbol(id, svg, false));
            }
        }
        loadGenerated();
        loadState();
    }

    public static synchronized ToolSymbols shared() {
        if (shared == null) {
            String override = System.getProperty(FILE_PROPERTY);
            Path file = override == null || override.isBlank()
                    ? AppSettingsLoader.defaultHome().resolve(FILE_NAME) : Path.of(override);
            Path parent = file.toAbsolutePath().getParent();
            shared = new ToolSymbols(file, parent.resolve(FOLDER_NAME));
        }
        return shared;
    }

    /** Die ganze Sammlung: erst die mitgelieferten, dann die erzeugten Symbole. */
    public synchronized List<Symbol> symbols() {
        return List.copyOf(symbols.values());
    }

    /** Die gesehenen Werkzeuge in der Reihenfolge ihres ersten Auftretens. */
    public synchronized List<Tool> tools() {
        List<Tool> tools = new ArrayList<>();
        seen.forEach((name, label) -> tools.add(new Tool(name, label)));
        return tools;
    }

    /** Das Symbol des Werkzeugs: die eigene Wahl, sonst über den Hashwert. */
    public synchronized String assigned(String tool) {
        String own = chosen.get(tool);
        if (own != null && symbols.containsKey(own)) {
            return own;
        }
        String held = fixed.get(tool);
        if (held != null && symbols.containsKey(held)) {
            return held;
        }
        return free(tool);
    }

    /** Ob das Werkzeug sein Symbol selbst gewählt hat (sonst: über den Hashwert). */
    public synchronized boolean chosenByUser(String tool) {
        String own = chosen.get(tool);
        return own != null && symbols.containsKey(own);
    }

    /** Die anderen gesehenen Werkzeuge mit demselben Symbol. */
    public synchronized List<String> sharing(String tool) {
        String symbol = assigned(tool);
        List<String> others = new ArrayList<>();
        for (String other : seen.keySet()) {
            if (!other.equals(tool) && symbol.equals(assigned(other))) {
                others.add(other);
            }
        }
        return others;
    }

    /** Das Symbol zum Zeichnen auf der Werkzeugkarte. */
    public synchronized ActivitySymbol activitySymbol(String tool) {
        return painter(assigned(tool));
    }

    /** Das Symbol {@code id} zum Zeichnen, etwa in der Auswahl der Einstellungen. */
    public synchronized ActivitySymbol painter(String id) {
        return painters.computeIfAbsent(id, key -> new SvgActivitySymbol(symbols.get(key).svg()));
    }

    /**
     * Merkt sich ein Werkzeug beim Aufruf (nur das erste Mal oder mit neuer Tätigkeit wird geschrieben). Ab dann ist
     * sein Symbol fest.
     */
    public void remember(String tool, String label) {
        if (tool == null || tool.isBlank()) {
            return;
        }
        String shown = label == null ? "" : label.strip();
        synchronized (this) {
            if (seen.containsKey(tool) && seen.get(tool).equals(shown)) {
                return;
            }
            seen.put(tool, shown);
            String held = fixed.get(tool);
            if (held == null || !symbols.containsKey(held)) {
                fixed.put(tool, free(tool));
            }
        }
        saveLater();
    }

    /** Die eigene Wahl des Nutzers; {@code null} geht zurück zum Hashwert. */
    public void choose(String tool, String symbol) {
        synchronized (this) {
            if (symbol == null) {
                chosen.remove(tool);
            } else if (symbols.containsKey(symbol)) {
                chosen.put(tool, symbol);
            } else {
                return;
            }
        }
        saveLater();
    }

    /**
     * Nimmt ein neues, schon geprüftes Symbol in die Sammlung auf und schreibt es in den Ordner der erzeugten Symbole.
     * Der Name kommt aus dem Hashwert des Inhalts; dasselbe Symbol entsteht nicht zweimal.
     */
    public Symbol add(byte[] svg) throws IOException {
        String id = GENERATED_PREFIX + hex(sha256(svg)).substring(0, 12);
        Files.createDirectories(folder);
        Path target = folder.resolve(id + ".svg");
        Path temp = folder.resolve(id + ".svg.tmp");
        Files.write(temp, svg);
        move(temp, target);
        Symbol symbol = new Symbol(id, svg.clone(), true);
        synchronized (this) {
            symbols.put(id, symbol);
        }
        observers.forEach(Runnable::run);
        return symbol;
    }

    public void onChange(Runnable observer) {
        observers.add(observer);
    }

    /** Trägt einen Zuhörer von {@link #onChange} wieder aus. */
    public void forget(Runnable observer) {
        observers.remove(observer);
    }

    /** Die Symbole nach Vorliebe des Werkzeugs, die liebsten zuerst (Rendezvous-Hashing über SHA-256). */
    synchronized List<String> ranked(String tool) {
        List<String> ids = new ArrayList<>(symbols.keySet());
        Map<String, Long> score = new HashMap<>();
        for (String id : ids) {
            score.put(id, score(tool, id));
        }
        ids.sort(Comparator.comparing((String id) -> score.get(id)).reversed().thenComparing(id -> id));
        return ids;
    }

    static long score(String tool, String symbol) {
        byte[] hash = sha256((tool + "\n" + symbol).getBytes(StandardCharsets.UTF_8));
        long value = 0;
        for (int i = 0; i < Long.BYTES; i++) {
            value = (value << Byte.SIZE) | (hash[i] & 0xFF);
        }
        return value;
    }

    /** Das liebste Symbol des Werkzeugs, das kein anderes gesehenes Werkzeug hat; sonst sein liebstes. */
    private String free(String tool) {
        Set<String> taken = new HashSet<>();
        for (String other : seen.keySet()) {
            if (other.equals(tool)) {
                continue;
            }
            String own = chosen.get(other);
            String held = own != null && symbols.containsKey(own) ? own : fixed.get(other);
            if (held != null) {
                taken.add(held);
            }
        }
        List<String> order = ranked(tool);
        return order.stream().filter(id -> !taken.contains(id)).findFirst().orElse(order.get(0));
    }

    private void saveLater() {
        ObjectNode root;
        synchronized (this) {
            root = JSON.createObjectNode();
            ArrayNode tools = root.putArray("tools");
            seen.forEach((name, label) -> tools.addObject().put("name", name).put("label", label)
                    .put("symbol", fixed.getOrDefault(name, "")));
            ObjectNode own = root.putObject("chosen");
            chosen.forEach(own::put);
        }
        writer.execute(() -> {
            try {
                Path parent = file.toAbsolutePath().getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                JSON.writeValue(temp.toFile(), root);
                move(temp, file);
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.WARNING, "Werkzeug-Symbole nicht gespeichert: " + e.getMessage(), e);
            }
        });
        observers.forEach(Runnable::run);
    }

    /** Wartet, bis alles geschrieben ist (Tests). */
    void flush() throws InterruptedException {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        writer.execute(done::countDown);
        done.await();
    }

    private void loadState() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            JsonNode root = JSON.readTree(file.toFile());
            for (JsonNode tool : root.path("tools")) {
                String name = tool.path("name").asString("");
                if (!name.isBlank()) {
                    seen.put(name, tool.path("label").asString(""));
                    String symbol = tool.path("symbol").asString("");
                    if (!symbol.isBlank()) {
                        fixed.put(name, symbol);
                    }
                }
            }
            root.path("chosen").properties().forEach(entry -> chosen.put(entry.getKey(), entry.getValue().asString()));
        } catch (RuntimeException e) {
            // Unlesbar: wie ohne Datei; beim nächsten Merken entsteht sie neu.
            LOG.log(Level.WARNING, "Werkzeug-Symbole nicht lesbar: " + e.getMessage(), e);
        }
    }

    private void loadGenerated() {
        if (!Files.isDirectory(folder)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(folder, GENERATED_PREFIX + "*.svg")) {
            stream.forEach(files::add);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Erzeugte Werkzeug-Symbole nicht lesbar: " + e.getMessage(), e);
            return;
        }
        files.sort(Comparator.comparing(Path::toString));
        for (Path path : files) {
            try {
                byte[] svg = ToolSymbolSvg.checkText(Files.readString(path, StandardCharsets.UTF_8));
                String name = path.getFileName().toString();
                String id = name.substring(0, name.length() - ".svg".length());
                symbols.put(id, new Symbol(id, svg, true));
            } catch (IOException | IllegalArgumentException e) {
                LOG.log(Level.WARNING, "Werkzeug-Symbol übersprungen: " + path + ": " + e.getMessage());
            }
        }
    }

    private static byte[] bundled(String id) {
        try (InputStream in = ToolSymbols.class.getResourceAsStream("/" + FOLDER_NAME + "/" + id + ".svg")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }
}
