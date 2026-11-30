package com.aresstack.spaceharvester.mainframe.diagram;

import com.aresstack.spaceharvester.mainframe.calltree.CallTreeNode;
import com.aresstack.spaceharvester.mainframe.calltree.CodeAnalyticsService;
import com.aresstack.spaceharvester.mainframe.calltree.SourceResolver;
import com.aresstack.spaceharvester.mainframe.diagram.OutlineToMermaidConverter.DiagramType;
import com.aresstack.spaceharvester.mainframe.model.JclElement;
import com.aresstack.spaceharvester.mainframe.model.JclElementType;
import com.aresstack.spaceharvester.mainframe.model.JclOutlineModel;
import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import com.aresstack.spaceharvester.mainframe.parser.DdmParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Mermaid-Quelltext zu einem Großrechner-Quelltext, wie {@code SplitPreviewTab.parseMermaidFromOutline} in
 * MainframeMate: DDM immer als ER-Diagramm, sonst Gliederung parsen und in den gewählten Diagrammtyp umsetzen; die
 * Mindmap mit rekursivem Aufrufbaum bis zur gewählten Tiefe, das ER-Diagramm eines Natural-Programms mit den DDMs
 * seiner VIEWs. Bringt der gewählte Typ nichts, gilt „Struktur“. Ohne Swing, darf blockieren (Auflösen von Quellen).
 */
public final class SourceDiagrams {

    private static final Logger LOG = Logger.getLogger(SourceDiagrams.class.getName());

    /**
     * Ergebnis einer Umsetzung.
     *
     * @param mermaid   Mermaid-Quelltext, leer wenn nichts erzeugbar war
     * @param type      Typ, der tatsächlich erzeugt wurde (ER bei DDM, Struktur als Rückfall)
     * @param collapsed ob kompakt erzeugt wurde (große Modelle schalten das selbst ein)
     */
    public record Result(Optional<String> mermaid, DiagramType type, boolean collapsed,
                         java.util.Map<String, FlowLabels.Detail> details, java.util.Set<String> waiting) {

        public Result {
            details = details == null ? java.util.Map.of() : java.util.Map.copyOf(details);
            waiting = waiting == null ? java.util.Set.of() : java.util.Set.copyOf(waiting);
        }

        public Result(Optional<String> mermaid, DiagramType type, boolean collapsed,
                java.util.Map<String, FlowLabels.Detail> details) {
            this(mermaid, type, collapsed, details, null);
        }

        public Result(Optional<String> mermaid, DiagramType type, boolean collapsed) {
            this(mermaid, type, collapsed, null);
        }
    }

    private SourceDiagrams() {
    }

