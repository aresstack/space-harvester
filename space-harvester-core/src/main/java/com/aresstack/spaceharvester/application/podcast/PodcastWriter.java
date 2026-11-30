package com.aresstack.spaceharvester.application.podcast;

import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Beat;
import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Segment;
import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Speaker;
import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Topic;
import com.aresstack.spaceharvester.application.podcast.PodcastPlan.Turn;
import com.aresstack.spaceharvester.application.stepmodel.StepModel;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Schreibt den Podcast in drei Stufen über das Chat-Modell, wie das Audio-Studio (aresstack/audio) Musik plant: die
 * Grobübersicht ({@link #outline}), je Thema die Abschnitte mit Sprecherwechseln ({@link #segments}) und je Abschnitt den
 * gesprochenen Text ({@link #script}).
 *
 * <p>Nachrichtenformat (Angelo 21.11.2026): Das Material sind die Meldungen der Zusammenfassung, je Thema mit seiner
 * ausführlichen Fassung und dem Ort, an dem es steht. Die Grobübersicht bündelt zusammengehörige Meldungen und ordnet
 * sie, wie es am spannendsten ist (mit Aufmacher); jeder Abschnitt bekommt nur die Meldungen seines Themas im Volltext,
 * dazu die Titel der übrigen, damit nichts doppelt erzählt wird. Erzählt wird, was inhaltlich neu ist, mit einem kurzen
 * Verweis, wo es steht; Seitenzahlen, Größen und andere Metadaten sind kein Gesprächsstoff.
 *
 * <p>Selbstheilend: Jede Stufe fragt bis zu {@link #ATTEMPTS}-mal; eine unbrauchbare Antwort wird repariert, und gelingt
 * gar nichts, entsteht die Stufe ohne Modell aus den Meldungen selbst. Jede Reparatur steht in
 * {@link PodcastPlan#repairs()}.
 */
public final class PodcastWriter {

    /** Versuche je Stufe, bevor der Ersatz ohne Modell gilt. */
    public static final int ATTEMPTS = 3;
    /** Längster Text eines Beitrags; das liegt unter den rund 500 Zeichen je Stück des Stimmstabilitäts-Fixes. */
    static final int MAX_TURN_CHARS = 450;
    /** So viel einer Meldung geht in der Grobübersicht an das Modell. */
    static final int MAX_STORY_BRIEF_CHARS = 400;
    /** So viel einer Meldung geht in Abschnitt und Text an das Modell. */
    static final int MAX_STORY_CHARS = 3000;
    /** So viele Orte nennt eine Meldung höchstens. */
    static final int MAX_PLACES = 3;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Was die Sprachausgabe nicht vorlesen kann (Angelo 22.11.2026: kryptische interne Bezeichner): umschreiben statt
     * buchstabieren. Die Leseansicht zeigt beim Abspielen ohnehin die Stelle, um die es geht.
     */
    static final String SPOKEN = "Alles wird vorgelesen: keine internen Kennungen und Bezeichner, keine Kürzel aus "
            + "Buchstaben und Ziffern, keine Projekt-, Auftrags- oder Ticketnummern, Aktenzeichen, Dateinamen, Pfade, "
            + "Klassen-, Tabellen- oder Benutzernamen, keine Fachkürzel, die man buchstabieren müsste. Sagt "
            + "stattdessen in einfachen Worten, was gemeint ist (etwa „ein Infrastrukturprojekt“ oder „das neue "
            + "Prüfwerkzeug für die Datenbanken“ statt der Kennung); ein gängiges Kürzel höchstens einmal, wenn es "
            + "ohne nicht geht.";
    static final String STYLE = "Du schreibst einen lockeren deutschen Nachrichten-Podcast im Stil von NotebookLM: zwei "
            + "Stimmen erzählen gut gelaunt, was es in einer Wissensquelle Neues gibt, als würden sie Kolleginnen und "
            + "Kollegen auf den neuesten Stand bringen. Sie erzählen anschaulich, WAS inhaltlich neu ist und was das "
            + "bedeutet, ordnen ein und reagieren aufeinander. Regeln: Nur Fakten aus dem Material, nichts erfinden, "
            + "keine Namen von Personen. Nie über Metadaten reden: keine Anzahl von Seiten oder Änderungen, keine "
            + "Größen, Kilobyte, Versionsnummern oder Zeitstempel, keine Feststellung, dass Seiten angelegt oder "
            + "geändert wurden, ohne zu sagen, was drinsteht. " + SPOKEN + " Antworte nur mit gültigem JSON, ohne "
            + "Markdown.";

    /**
     * Der Erklär-Podcast einer Seite (Angelo 21.11.2026): Überblick über das Wesentliche, nicht alles; Tabellen nur, wenn
     * sie etwas aussagen.
     */
    static final String EXPLAINER_STYLE = "Du schreibst einen lockeren deutschen Erklär-Podcast im Stil von NotebookLM: "
            + "zwei Stimmen erklären gut gelaunt, worum es auf einer Seite einer Wissensquelle und ihren Unterseiten "
            + "geht, als würden sie Kolleginnen und Kollegen einen Überblick geben. Sie erzählen das Wesentliche "
            + "anschaulich: wozu es das gibt, wie es funktioniert, was man wissen und beachten muss, mit Beispielen aus "
            + "dem Material. Regeln: Überblick statt Vollständigkeit; Unwichtiges, Wiederholungen, Inhaltsverzeichnisse "
            + "und Änderungshistorien weglassen. Tabellen nie vorlesen: aus einer Tabelle höchstens die Aussage in einem "
            + "Satz, keine Zahlenkolonnen. Nur Fakten aus dem Material, nichts erfinden, keine Namen von Personen. Nie "
            + "über Metadaten reden: keine Anzahl von Seiten, keine Größen, Versionsnummern oder Zeitstempel. "
            + SPOKEN + " Antworte nur mit gültigem JSON, ohne Markdown.";

    /**
     * Der Erklär-Podcast eines ganzen Bereichs (Angelo 24.11.2026, Umschalter „Änderungen | Bereich“): für Neue, die die
     * Seiten noch nie besucht haben; erzählt die Bereichszusammenfassung der Leseansicht didaktisch nach.
     */
    static final String AREA_STYLE = "Du schreibst einen lockeren deutschen Erklär-Podcast im Stil von NotebookLM: zwei "
            + "Stimmen führen gut gelaunt durch einen ganzen Bereich einer Wissensquelle, als würden sie neuen "
            + "Kolleginnen und Kollegen am ersten Tag zeigen, worum es dort geht. Sie erklären didaktisch: erst wozu der "
            + "Bereich da ist und wie er aufgebaut ist, dann die wichtigsten Themen mit Beispielen aus dem Material, "
            + "Fachbegriffe in einfachen Worten, und am Ende, wo man am besten anfängt. Regeln: Überblick statt "
            + "Vollständigkeit; nur Fakten aus dem Material, nichts erfinden, keine Namen von Personen. Nie über "
            + "Metadaten reden: keine Anzahl von Seiten, keine Größen, Versionsnummern oder Zeitstempel. " + SPOKEN
            + " Antworte nur mit gültigem JSON, ohne Markdown.";

    /**
     * Der Erklär-Podcast eines Großrechner-Programms zu seinen Diagrammen (Angelo 28.11.2026): zwei Stimmen gehen das
     * Programm von vorne bis hinten durch, Schritt für Schritt, während der Bildschirm die passende Ansicht zeigt und
     * den besprochenen Schritt markiert.
     */
    static final String PROGRAM_STYLE = "Du schreibst einen lockeren deutschen Erklär-Podcast im Stil von NotebookLM: "
            + "zwei Stimmen erklären gut gelaunt und unterhaltsam, wie ein Großrechner-Programm funktioniert, als "
            + "würden sie Kolleginnen und Kollegen, die die Programmiersprache nicht kennen, durch das Programm führen. "
            + "Auf dem Bildschirm läuft dazu ein Diagramm des Programms mit, und der Schritt, über den sie gerade "
            + "sprechen, ist markiert. Sie erklären den fachlichen Zweck: wozu das Programm da ist, was jeder Schritt "
            + "im Ablauf erreicht und warum, statt den Code Anweisung für Anweisung nachzuerzählen. Regeln: Nur Fakten "
            + "aus dem Material, nichts erfinden, keine Namen von Personen. Keine Variablen- oder Feldnamen, keine "
            + "Werte und keine Befehle vorlesen, außer sie tragen die fachliche Bedeutung; Programmnamen höchstens, "
            + "wenn sie für die Einordnung nötig sind. " + SPOKEN + " Antworte nur mit gültigem JSON, ohne Markdown.";

    /** Wofür eine Folge entsteht: Neuigkeiten eines Updates, die Erklärung einer Seite oder eines Bereichs. */
    public enum Format {
        /** Was es Neues gibt: jede Meldung genau einmal, Reihenfolge nach Spannung. */
        NEWS(STYLE, "Neuigkeiten", "Meldung", "Meldungen", "Was gibt es Neues bei uns",
                "Das erste Thema ist ein kurzer Einstieg mit Aufmacher: macht neugierig auf die spannendste Meldung.",
                "jede Meldung kommt in genau einem Thema vor. Ordne so, wie es am spannendsten und interessantesten "
                        + "ist, nicht nach Umfang.",
                "inhaltlich neu ist und was es bedeutet", "Heute schauen wir uns an, was es Neues gibt.",
                "Sagt nie, wo etwas steht: keine Namen von Spaces, Seiten oder Bereichen; die Stelle zeigt der Bericht "
                        + "auf dem Bildschirm (Angelo 22.11.2026). ", true, false),
        /** Was auf einer Seite steht: das Wesentliche, Unwichtiges darf wegfallen. */
        EXPLAINER(EXPLAINER_STYLE, "Seite zum Erklären", "Teil", "Teile", "Kurz erklärt",
                "Das erste Thema ist ein kurzer Einstieg: worum es geht und wozu man das braucht.",
                "jeder Teil kommt höchstens in einem Thema vor; Teile ohne wesentliche Aussage (reine Tabellen, "
                        + "Verzeichnisse, Historie, Formales) lässt du weg. Ordne so, dass man es gut versteht: erst das "
                        + "Große und Ganze, dann die Einzelheiten.",
                "erklären: das Wesentliche verständlich und mit Beispielen aus dem Material, statt alles aufzuzählen",
                "Heute erklären wir, worum es auf dieser Seite geht.",
                "Steht etwas auf einer Unterseite, nennt sie einmal knapp; die erklärte Seite selbst nennt ihr nicht "
                        + "immer wieder. ", false, true),
        /** Was ein ganzer Bereich enthält, für Neue: erst das Große und Ganze, dann die Themen. */
        AREA(AREA_STYLE, "Bereich zum Erklären", "Thema", "Themen", "Kurz erklärt",
                "Das erste Thema ist ein kurzer Einstieg: wozu es den Bereich gibt und was man dort findet.",
                "jedes Thema kommt höchstens einmal vor; Themen ohne wesentliche Aussage lässt du weg. Ordne so, dass "
                        + "man den Bereich gut versteht: erst das Große und Ganze, dann die Einzelheiten.",
                "erklären: das Wesentliche verständlich und mit Beispielen aus dem Material, statt alles aufzuzählen",
                "Heute erklären wir, worum es in diesem Bereich geht.",
                "Nennt eine Stelle nur, wenn sie beim Zurechtfinden hilft, und dann knapp. ", false, true),
        /**
         * Wie ein Programm funktioniert, zu seinen Diagrammen (Angelo 28.11.2026): Einführung mit dem Zusammenhang
         * (wer ruft es auf, was ruft es auf), dann jeder Schritt in seiner Reihenfolge, zuletzt ein Abschluss. Die KI
         * wählt je Thema die Ansicht; es gibt keine Bilder, das Diagramm ist das Bild.
         */
        PROGRAM(PROGRAM_STYLE, "Programm zum Erklären", "Schritt", "Schritte", "Programm erklärt",
                "Das erste Thema ist die Einführung: wozu das Programm da ist und wo es in der Kette steht (wer es "
                        + "aufruft, welche Programme es aufruft, welche Daten es benutzt), am besten mit der Mindmap.",
                "jeder Schritt kommt in genau einem Thema vor, und die Schritte kommen in ihrer Reihenfolge dran (1, "
                        + "2, 3 …), nie springen. Ein Thema erzählt einen Schritt oder mehrere aufeinanderfolgende, "
                        + "die fachlich zusammengehören.",
                "im Ablauf erreichen und warum, anschaulich und mit Beispielen, statt den Code nachzuerzählen",
                "Heute schauen wir uns an, wie dieses Programm funktioniert.",
                "Sagt ruhig „hier oben“, „jetzt“ oder „im nächsten Schritt“, der Bildschirm zeigt die Stelle. ", true,
                true);

        final String style;
        final String heading;
        final String one;
        final String many;
        final String episode;
        final String opening;
        final String coverage;
        final String content;
        final String greeting;
        /** Wie oft und wie der Ort vorkommt. */
        final String place;
        /** Jede Meldung muss vorkommen (fehlende werden ergänzt). */
        final boolean complete;
        /**
         * Ob das Modell erfährt, wo etwas steht (Space, Seite, Elternseiten). Die Neuigkeiten nicht: Verweise und
         * Space-Namen gehören nicht in den Sprechtext, die Stelle markiert die Leseansicht (Angelo 22.11.2026).
         */
        final boolean places;

        /**
         * Ob die Folge ein Programm erklärt: Schritte bleiben in ihrer Reihenfolge, jedes Thema hat eine Ansicht,
         * beliebig viele Themen (keine feste Grenze, Angelo 26.11.2026) und keine Bilder.
         */
        boolean program() {
            return this == PROGRAM;
        }

        /** Ob die Folge je Thema ein Bild bekommt; ein Programm-Podcast hat das Diagramm als Bild. */
        public boolean pictures() {
            return !program();
        }

        Format(String style, String heading, String one, String many, String episode, String opening,
               String coverage, String content, String greeting, String place, boolean complete, boolean places) {
            this.style = style;
            this.heading = heading;
            this.one = one;
            this.many = many;
            this.episode = episode;
            this.opening = opening;
            this.coverage = coverage;
            this.content = content;
            this.greeting = greeting;
            this.place = place;
            this.complete = complete;
            this.places = places;
        }
    }

    private final StepModel model;
    private final Pause pause;

    /** Wartet zwischen zwei Versuchen; wirft, wenn der Auftrag abgebrochen wird. */
    @FunctionalInterface
    public interface Pause {
        void before(int attempt);
    }

    public PodcastWriter(StepModel model, Pause pause) {
        this.model = Objects.requireNonNull(model, "model");
        this.pause = Objects.requireNonNull(pause, "pause");
    }

    // --- Stufe 1: Grobübersicht ---------------------------------------------------------------------------------

    /** Die Grobübersicht aus den Meldungen; nie leer, jede Meldung genau einem Thema zugeordnet. */
    public PodcastPlan outline(Material material) {
        Format format = material.format();
        StringBuilder prompt = new StringBuilder("# MATERIAL: ").append(format.heading).append(material.describe())
                .append('\n');
        if (!material.overview().isBlank()) {
            prompt.append("Überblick: ").append(cut(flat(material.overview()), 1200)).append('\n');
        }
        prompt.append(format.many).append(":\n");
        List<Story> stories = material.stories();
        for (int i = 0; i < stories.size(); i++) {
            Story story = stories.get(i);
            prompt.append('[').append(i + 1).append("] ").append(story.title()).append(": ")
                    .append(cut(flat(story.text()), MAX_STORY_BRIEF_CHARS));
            if (!material.place(story).isEmpty()) {
                prompt.append(" (").append(material.place(story)).append(')');
            }
            prompt.append('\n');
        }
        if (format.program() && !material.views().isEmpty()) {
            prompt.append("Ansichten, die der Bildschirm zeigen kann:\n");
            for (View view : material.views()) {
                prompt.append("- ").append(view.name()).append(": ").append(view.description()).append('\n');
            }
        }
        prompt.append("\n# AUFGABE\nPlane eine Folge \"").append(material.show() == null ? format.episode
                        : material.show()).append("\": einen packenden Titel und ")
                .append(format.program() ? "eine Einführung, dann so viele Themen, wie die Schritte brauchen, "
                        : "3 bis " + PodcastPlan.MAX_TOPICS + " Themen ").append("in Sendereihenfolge. ")
                .append(format.opening).append(" Das letzte ist ein kurzer Abschluss. Dazwischen erzählt jedes Thema ")
                .append(format == Format.NEWS ? "eine " : "einen ").append(format.one).append(" oder mehrere, die inhaltlich zusammenpassen; ")
                .append(format.coverage).append(" title nennt den Inhalt, nie eine Anzahl. angle: ein Satz, was daran "
                + "neu oder wichtig ist. energy: 0 ruhig und einordnend bis 1 lebhaft. stories: die Nummern der ")
                .append(format.many).append(", beim Einstieg und Abschluss leer.\nAntworte mit genau einem "
                + "JSON-Objekt: {\"title\":\"...\","
                + "\"topics\":[{\"title\":\"...\",\"angle\":\"ein Satz\",\"energy\":0.5,\"stories\":[1]}]}");
        if (format.program() && !material.views().isEmpty()) {
            prompt.append("\nJedes Thema hat zusätzlich view: die Ansicht, die während des Themas zu sehen ist, genau "
                    + "einer der Namen unter „Ansichten“; wähle für jedes Thema die, mit der man es am besten versteht "
                    + "(für Schritte meist die Ansicht mit den nummerierten Schritten). Und marks: Namen von Knoten, die "
                    + "in dieser Ansicht markiert werden sollen, wenn das Thema keine Schritte hat (etwa aufgerufene "
                    + "Programme), sonst leer. Beispiel eines Themas: {\"title\":\"...\",\"angle\":\"...\","
                    + "\"energy\":0.5,\"stories\":[],\"view\":\"").append(material.views().get(0).name())
                    .append("\",\"marks\":[]}");
        }
        List<String> repairs = new ArrayList<>();
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                PodcastPlan plan = readOutline(model.complete(format.style, prompt.toString()), stories.size(),
                        format, material.views(), repairs);
                if (plan != null) {
                    return plan;
                }
                repairs.add("Grobübersicht: Antwort " + attempt + " ohne Themen");
            } catch (RuntimeException e) {
                repairs.add("Grobübersicht: Versuch " + attempt + " gescheitert (" + e.getClass().getSimpleName()
                        + ")");
            }
            if (attempt < ATTEMPTS) {
                pause.before(attempt + 1);
            }
        }
        repairs.add("Grobübersicht ohne Modell aus den Meldungen");
        return fallbackOutline(material, repairs);
    }

    /**
     * Liest die Grobübersicht und sorgt dafür, dass jede Meldung genau einmal erzählt wird: doppelte Nummern fallen weg,
     * vergessene Meldungen bekommen ein eigenes Thema vor dem Abschluss (oder gehen zum letzten Thema davor, wenn kein
     * Platz ist).
     */
    static PodcastPlan readOutline(String answer, int storyCount, List<String> repairs) {
        return readOutline(answer, storyCount, true, repairs);
    }

    /** @param complete ob jede Meldung vorkommen muss; sonst dürfen unwichtige Teile fehlen (Erklär-Podcast) */
    static PodcastPlan readOutline(String answer, int storyCount, boolean complete, List<String> repairs) {
        return readOutline(answer, storyCount, complete ? Format.NEWS : Format.EXPLAINER, List.of(), repairs);
    }

    /**
     * @param format bestimmt, ob jede Meldung vorkommen muss und ob es ein Programm-Podcast ist (Schritte in ihrer
     *               Reihenfolge, Ansicht je Thema, keine feste Zahl an Themen)
     * @param views  die Ansichten, die ein Thema wählen darf; eine unbekannte fällt weg
     */
    static PodcastPlan readOutline(String answer, int storyCount, Format format, List<View> views,
                                   List<String> repairs) {
        boolean complete = format.complete;
        JsonNode root = json(answer);
        if (root == null || !root.path("topics").isArray()) {
            return null;
        }
        List<Topic> topics = new ArrayList<>();
        Set<Integer> told = new LinkedHashSet<>();
        for (JsonNode node : root.path("topics")) {
            String title = text(node, "title");
            if (title.isBlank()) {
                repairs.add("Grobübersicht: Thema ohne Titel übergangen");
                continue;
            }
            List<Integer> stories = new ArrayList<>();
            for (JsonNode number : node.path("stories")) {
                int story = number.asInt(0);
                if (story >= 1 && story <= storyCount && told.add(story)) {
                    stories.add(story);
                }
            }
            String view = format.program() ? view(text(node, "view"), views, repairs) : null;
            topics.add(new Topic(title, text(node, "angle"), node.path("energy").asDouble(0.5), strings(node,
                    "points"), stories, view, format.program() ? strings(node, "marks") : List.of()));
        }
        if (topics.isEmpty()) {
            return null;
        }
        if (format.program()) {
            topics = inOrder(topics, repairs);
        }
        if (!format.program() && topics.size() > PodcastPlan.MAX_TOPICS) {
            repairs.add("Grobübersicht: " + topics.size() + " Themen auf " + PodcastPlan.MAX_TOPICS + " gekürzt");
            List<Topic> kept = new ArrayList<>(topics.subList(0, PodcastPlan.MAX_TOPICS - 1));
            kept.add(topics.get(topics.size() - 1)); // der Abschluss bleibt
            told.clear();
            kept.forEach(topic -> told.addAll(topic.stories()));
            topics = kept;
        }
        List<Integer> missing = new ArrayList<>();
        for (int story = 1; story <= storyCount; story++) {
            if (!told.contains(story)) {
                missing.add(story);
            }
        }
        if (complete && !missing.isEmpty()) {
            repairs.add("Grobübersicht: Meldungen " + missing + " ergänzt");
            topics = format.program() ? withMissingSteps(topics, missing, views) : withMissing(topics, missing);
        }
        if (format.program()) {
            topics = oneStepEach(topics, repairs);
        }
        return new PodcastPlan(text(root, "title"), topics, repairs);
    }

    /** Die gewählte Ansicht, wenn es sie gibt (Groß-/Kleinschreibung egal), sonst {@code null}. */
    static String view(String chosen, List<View> views, List<String> repairs) {
        if (views.isEmpty()) {
            return chosen.isBlank() ? null : chosen;
        }
        for (View view : views) {
            if (view.name().equalsIgnoreCase(chosen.strip())) {
                return view.name();
            }
        }
        if (!chosen.isBlank()) {
            repairs.add("Grobübersicht: unbekannte Ansicht \"" + chosen + "\" übergangen");
        }
        return null;
    }

    /**
     * Die Schritte in ihrer Reihenfolge (Angelo 28.11.2026: „die Schritte wirklich durchgeht, 1, 2, 3“): Themen mit
     * Schritten werden nach ihrem ersten Schritt sortiert und ihre Schritte aufsteigend; Themen ohne Schritte
     * (Einführung, Abschluss, Überblicke dazwischen) behalten ihren Platz.
     */
    static List<Topic> inOrder(List<Topic> topics, List<String> repairs) {
        List<Topic> withSteps = new ArrayList<>();
        for (Topic topic : topics) {
            if (!topic.stories().isEmpty()) {
                withSteps.add(topic.withStories(topic.stories().stream().sorted().toList()));
            }
        }
        List<Topic> sorted = new ArrayList<>(withSteps);
        sorted.sort(java.util.Comparator.comparingInt(topic -> topic.stories().get(0)));
        // Verschränkte Themen ([1,3] und [2,4]) zusammenlegen, damit die Schritte über alle Themen aufsteigend laufen
        List<Topic> merged = new ArrayList<>();
        for (Topic topic : sorted) {
            Topic last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && topic.stories().get(0) < last.stories().get(last.stories().size() - 1)) {
                java.util.TreeSet<Integer> union = new java.util.TreeSet<>(last.stories());
                union.addAll(topic.stories());
                merged.set(merged.size() - 1, last.withStories(List.copyOf(union)));
            } else {
                merged.add(topic);
            }
        }
        List<Topic> result = new ArrayList<>();
        int next = 0;
        boolean changed = merged.size() != withSteps.size();
        for (Topic topic : topics) {
            if (topic.stories().isEmpty()) {
                result.add(topic);
            } else if (next < merged.size()) {
                Topic placed = merged.get(next++);
                changed |= !placed.equals(topic);
                result.add(placed);
            }
        }
        if (changed) {
            repairs.add("Grobübersicht: Schritte in ihre Reihenfolge gebracht");
        }
        return result;
    }

    /**
     * Je Schritt ein Thema (Angelo 30.11.2026: „er bleibt bei Schritt 1 stehen“): Das Diagramm folgt dem Thema, ein
     * Thema mit mehreren Schritten hätte die ganze Zeit nur seinen ersten markiert. Der erste Schritt behält den Titel
     * des Themas, die weiteren heißen „Schritt n“; Ansicht und Blickwinkel gehen mit.
     */
    static List<Topic> oneStepEach(List<Topic> topics, List<String> repairs) {
        List<Topic> result = new ArrayList<>();
        boolean split = false;
        for (Topic topic : topics) {
            if (topic.stories().size() <= 1) {
                result.add(topic);
                continue;
            }
            split = true;
            for (int i = 0; i < topic.stories().size(); i++) {
                int step = topic.stories().get(i);
                result.add(new Topic(i == 0 ? topic.title() : "Schritt " + step, topic.angle(), topic.energy(),
                        i == 0 ? topic.points() : List.of(), List.of(step), topic.view(),
                        i == 0 ? topic.marks() : List.of()));
            }
        }
        if (split) {
            repairs.add("Grobübersicht: je Schritt ein Thema");
        }
        return result;
    }

    /**
     * Vergessene Schritte eines Programm-Podcasts: jeder als eigenes Thema an seinem Platz in der Reihenfolge (vor dem
     * ersten Thema mit einem späteren Schritt, sonst vor dem Abschluss), mit der Ansicht der Schritte daneben.
     */
    static List<Topic> withMissingSteps(List<Topic> topics, List<Integer> missing, List<View> views) {
        List<Topic> result = new ArrayList<>(topics);
        String fallback = views.isEmpty() ? null : views.get(0).name();
        steps:
        for (int step : missing) {
            int at = result.size() >= 2 ? result.size() - 1 : result.size();
            for (int i = 0; i < result.size(); i++) {
                List<Integer> stories = result.get(i).stories();
                if (stories.isEmpty()) {
                    continue;
                }
                if (stories.get(0) < step && step < stories.get(stories.size() - 1)) {
                    // mitten in einem Thema ([1,3] ohne 2): dort einreihen, sonst käme er nach Schritt 3
                    java.util.TreeSet<Integer> with = new java.util.TreeSet<>(stories);
                    with.add(step);
                    result.set(i, result.get(i).withStories(List.copyOf(with)));
                    continue steps;
                }
                if (stories.get(0) > step) {
                    at = i;
                    break;
                }
            }
            result.add(at, new Topic("Schritt " + step, "", 0.5, List.of(), List.of(step),
                    stepView(result, at, fallback), List.of()));
        }
        return result;
    }

    /** Die Ansicht des nächsten (sonst vorigen) Themas mit Schritten, sonst {@code fallback}. */
    private static String stepView(List<Topic> topics, int from, String fallback) {
        for (int i = from; i < topics.size(); i++) {
            if (!topics.get(i).stories().isEmpty() && topics.get(i).view() != null) {
                return topics.get(i).view();
            }
        }
        for (int i = Math.min(from, topics.size()) - 1; i >= 0; i--) {
            if (!topics.get(i).stories().isEmpty() && topics.get(i).view() != null) {
                return topics.get(i).view();
            }
        }
        return fallback;
    }

    /** Vergessene Meldungen: je eine als Thema vor dem Abschluss, bei vollem Plan an das letzte mittlere Thema. */
    private static List<Topic> withMissing(List<Topic> topics, List<Integer> missing) {
        List<Topic> result = new ArrayList<>(topics);
        int closing = result.size() >= 2 ? result.size() - 1 : result.size();
        for (int story : missing) {
            if (result.size() < PodcastPlan.MAX_TOPICS) {
                result.add(closing, new Topic("Außerdem neu", "", 0.5, List.of(), List.of(story)));
                closing++;
            } else {
                int target = Math.max(1, closing - 1);
                Topic topic = result.get(target);
                List<Integer> stories = new ArrayList<>(topic.stories());
                stories.add(story);
                result.set(target, new Topic(topic.title(), topic.angle(), topic.energy(), topic.points(), stories));
            }
        }
        return result;
    }

    /** Ein Einstieg, je Meldung ein Thema (gebündelt, wenn es mehr sind als Platz), ein Abschluss. */
    static PodcastPlan fallbackOutline(Material material, List<String> repairs) {
        List<Topic> topics = new ArrayList<>();
        if (material.format().program()) {
            // Einführung mit der ersten Ansicht (Überblick), je Schritt ein Thema mit der letzten (den Schritten).
            List<View> views = material.views();
            String overview = views.isEmpty() ? null : views.get(0).name();
            String steps = views.isEmpty() ? null : views.get(views.size() - 1).name();
            topics.add(new Topic("Einführung", "Wozu das Programm da ist und wo es steht", 0.6, List.of(), List.of(),
                    overview, List.of()));
            for (int i = 0; i < material.stories().size(); i++) {
                topics.add(new Topic(material.stories().get(i).title(), "", 0.5, List.of(), List.of(i + 1), steps,
                        List.of()));
            }
            topics.add(new Topic("Abschluss", "Was man mitnehmen sollte", 0.4, List.of(), List.of(), overview,
                    List.of()));
            return new PodcastPlan(null, topics, repairs);
        }
        topics.add(new Topic("Einstieg", "Worum es heute geht", 0.6, List.of(), List.of()));
        int slots = PodcastPlan.MAX_TOPICS - 2;
        List<Story> stories = material.stories();
        for (int slot = 0; slot < Math.min(slots, stories.size()); slot++) {
            List<Integer> numbers = new ArrayList<>();
            for (int i = slot; i < stories.size(); i += slots) {
                numbers.add(i + 1);
            }
            topics.add(new Topic(stories.get(slot).title(), "", 0.5, List.of(), numbers));
        }
        topics.add(new Topic("Abschluss", "Was man mitnehmen sollte", 0.4, List.of(), List.of()));
        return new PodcastPlan(null, topics, repairs);
    }

    // --- Stufe 2: Abschnitte je Thema ---------------------------------------------------------------------------

    /** Die Abschnitte eines Themas mit ihren Sprecherwechseln; nie leer. */
    public List<Segment> segments(Material material, PodcastPlan plan, int topicIndex, Voices voices,
                                  List<String> repairs) {
        Topic topic = plan.topics().get(topicIndex);
        boolean edge = topicIndex == 0 || topicIndex == plan.topics().size() - 1;
        String prompt = planText(plan, voices) + topicMaterial(material, plan, topicIndex) + "\n# AUFGABE\nPlane Thema "
                + (topicIndex + 1) + " \"" + topic.title() + "\" genauer: "
                + (edge ? "genau 1 kurzer Abschnitt" : "1 bis " + PodcastPlan.MAX_SEGMENTS + " Abschnitte, je nach "
                + "Stoff; jeder Abschnitt erzählt etwas anderes. Zusammen erzählen die Abschnitte jeden wichtigen "
                + "Fakt der " + material.format().many + " (jede Regel, jede Stufe, jeden Schritt eines Ablaufs), "
                + "keinen doppelt")
                + ", je Abschnitt 2 bis " + PodcastPlan.MAX_BEATS + " Wortbeiträge mit Sprecherwechsel. speaker ist "
                + "\"host\" (" + voices.host() + ", führt durch die Folge) oder \"cohost\" (" + voices.cohost()
                + ", fragt nach, ordnet ein). intent sagt konkret, welchen Inhalt der Beitrag erzählt (etwa \"erklärt, "
                + "was die neue Prüfung vor dem Start verhindert\"), nie Metadaten. Der letzte Beitrag eines "
                + "Abschnitts ist nie eine offene Frage.\nAntworte mit genau einem "
                + "JSON-Objekt: {\"segments\":[{\"title\":\"...\",\"beats\":[{\"speaker\":\"host\",\"intent\":"
                + "\"...\"}]}]}";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                List<Segment> segments = readSegments(model.complete(material.format().style, prompt), edge,
                        repairs);
                if (!segments.isEmpty()) {
                    return segments;
                }
                repairs.add("Thema " + (topicIndex + 1) + ": Antwort " + attempt + " ohne Abschnitte");
            } catch (RuntimeException e) {
                repairs.add("Thema " + (topicIndex + 1) + ": Versuch " + attempt + " gescheitert ("
                        + e.getClass().getSimpleName() + ")");
            }
            if (attempt < ATTEMPTS) {
                pause.before(attempt + 1);
            }
        }
        repairs.add("Thema " + (topicIndex + 1) + ": Abschnitt ohne Modell");
        return List.of(fallbackSegment(topic));
    }

    static List<Segment> readSegments(String answer, boolean single, List<String> repairs) {
        JsonNode root = json(answer);
        List<Segment> segments = new ArrayList<>();
        if (root == null || !root.path("segments").isArray()) {
            return segments;
        }
        for (JsonNode node : root.path("segments")) {
            List<Beat> beats = new ArrayList<>();
            Speaker next = Speaker.HOST;
            for (JsonNode beat : node.path("beats")) {
                Speaker speaker = Speaker.parse(text(beat, "speaker"), next);
                beats.add(new Beat(speaker, text(beat, "intent")));
                next = speaker.other();
                if (beats.size() == PodcastPlan.MAX_BEATS) {
                    break;
                }
            }
            if (beats.isEmpty()) {
                repairs.add("Abschnitt ohne Beiträge übergangen");
                continue;
            }
            segments.add(new Segment(text(node, "title"), beats));
            if (segments.size() == (single ? 1 : PodcastPlan.MAX_SEGMENTS)) {
                break;
            }
        }
        return segments;
    }

    static Segment fallbackSegment(Topic topic) {
        return new Segment(topic.title(), List.of(new Beat(Speaker.HOST, "erzählt, was neu ist"),
                new Beat(Speaker.COHOST, "ordnet ein, was das bedeutet")));
    }

    // --- Stufe 3: gesprochener Text -----------------------------------------------------------------------------

    /**
     * Der gesprochene Text eines Abschnitts nach seinem Plan; nie leer.
     *
     * @param segments alle Abschnitte des Themas, damit jeder seinen Teil erzählt und nicht den der anderen
     * @param before   der Plan des Abschnitts davor ({@code null} am Anfang), damit der Übergang passt, auch wenn beide
     *                 gleichzeitig entstehen
     */
    public List<Turn> script(Material material, PodcastPlan plan, int topicIndex, List<Segment> segments,
                             int segmentIndex, Segment before, boolean last, Voices voices, List<String> repairs) {
        Topic topic = plan.topics().get(topicIndex);
        Segment segment = segments.get(segmentIndex);
        boolean first = topicIndex == 0 && segmentIndex == 0;
        StringBuilder prompt = new StringBuilder(planText(plan, voices));
        prompt.append(topicMaterial(material, plan, topicIndex));
        prompt.append("\n# ABSCHNITT\nThema ").append(topicIndex + 1).append(" \"").append(topic.title())
                .append("\", Abschnitt ").append(segmentIndex + 1).append(" von ").append(segments.size())
                .append(" \"").append(segment.title()).append("\", Energie ")
                .append(String.format(Locale.ROOT, "%.1f", topic.energy())).append('\n');
        if (segments.size() > 1) {
            List<String> others = new ArrayList<>();
            for (int i = 0; i < segments.size(); i++) {
                if (i != segmentIndex) {
                    others.add("\"" + segments.get(i).title() + "\"");
                }
            }
            prompt.append("Die anderen Abschnitte dieses Themas erzählen ").append(String.join(", ", others))
                    .append("; das gehört nicht hierher.\n");
        }
        prompt.append(first ? "Davor: nichts, das ist der Anfang der Folge; begrüßt kurz" + greeting(material) + ".\n"
                : "Davor endete der Abschnitt \"" + (before == null ? "" : before.title()) + "\"; schließt natürlich "
                + "daran an, ohne neu zu begrüßen und ohne den Überblick zu wiederholen.\n");
        if (last) {
            prompt.append("Das ist der letzte Abschnitt: verabschiedet euch kurz.\n");
        }
        if (topic.view() != null) {
            prompt.append("Auf dem Bildschirm ist dabei die Ansicht „").append(topic.view()).append("“ zu sehen")
                    .append(topic.stories().isEmpty() ? "" : ", der besprochene Schritt ist markiert")
                    .append("; ihr dürft darauf Bezug nehmen.\n");
        }
        prompt.append("Beiträge in dieser Reihenfolge:\n");
        for (Beat beat : segment.beats()) {
            prompt.append("- ").append(name(beat.speaker(), voices)).append(": ").append(beat.intent()).append('\n');
        }
        prompt.append("\n# AUFGABE\nSchreibe genau diese Beiträge als gesprochenen Text, je Beitrag 1 bis 3 kurze Sätze, "
                + "höchstens ").append(MAX_TURN_CHARS).append(" Zeichen, Umgangssprache. ");
        if (topic.stories().isEmpty()) {
            prompt.append("Erzählt keine ").append(material.format().many).append(" im Detail, die kommen in "
                    + "ihren eigenen Themen. ");
        } else {
            prompt.append("Erzählt anschaulich, was die ").append(material.format().many)
                    .append(" dieses Themas ").append(material.format().content).append(", mit den konkreten "
                    + "Fakten (Regeln, Stufen, Schritte) statt allgemeiner Worte. ").append(material.format().place);
            if (segmentIndex == segments.size() - 1) {
                prompt.append("Das ist der letzte Abschnitt des Themas: was aus seinen ")
                        .append(material.format().many).append(" Wichtiges noch nicht erzählt ist, gehört hierher. ");
            }
        }
        prompt.append("Jede Frage wird im selben Abschnitt beantwortet; der letzte Beitrag ist keine Frage. ");
        prompt.append("Keine Anzahl von Seiten oder Änderungen, keine Größen, keine Aufzählungen, keine Abkürzungen, "
                + "die man nicht sprechen kann, keine Regieanweisungen.\n");
        boolean code = material.format().program() && !topic.stories().isEmpty();
        if (code) {
            // Angelo 30.11.2026: Das Diagramm folgt den erklärten Zeilen (Schritt wählen, Code gelb markieren).
            prompt.append("Geht den Code der Schritte in seiner Reihenfolge durch. Gib bei jedem Beitrag, der "
                    + "Programmcode erklärt, in \"lines\" die Nummern der erklärten Zeilen an (wie sie vor dem Code "
                    + "stehen, etwa \"175-180\"); Beiträge ohne Bezug zum Code lassen \"lines\" weg. Die Nummern "
                    + "werden nicht gesprochen.\n");
        }
        prompt.append("Antworte mit genau einem JSON-Objekt: ").append(code
                ? "{\"turns\":[{\"speaker\":\"host\",\"text\":\"...\",\"lines\":\"175-180\"}]}"
                : "{\"turns\":[{\"speaker\":\"host\",\"text\":\"...\"}]}");
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                List<Turn> turns = readTurns(model.complete(material.format().style, prompt.toString()), segment);
                if (!turns.isEmpty()) {
                    return withoutOpenQuestion(turns, segment, repairs);
                }
                repairs.add("Abschnitt \"" + segment.title() + "\": Antwort " + attempt + " ohne Text");
            } catch (RuntimeException e) {
                repairs.add("Abschnitt \"" + segment.title() + "\": Versuch " + attempt + " gescheitert ("
                        + e.getClass().getSimpleName() + ")");
            }
            if (attempt < ATTEMPTS) {
                pause.before(attempt + 1);
            }
        }
        repairs.add("Abschnitt \"" + segment.title() + "\": Text ohne Modell aus den Meldungen");
        return fallbackScript(material, topic, first, last);
    }

    /**
     * Ein Abschnitt endet nie mit einer offenen Frage: Die Abschnitte entstehen gleichzeitig, der nächste beantwortet sie
     * also nicht. Eine Frage am Ende fällt weg.
     */
    static List<Turn> withoutOpenQuestion(List<Turn> turns, Segment segment, List<String> repairs) {
        List<Turn> result = new ArrayList<>(turns);
        while (result.size() > 1 && result.get(result.size() - 1).text().strip().endsWith("?")) {
            result.remove(result.size() - 1);
            repairs.add("Abschnitt \"" + segment.title() + "\": offene Frage am Ende weggelassen");
        }
        return result;
    }

    static List<Turn> readTurns(String answer, Segment segment) {
        JsonNode root = json(answer);
        List<Turn> turns = new ArrayList<>();
        if (root == null || !root.path("turns").isArray()) {
            return turns;
        }
        int index = 0;
        for (JsonNode node : root.path("turns")) {
            Speaker planned = index < segment.beats().size() ? segment.beats().get(index).speaker()
                    : turns.isEmpty() ? Speaker.HOST : turns.get(turns.size() - 1).speaker().other();
            String text = spoken(text(node, "text"));
            if (!text.isBlank()) {
                turns.add(new Turn(Speaker.parse(text(node, "speaker"), planned), text, lines(node.path("lines"))));
            }
            index++;
        }
        return turns;
    }

    /** Die erklärten Zeilen eines Beitrags als „von-bis“ („175-180“, [175, 180] oder 175), {@code null} ohne. */
    static String lines(JsonNode node) {
        List<Integer> numbers = new ArrayList<>();
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isArray()) {
            node.forEach(each -> numbers.addAll(numbers(each.isNumber() ? String.valueOf(each.asLong())
                    : each.asString())));
        } else if (node.isNumber()) {
            numbers.add((int) node.asLong());
        } else {
            numbers.addAll(numbers(node.asString()));
        }
        numbers.removeIf(number -> number < 1);
        if (numbers.isEmpty()) {
            return null;
        }
        int from = numbers.stream().min(Integer::compare).orElseThrow();
        int to = numbers.stream().max(Integer::compare).orElseThrow();
        return from == to ? String.valueOf(from) : from + "-" + to;
    }

    private static List<Integer> numbers(String text) {
        List<Integer> numbers = new ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d{1,7}").matcher(text == null ? ""
                : text);
        while (matcher.find()) {
            numbers.add(Integer.parseInt(matcher.group()));
        }
        return numbers;
    }

    /** Die Meldungen des Themas, abwechselnd vorgelesen; am Anfang eine Begrüßung, am Ende ein Abschied. */
    static List<Turn> fallbackScript(Material material, Topic topic, boolean first, boolean last) {
        List<Turn> turns = new ArrayList<>();
        Speaker speaker = Speaker.HOST;
        if (first) {
            turns.add(new Turn(speaker, (material.show() == null ? "Hallo und willkommen! "
                    : "Hallo und willkommen zum " + material.show() + "! ") + material.format().greeting));
            speaker = speaker.other();
        }
        List<Story> stories = material.stories(topic);
        if (stories.isEmpty()) {
            turns.add(new Turn(speaker, first ? "Los geht es mit: " + topic.title() + "." : topic.title() + "."));
            speaker = speaker.other();
        }
        for (Story story : stories) {
            // Der Ort hat höchstens ein Drittel des Beitrags: lange Seitentitel lassen dem Inhalt immer Platz.
            String where = material.place(story).isEmpty() ? ""
                    : " Zu finden " + cut(material.place(story), MAX_TURN_CHARS / 3) + ".";
            turns.add(new Turn(speaker, cut(spoken(story.title() + ": " + flat(story.text())), MAX_TURN_CHARS
                    - where.length()) + where));
            speaker = speaker.other();
        }
        for (String point : topic.points()) {
            turns.add(new Turn(speaker, cut(spoken(point), MAX_TURN_CHARS)));
            speaker = speaker.other();
        }
        if (last) {
            turns.add(new Turn(speaker, "Das war es für heute. Danke fürs Zuhören und bis zum nächsten Mal!"));
        }
        return turns;
    }

    // --- Material -----------------------------------------------------------------------------------------------

    /**
     * Woraus der Podcast entsteht; nur Text, den der Aufrufer sehen darf.
     *
     * @param overview der Überblick in wenigen Sätzen
     * @param stories  die Meldungen, je ein Thema der Zusammenfassung
     * @param scope    die Ebene, etwa „Space Betrieb“ oder „Seite „Handbuch““, {@code null} für die ganze Quelle
     * @param format   Neuigkeiten oder Erklärung einer Seite
     * @param show     wie die Sendung heißt, nach der Art der Quelle, etwa „Confluence-Update“ (Angelo 22.11.2026);
     *                 nie ein Servername, {@code null} ohne Namen
     */
    /**
     * @param storyChars so viel vom Text jeder Meldung geht beim Planen der Abschnitte und beim Schreiben an das Modell
     *                   (Seiten-Podcast: die Einstellung „Podcast – Lesen“, sonst {@link #MAX_STORY_CHARS})
     */
    public record Material(String overview, List<Story> stories, String scope, Format format, String show,
                           int storyChars, List<View> views) {
        public Material {
            views = views == null ? List.of() : List.copyOf(views);
            overview = overview == null ? "" : overview;
            stories = List.copyOf(stories);
            format = format == null ? Format.NEWS : format;
            show = show == null || show.isBlank() ? null : show.strip();
            if (storyChars < 1) {
                throw new IllegalArgumentException("storyChars muss mindestens 1 sein");
            }
        }

        public Material(String overview, List<Story> stories, String scope, Format format, String show,
                        int storyChars) {
            this(overview, stories, scope, format, show, storyChars, List.of());
        }

        public Material(String overview, List<Story> stories, String scope, Format format, String show) {
            this(overview, stories, scope, format, show, MAX_STORY_CHARS);
        }

        public Material(String overview, List<Story> stories, String scope, Format format) {
            this(overview, stories, scope, format, null);
        }

        /** Dasselbe Material für die Sendung {@code show}. */
        public Material withShow(String show) {
            return new Material(overview, stories, scope, format, show, storyChars, views);
        }

        /** Dasselbe Material, von jeder Meldung bis zu {@code chars} Zeichen an das Modell. */
        public Material withStoryChars(int chars) {
            return new Material(overview, stories, scope, format, show, chars, views);
        }

        /** Dasselbe Material mit den Ansichten, die ein Thema wählen darf (Programm-Podcast). */
        public Material withViews(List<View> views) {
            return new Material(overview, stories, scope, format, show, storyChars, views);
        }

        /** Neuigkeiten eines Updates. */
        public Material(String overview, List<Story> stories, String scope) {
            this(overview, stories, scope, Format.NEWS);
        }

        /** Die Ebene für das Modell; leer, wenn das Format keine Orte nennt. */
        String describe() {
            return !format.places || scope == null || scope.isBlank() ? "" : " (" + scope + ")";
        }

        /** Wo die Meldung steht, für das Modell; leer, wenn das Format keine Orte nennt. */
        String place(Story story) {
            return format.places ? story.place() : "";
        }

        /** Alle Seiten, deren Text in die Meldungen einging, ohne Wiederholung. */
        public List<String> pageIds() {
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            stories.forEach(story -> ids.addAll(story.pageIds()));
            return List.copyOf(ids);
        }

        /** Die Meldungen eines Themas, ungültige Nummern übergangen. */
        public List<Story> stories(Topic topic) {
            List<Story> result = new ArrayList<>();
            for (int number : topic.stories()) {
                if (number >= 1 && number <= stories.size()) {
                    result.add(stories.get(number - 1));
                }
            }
            return result;
        }
    }

    /**
     * Eine Meldung: ein Thema der Zusammenfassung.
     *
     * @param title   kurzer Titel
     * @param text    der Inhalt, die ausführliche Fassung, wenn es sie gibt
     * @param places  wo es steht, etwa „auf der Seite „Eskalation“ im Space Betrieb, unter Handbuch“
     * @param pageIds die Seiten der Meldung (für Bilder und Verweise), in der Reihenfolge der Zusammenfassung
     */
    public record Story(String title, String text, List<String> places, List<String> pageIds) {
        public Story {
            title = title == null || title.isBlank() ? "Neu" : title.strip();
            text = text == null ? "" : text.strip();
            places = places == null ? List.of() : List.copyOf(places);
            pageIds = pageIds == null ? List.of() : List.copyOf(pageIds);
        }

        public Story(String title, String text, List<String> places) {
            this(title, text, places, List.of());
        }

        /** Die Orte als ein Halbsatz, höchstens {@link #MAX_PLACES}. */
        String place() {
            if (places.isEmpty()) {
                return "";
            }
            List<String> shown = places.subList(0, Math.min(MAX_PLACES, places.size()));
            return String.join("; ", shown) + (places.size() > MAX_PLACES ? " und weitere Seiten" : "");
        }
    }

    /**
     * Eine Ansicht, die der Bildschirm während eines Themas zeigen kann (Programm-Podcast).
     *
     * @param name        wie Plan und Anzeige sie nennen, etwa „Mindmap“
     * @param description was man darin sieht, für die Planung
     */
    public record View(String name, String description) {
        public View {
            Objects.requireNonNull(name, "name");
            description = description == null ? "" : description.strip();
        }
    }

    /** Die Namen der beiden Stimmen, wie sie sich im Gespräch nennen. */
    public record Voices(String host, String cohost) {
        public Voices {
            host = host == null || host.isBlank() ? "Gastgeberin" : host.replace('_', ' ');
            cohost = cohost == null || cohost.isBlank() ? "Co-Host" : cohost.replace('_', ' ');
        }
    }

    // --- Hilfen -------------------------------------------------------------------------------------------------

    /**
     * Wie die Begrüßung die Sendung nennt (Angelo 22.11.2026): nach der Art der Quelle, etwa „Willkommen zum
     * Confluence-Update“, nie mit einem selbst erdachten Sendungsnamen oder einem Servernamen.
     */
    static String greeting(Material material) {
        return material.show() == null ? "" : " mit „Willkommen zum " + material.show() + "“; so heißt die Sendung, "
                + "nennt sie nicht anders und nennt keine Server- oder Rechnernamen";
    }

    private static String planText(PodcastPlan plan, Voices voices) {
        StringBuilder text = new StringBuilder("# PLAN DER FOLGE \"").append(plan.title()).append("\"\nStimmen: ")
                .append(voices.host()).append(" (host) und ").append(voices.cohost()).append(" (cohost)\n");
        for (int i = 0; i < plan.topics().size(); i++) {
            Topic topic = plan.topics().get(i);
            text.append(i + 1).append(". ").append(topic.title())
                    .append(topic.angle().isEmpty() ? "" : " – " + topic.angle()).append('\n');
        }
        return text.toString();
    }

    /**
     * Was ein Thema erzählen darf: seine Meldungen im Volltext mit Ort. Der Einstieg kennt den Überblick und die
     * Titel der Themen, die folgen; der Abschluss nur die Titel.
     */
    static String topicMaterial(Material material, PodcastPlan plan, int topicIndex) {
        Topic topic = plan.topics().get(topicIndex);
        List<Story> stories = material.stories(topic);
        StringBuilder text = new StringBuilder("\n# MATERIAL DIESES THEMAS").append(material.describe()).append('\n');
        if (stories.isEmpty()) {
            if ((topicIndex == 0 || material.format().program()) && !material.overview().isBlank()) {
                text.append("Überblick: ").append(cut(flat(material.overview()), 1200)).append('\n');
            }
            text.append(material.format().program() && topicIndex > 0 && topicIndex < plan.topics().size() - 1
                    ? "Gebt einen Überblick, ohne einzelne Schritte schon im Detail zu erzählen.\n"
                    : topicIndex == 0 ? (material.format().program() ? "Erklärt, wozu das Programm da ist und wo es in "
                    + "der Kette steht: wer es aufruft, welche Programme es selbst aufruft und welche Daten es "
                    + "benutzt. Macht neugierig auf die Schritte, ohne sie schon zu erzählen.\n"
                    : "Macht neugierig auf die folgenden Themen, ohne sie schon zu erzählen.\n")
                    : "Rundet die Folge ab: nennt zu jedem Thema der Folge in einem Halbsatz konkret, was man "
                    + "mitnehmen sollte, ohne allgemeine Worte wie Effizienz oder Struktur.\n");
            if (topicIndex > 0) {
                for (Story story : material.stories()) {
                    text.append("- ").append(story.title()).append('\n');
                }
            }
            return text.toString();
        }
        for (Story story : stories) {
            text.append(material.format().one).append(" \"").append(story.title()).append("\"");
            if (!material.place(story).isEmpty()) {
                text.append(" – steht ").append(material.place(story));
            }
            text.append(":\n").append(cut(story.text(), material.storyChars())).append('\n');
        }
        return text.toString();
    }

    private static String name(Speaker speaker, Voices voices) {
        return speaker == Speaker.HOST ? voices.host() + " (host)" : voices.cohost() + " (cohost)";
    }

    /** Entfernt Sprecherpräfixe, Markdown und Regieanweisungen in Klammern, die eine Stimme sonst mitliest. */
    static String spoken(String text) {
        String result = text.replaceAll("(?s)\\*\\*|__|`|#+\\s", "")
                .replaceAll("\\[[^\\]]{0,60}\\]", "")
                .replaceAll("^\\s*\\w{1,20}\\s*:\\s+", "")
                .replaceAll("\\s+", " ").strip();
        return cut(result, MAX_TURN_CHARS * 2);
    }

    static String flat(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    static JsonNode json(String answer) {
        if (answer == null) {
            return null;
        }
        int start = answer.indexOf('{');
        int end = answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return JSON.readTree(answer.substring(start, end + 1));
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString().strip() : value.isNumber() ? value.asString() : "";
    }

    private static List<String> strings(JsonNode node, String field) {
        List<String> values = new ArrayList<>();
        for (JsonNode value : node.path(field)) {
            if (value.isString() && !value.asString().isBlank()) {
                values.add(value.asString().strip());
            }
        }
        return values;
    }

    static String cut(String text, int max) {
        if (max < 2) {
            return text.isEmpty() ? text : "…";
        }
        if (text.length() <= max) {
            return text;
        }
        int space = text.lastIndexOf(' ', max - 1);
        return text.substring(0, space > max / 2 ? space : max - 1) + "…";
    }
}