    /** Ob der Text Mermaid-Quelltext ist (erstes Wort ein Mermaid-Diagrammtyp), wie in MainframeMate. */
    public static boolean isMermaid(String content) {
        if (content == null || content.trim().isEmpty()) {
            return false;
        }
        String firstWord = content.trim().split("[\\s({]+")[0].toLowerCase(Locale.ROOT);
        for (String keyword : new String[] {"flowchart", "graph", "sequencediagram", "classdiagram", "erdiagram",
                "statediagram", "pie", "gantt", "gitgraph", "mindmap", "timeline", "sankey", "xychart", "block",
                "c4context", "c4container", "c4component", "c4deployment", "journey", "quadrantchart",
                "requirementdiagram", "packet"}) {
            if (firstWord.startsWith(keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param content      Quelltext
     * @param sourceName   Name mit Endung (Sprache, DDM-Name)
     * @param language     gewählte oder erkannte Sprache; leer = an Name und Inhalt erkennen
     * @param type         gewünschter Diagrammtyp
     * @param mindmapDepth Tiefe des Aufrufbaums der Mindmap (0 = flach)
     * @param collapsed    kompakte Darstellung gewünscht
     * @param resolver     löst Aufrufziele und DDM-Namen zu Quelltext auf; {@code null} = keine Auflösung
     */
    public static Result generate(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, SourceResolver resolver) {
        return generate(content, sourceName, language, type, mindmapDepth, collapsed, true, resolver);
    }

    /**
     * Wie oben; mit {@code autoCollapse = false} gilt {@code collapsed} genau so, wie verlangt, auch bei großen
     * Quelltexten (ausdrücklich „Details einblenden“, Export des vollständigen Diagramms).
     */
    public static Result generate(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver) {
        return generate(content, sourceName, language, type, mindmapDepth, collapsed, autoCollapse, resolver, null);
    }

    /** Use the resolved outline of the same source snapshot when available. */
    public static Result generate(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver,
            Outline preparedOutline) {
        return generate(content, sourceName, language, type, mindmapDepth, collapsed, autoCollapse, resolver,
                preparedOutline, true);
    }

    /**
     * Wie oben; {@code ai = false} beschriftet ohne KI-Aufrufe (schnelles erstes Bild), {@code true} mit der
     * eingeschalteten KI-Beschreibung ({@link OutlineToMermaidConverter#blockLabelSummarizer()}). Aufgerufene
     * Programme werden in beiden Fällen über {@code resolver} geladen, damit ihre eigenen Aufrufe erscheinen.
     */
    public static Result generate(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver,
            Outline preparedOutline, boolean ai) {
        return generate(content, sourceName, language, type, mindmapDepth, collapsed, autoCollapse, resolver,
                preparedOutline, ai, null);
    }

    /** Fortschritt der KI-Fragen eines Diagramms: so viele beantwortet von so vielen. */
    @FunctionalInterface
    public interface Progress {
        void answered(int done, int total);
    }

    /** Wie oben; {@code progress} (darf {@code null} sein) hört, wie viele KI-Fragen schon beantwortet sind. */
    public static Result generate(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver,
            Outline preparedOutline, boolean ai, Progress progress) {
        Labelling labelling = labelling(content, sourceName, language, type, mindmapDepth, collapsed, autoCollapse,
                resolver, preparedOutline, ai, progress);
        if (!labelling.asks()) {
            return labelling.first();
        }
        labelling.run(null, null);
        return labelling.draw();
    }

    /**
     * Ein Diagramm, dessen KI-Beschriftung nach dem ersten Zeichnen kommt (Angelo 30.11.2026: nicht auf die KI
     * warten, Blöcke und Nummern sofort, die Titel nachträglich, zuerst die, die der Nutzer gerade sieht).
     * {@link #first()} steht sofort; {@link #run} stellt die Fragen, {@link #draw()} zeichnet mit den bis dahin
     * gekommenen Antworten neu, die übrigen Knoten tragen ihre Nummer und {@link FlowLabels#WAITING}.
     */
    public static final class Labelling {

        private final Result first;
        private final ParallelLabels labels;
        private final java.util.function.Supplier<Result> redraw;

        private Labelling(Result first, ParallelLabels labels, java.util.function.Supplier<Result> redraw) {
            this.first = first;
            this.labels = labels;
            this.redraw = redraw;
        }

        private static Labelling done(Result result) {
            return new Labelling(result, null, () -> result);
        }

        /** Ein schon fertiges Diagramm ohne Fragen an die KI (etwa Mermaid-Quelltext). */
        public static Labelling of(Result result) {
            return done(result);
        }

        /** Das Diagramm ohne Warten auf die KI. */
        public Result first() {
            return first;
        }

        /** Ob es Fragen an die KI gibt; ohne steht {@link #first()} schon fertig da. */
        public boolean asks() {
            return labels != null && labels.any();
        }

        /**
         * Stellt die Fragen und kehrt zurück, wenn alle beantwortet sind oder {@link #cancel()} gerufen wurde. Darf
         * lange blockieren; nie aus dem EDT.
         *
         * @param preferred die Mermaid-IDs der Knoten, die der Nutzer gerade sieht (aus den Fäden der KI gelesen);
         *                  darf {@code null} sein
         * @param answered  nach jeder Antwort, aus einem Faden der KI; darf {@code null} sein
         */
        public void run(java.util.function.Supplier<? extends java.util.Collection<String>> preferred,
                Runnable answered) {
            if (labels != null) {
                labels.run(preferred, answered);
            }
        }

        /** Zeichnet mit den Antworten, die bis jetzt da sind. Darf blockieren; nie aus dem EDT. */
        public Result draw() {
            return redraw.get();
        }

        /** Keine weiteren Fragen (etwa weil neu gezeichnet wird). */
        public void cancel() {
            if (labels != null) {
                labels.cancel();
            }
        }
    }

    /**
     * Wie {@link #generate}, aber ohne auf die KI zu warten: das erste Bild steht sofort, die Fragen stellt
     * {@link Labelling#run}. Ohne KI ({@code ai = false}, ausgeschaltet) ist {@link Labelling#first()} schon fertig.
     */
    public static Labelling labelling(String content, String sourceName, Optional<SourceLanguage> language,
            DiagramType type, int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver,
            Outline preparedOutline, boolean ai, Progress progress) {
        if (content == null || content.isEmpty()) {
            return Labelling.done(new Result(Optional.empty(), type, collapsed));
        }
        SourceLanguage lang = language.or(() -> SourceLanguage.detect(sourceName, content)).orElse(null);
        if (lang == null) {
            return Labelling.done(new Result(Optional.empty(), type, collapsed));
        }

        // DDM: immer ER-Diagramm; scheitert das, mit der normalen Gliederung weiter
        if (lang == SourceLanguage.DDM) {
            DdmParser.DdmDefinition definition = new DdmParser().parse(content, ddmName(sourceName));
            if (definition != null) {
                String er = OutlineToMermaidConverter.convertDdmToErDiagram(definition);
                if (er != null) {
                    return Labelling.done(new Result(Optional.of(er), DiagramType.ER_DIAGRAM, collapsed));
                }
            }
        }

        // Aufgerufene Programme je Erzeugung nur einmal laden, auch wenn mehrmals gezeichnet wird (siehe unten)
        java.util.Map<String, java.util.Optional<String>> loaded = new java.util.concurrent.ConcurrentHashMap<>();
        SourceResolver once = resolver == null ? null : target -> loaded.computeIfAbsent(
                target.toUpperCase(Locale.ROOT), key -> java.util.Optional.ofNullable(resolver.resolve(target)))
                .orElse(null);
        BlockLabelSummarizer summarizer = ai ? OutlineToMermaidConverter.blockLabelSummarizer() : null;
        FlowLabels.Layout layout = OutlineToMermaidConverter.labelLayout();
        java.util.function.Function<FlowLabels, Result> draw = labels -> draw(content, sourceName, lang, type,
                mindmapDepth, collapsed, autoCollapse, once, preparedOutline, labels);
        if (summarizer != null && enabled(summarizer)) {
            // Parallel statt nacheinander (Angelo 28.11.2026): erst ohne Warten zeichnen und dabei alle Fragen an die
            // KI sammeln, sie dann gleichzeitig stellen (so viele, wie der Dienst parallel erlaubt); jede weitere
            // Runde nimmt die bis dahin gekommenen Antworten.
            ParallelLabels parallel = new ParallelLabels(summarizer, progress);
            Result first = draw.apply(FlowLabels.of(content, once, parallel, layout));
            return new Labelling(first, parallel, () -> draw.apply(FlowLabels.of(content, once, parallel, layout)));
        }
        return Labelling.done(draw.apply(FlowLabels.of(content, once, summarizer, layout)));
    }

    private static boolean enabled(BlockLabelSummarizer summarizer) {
        try {
            return summarizer.enabled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Result draw(String content, String sourceName, SourceLanguage lang, DiagramType type,
            int mindmapDepth, boolean collapsed, boolean autoCollapse, SourceResolver resolver, Outline preparedOutline,
            FlowLabels labels) {

        // COBOL: a flowchart shows only the static control flow of the parser, never paragraph order as execution
        // order (#1473). Without a complete graph (e.g. unresolved COPY) the structure diagram is shown instead.
        // Kompakt fasst es Ketten einfacher Anweisungen zu Blöcken zusammen (wie Natural, große Graphen von selbst).
        if (lang == SourceLanguage.COBOL && type == DiagramType.FLOWCHART) {
            var procedure = cobolProcedure(content, sourceName);
            if (procedure != null) {
                boolean compact = collapsed
                        || autoCollapse && procedure.nodes().size() > OutlineToMermaidConverter.COLLAPSE_THRESHOLD;
                String mermaid = CobolControlFlowDiagram.render(procedure, labels, compact);
                return new Result(Optional.of(mermaid), DiagramType.FLOWCHART, compact, labels.details(),
                        labels.waiting());
            }
        }

        JclOutlineModel model = preparedOutline != null && preparedOutline.language() == lang
                ? preparedOutline.model() : Outline.parse(lang, content, sourceName).model();
        if (model == null || model.isEmpty()) {
            return new Result(Optional.empty(), type, collapsed);
        }

        CallTreeNode callTree = null;
        if (type == DiagramType.MINDMAP && mindmapDepth > 0) {
            try {
                CodeAnalyticsService analytics = CodeAnalyticsService.getInstance();
                if (lang == SourceLanguage.COBOL) {
                    callTree = analytics.buildCallTreeFromCalls(sourceName,
                            com.aresstack.spaceharvester.mainframe.calltree.SourceLanguage.COBOL,
                            cobolCalls(model), mindmapDepth, resolver);
                } else {
                    callTree = analytics.buildCallTree(content, sourceName, analytics.detectLanguage(content),
                            mindmapDepth, resolver);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.FINE, "Aufrufbaum gescheitert", e);
            }
        }

        List<DdmParser.DdmDefinition> ddms = null;
        if (type == DiagramType.ER_DIAGRAM && model.getLanguage() == JclOutlineModel.Language.NATURAL) {
            ddms = resolveDdms(model, resolver);
        }

        boolean compact = collapsed || autoCollapse && OutlineToMermaidConverter.shouldCollapse(model);
        String result = OutlineToMermaidConverter.convert(model, type, callTree, ddms, compact, labels);
        DiagramType produced = type;
        if (result == null && type != DiagramType.STRUCTURE) {
            result = OutlineToMermaidConverter.convert(model, DiagramType.STRUCTURE, null, null, compact);
            produced = DiagramType.STRUCTURE;
        }
        if (result != null && produced == DiagramType.FLOWCHART && !result.isBlank()) {
            // Erklärbox neben dem Ablauf (nur mit Erklärungen der KI)
            result = (result.endsWith("\n") ? result : result + "\n");
        }
        return new Result(Optional.ofNullable(result).filter(s -> !s.trim().isEmpty()), produced, compact,
                labels.details(), labels.waiting());
    }

    private static com.aresstack.spaceharvester.mainframe.cobol.CobolControlFlow.Procedure cobolProcedure(
            String content, String sourceName) {
        try {
            var analysis = com.aresstack.spaceharvester.mainframe.cobol.CobolAnalyzer.proLeap().analyze(
                    com.aresstack.spaceharvester.mainframe.cobol.CobolSource.fixed(sourceName, content),
                    com.aresstack.spaceharvester.mainframe.cobol.CopybookResolver.NONE);
            var procedures = analysis.controlFlow().procedures();
            return procedures.isEmpty() ? null : procedures.getFirst();
        } catch (RuntimeException e) {
            LOG.log(Level.FINE, "COBOL-Kontrollfluss gescheitert", e);
            return null;
        }
    }

    private static List<com.aresstack.spaceharvester.mainframe.calltree.ExternalCall> cobolCalls(JclOutlineModel model) {
        java.util.Map<String, com.aresstack.spaceharvester.mainframe.calltree.ExternalCall> calls =
                new java.util.LinkedHashMap<>();
        for (JclElement element : model.getElements()) {
            if (element.getType() == JclElementType.CALL_STMT) {
                String target = element.getParameter("TARGET");
                if (target != null && !target.isBlank()) {
                    calls.putIfAbsent(target.toUpperCase(Locale.ROOT),
                            new com.aresstack.spaceharvester.mainframe.calltree.ExternalCall(
                                    target, "CALL", element.getLineNumber(), element.getRawText()));
                }
            }
        }
        return List.copyOf(calls.values());
    }

    /** DDMs aus den VIEW … OF …-Anweisungen eines Natural-Programms (MainframeMate: aus dem NDV-Quellen-Cache). */
    static List<DdmParser.DdmDefinition> resolveDdms(JclOutlineModel model, SourceResolver resolver) {
        List<DdmParser.DdmDefinition> result = new ArrayList<>();
        if (resolver == null) {
            return result;
        }
        Set<String> names = new LinkedHashSet<>();
        for (JclElement element : model.getElements()) {
            if (element.getType() == JclElementType.NAT_DATA_VIEW) {
                String reference = element.getParameter("OF");
                if (reference != null && !reference.isEmpty()) {
                    names.add(reference.toUpperCase(Locale.ROOT));
                }
            }
        }
        DdmParser parser = new DdmParser();
        for (String name : names) {
            String source;
            try {
                source = resolver.resolve(name);
            } catch (RuntimeException e) {
                source = null;
            }
            if (source != null) {
                DdmParser.DdmDefinition definition = parser.parse(source, name);
                if (definition != null) {
                    result.add(definition);
                }
            }
        }
        return result;
    }

    private static String ddmName(String sourceName) {
        String name = sourceName;
        if (name != null && name.contains(".")) {
            name = name.substring(0, name.lastIndexOf('.'));
        }
        if (name != null && name.contains("/")) {
            name = name.substring(name.lastIndexOf('/') + 1);
        }
        return name;
    }
}
