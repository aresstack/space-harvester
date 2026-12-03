package com.aresstack.spaceharvester.application.passages;

import com.aresstack.spaceharvester.application.enrichment.Enrichment;
import com.aresstack.spaceharvester.application.query.PageTextIndex;
import com.aresstack.spaceharvester.application.sources.SearchSpaces;
import com.aresstack.spaceharvester.application.snapshot.PageKey;
import com.aresstack.spaceharvester.application.snapshot.PageSet;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Suchschnipsel aus semantischen Absätzen (#181, ADR 0020), wie im Enterprise AI Client, wo ein Schlagworttreffer
 * seine Passage als Auszug mitbringt ({@code RetrieveKnowledgeUseCase}): Der Volltextindex sucht unverändert; nur der
 * Auszug jedes Treffers ist statt des festen Fensters um die erste Fundstelle der Absatz, der die meisten Suchwörter
 * enthält (bei Gleichstand der frühere), höchstens {@value #MAX_CHARS} Zeichen um seine erste Fundstelle.
 *
 * <p>Ein zweiter Suchmechanismus entsteht nicht: Rangfolge, Treffer und Rechte bleiben die des Index und der
 * {@link com.aresstack.spaceharvester.application.query.KeywordSearch}, die Auszüge ohnehin nur bei {@code content}
 * ausliefert. Kein Netz, kein Modell: gelesen werden nur die gespeicherten Stellen des Prozessors
 * {@value PassageProcessor#ID}. Den alten Auszug behält ein Treffer, wenn es keine Absätze gibt, sie zu einem anderen
 * Text gehören ({@code textSha256}), kein Absatz ein Suchwort enthält oder das Lesen scheitert.
 */
public final class PassageSnippets implements PageTextIndex {

    /** Höchstlänge eines Auszugs aus einem Absatz: zwei Fenster des Volltextindex. */
    static final int MAX_CHARS = 480;

    private static final System.Logger LOG = System.getLogger(PassageSnippets.class.getName());
    /** Wörter wie der {@code StandardAnalyzer} des Index sie ungefähr zerlegt: Buchstaben und Ziffern, klein. */
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    /**
     * Die Zeichen, die {@link String#toLowerCase(Locale)} nicht einzeln klein schreibt: Das I mit Punkt wird zu zwei
     * Zeichen, das große Sigma hängt von seiner Stelle im Wort ab. Als Codepunkte, weil sie nie angezeigt werden.
     */
    private static final char CAPITAL_I_WITH_DOT = 0x0130;
    private static final char CAPITAL_SIGMA = 0x03A3;

    private final PageTextIndex index;
    private final Function<PageKey, List<Enrichment>> stored;

    /**
     * @param index  der Volltextindex
     * @param stored die gespeicherten Anreicherungen einer Seite, z. B. {@code EnrichmentStore::find}
     */
    public PassageSnippets(PageTextIndex index, Function<PageKey, List<Enrichment>> stored) {
        this.index = Objects.requireNonNull(index, "index");
        this.stored = Objects.requireNonNull(stored, "stored");
    }

    /**
     * Über der Ablage der Anreicherungen: liest je Treffer nur das Ergebnis der Absätze, nicht alle Ergebnisse der
     * Seite samt den Vektoren ihres Embeddings.
     */
    public static PassageSnippets over(PageTextIndex index,
                                       com.aresstack.spaceharvester.application.enrichment.EnrichmentStore store) {
        Objects.requireNonNull(store, "store");
        return new PassageSnippets(index, key -> store.find(key, PassageProcessor.ID).map(List::of)
                .orElse(List.of()));
    }

    @Override
    public List<Match> search(String text, Set<String> sourceIds, SearchSpaces spaces, int limit) {
        return refine(text, index.search(text, sourceIds, spaces, limit));
    }

    @Override
    public List<Match> search(String text, Set<String> sourceIds, SearchSpaces spaces, PageSet pages, int limit) {
        return pages == null ? search(text, sourceIds, spaces, limit)
                : refine(text, index.search(text, sourceIds, spaces, pages, limit));
    }

    @Override
    public List<Match> search(String text, Set<String> sourceIds, SearchSpaces spaces, PageSet pages,
                              Set<com.aresstack.spaceharvester.application.query.DocumentKind> kinds, int limit) {
        return kinds.isEmpty() ? search(text, sourceIds, spaces, pages, limit)
                : refine(text, index.search(text, sourceIds, spaces, pages, kinds, limit));
    }

    @Override
    public List<Match> search(String text, Set<String> sourceIds, SearchSpaces spaces, PageSet pages,
                              Set<com.aresstack.spaceharvester.application.query.DocumentKind> kinds, Fields fields,
                              int limit) {
        // Nur Überschriften: der Auszug des Index steht schon an der passenden Überschrift und bleibt.
        return fields == Fields.ALL ? search(text, sourceIds, spaces, pages, kinds, limit)
                : index.search(text, sourceIds, spaces, pages, kinds, fields, limit);
    }

    private List<Match> refine(String text, List<Match> matches) {
        Set<String> terms = words(text);
        if (terms.isEmpty() || matches.isEmpty()) {
            return matches;
        }
        List<Match> refined = new ArrayList<>(matches.size());
        for (Match match : matches) {
            // Ein Anhangstreffer (#183) behält seinen Auszug aus dem Anhang; Absätze gibt es nur für Seiten.
            Excerpt excerpt = match.inAttachment() || match.snippet() == null || match.snippet().isEmpty() ? null
                    : passageExcerpt(new PageKey(match.sourceId(), match.pageId()), terms).orElse(null);
            refined.add(excerpt == null ? match : match.withSnippet(excerpt.snippet(), excerpt.passageId()));
        }
        return refined;
    }

    /**
     * Auszug und Passage-ID ({@link PassageId}) des passendsten Absatzes, beide aus dem schon geladenen Ergebnis und
     * Text; die ID kostet keinen weiteren Abruf.
     */
    Optional<Excerpt> passageExcerpt(PageKey key, Set<String> terms) {
        try {
            Enrichment result = stored.apply(key).stream()
                    .filter(e -> PassageProcessor.ID.equals(e.processorId()) && e.status() == Enrichment.Status.OK)
                    .findFirst().orElse(null);
            if (result == null) {
                return Optional.empty();
            }
            PassagePayload.Parsed parsed = PassagePayload.parse(result.payloadJson());
            if (parsed.textSha256() == null || parsed.passages().isEmpty()) {
                return Optional.empty();
            }
            Optional<String> text = index.text(key);
            if (text.isEmpty() || !parsed.textSha256().equals(PassagePayload.textSha256(text.get()))) {
                return Optional.empty();
            }
            String content = text.get();
            // Bei überlappenden Absätzen oder ohne lesbare Capture bleibt der Auszug, aber ohne ID, wie bei
            // PagePassages.idAt.
            String capture = PagePassages.overlapping(parsed.passages()) ? null : capture(result);
            return choose(content, parsed.passages(), terms).map(choice -> new Excerpt(
                    excerpt(content, choice.passage(), choice.first()),
                    capture == null ? null : PassageId.of(key.sourceId(), key.pageId(), capture, choice.position(),
                            PassageId.versionTag(parsed.segmentation()),
                            PassageId.processorTag(result.processorVersion(), parsed.model()))
                            .value()));
        } catch (RuntimeException e) {
            // Ohne Meldung: sie könnte Text der Seite enthalten. Der Treffer behält seinen Auszug.
            LOG.log(System.Logger.Level.DEBUG, "Absätze einer Seite in {0} nicht lesbar ({1})", key.sourceId(),
                    e.getClass().getName());
            return Optional.empty();
        }
    }

    private static String capture(Enrichment result) {
        try {
            return PassageId.captureOf(result.inputSha256());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Optional<String> best(String text, List<PassageSegmentation.Passage> passages, Set<String> terms) {
        return choose(text, passages, terms).map(choice -> excerpt(text, choice.passage(), choice.first()));
    }

    /**
     * Der Absatz mit den meisten Suchwörtern; {@code position} zählt wie {@link PagePassages#read} nach der Stelle im
     * Ergebnis, auch wenn ein Absatz außerhalb des Textes übersprungen wird.
     */
    static Optional<Choice> choose(String text, List<PassageSegmentation.Passage> passages, Set<String> terms) {
        Choice best = null;
        int bestScore = 0;
        String[] wanted = terms.toArray(String[]::new);
        for (int position = 0; position < passages.size(); position++) {
            PassageSegmentation.Passage passage = passages.get(position);
            if (passage.end() > text.length()) {
                continue;
            }
            Set<String> found = new LinkedHashSet<>();
            int first = -1;
            Matcher word = WORD.matcher(text).region(passage.start(), passage.end());
            while (word.find()) {
                String term = term(text, word.start(), word.end(), terms, wanted);
                if (term != null) {
                    found.add(term);
                    if (first < 0) {
                        first = word.start();
                    }
                }
            }
            if (found.size() > bestScore) {
                best = new Choice(passage, position, first);
                bestScore = found.size();
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Das Suchwort, das dem Wort {@code text[start, end)} klein geschrieben gleicht, oder {@code null}; ohne das Wort
     * zu kopieren. Vorher entstanden für jedes Wort des ganzen Textes Kopien, je Treffer und Suche ein Mehrfaches des
     * Textes. Verglichen wird Zeichen für Zeichen, wie {@link String#toLowerCase(Locale)} mit {@link Locale#ROOT}
     * klein schreibt. Nur mit einem Zeichen, das dort anders behandelt wird ({@link #CAPITAL_I_WITH_DOT},
     * {@link #CAPITAL_SIGMA}) oder außerhalb der Grundebene liegt, entscheidet wie bisher die klein geschriebene Kopie.
     */
    private static String term(String text, int start, int end, Set<String> terms, String[] wanted) {
        for (int i = start; i < end; i++) {
            char c = text.charAt(i);
            if (Character.isSurrogate(c) || c == CAPITAL_I_WITH_DOT || c == CAPITAL_SIGMA) {
                String lower = text.substring(start, end).toLowerCase(Locale.ROOT);
                return terms.contains(lower) ? lower : null;
            }
        }
        for (String term : wanted) {
            if (term.length() == end - start && sameLowercase(text, start, term)) {
                return term;
            }
        }
        return null;
    }

    private static boolean sameLowercase(String text, int start, String term) {
        for (int i = 0; i < term.length(); i++) {
            if (Character.toLowerCase(text.charAt(start + i)) != term.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Der gewählte Absatz, seine Nummer in der Seite und die erste Fundstelle. */
    record Choice(PassageSegmentation.Passage passage, int position, int first) {
    }

    /** Ein Auszug und die Passage-ID des Absatzes, aus dem er stammt. */
    record Excerpt(String snippet, String passageId) {
    }

    /** Der Absatz, oder ein Ausschnitt um die erste Fundstelle an Wortgrenzen, Leerraum zusammengezogen. */
    static String excerpt(String text, PassageSegmentation.Passage passage, int at) {
        int start = passage.start();
        int end = passage.end();
        if (end - start > MAX_CHARS) {
            start = Math.max(passage.start(), at - MAX_CHARS / 3);
            end = Math.min(passage.end(), start + MAX_CHARS);
            start = Math.max(passage.start(), Math.min(start, end - MAX_CHARS));
            while (start > passage.start() && !Character.isWhitespace(text.charAt(start - 1))) {
                start--;
            }
            while (end < passage.end() && !Character.isWhitespace(text.charAt(end))) {
                end++;
            }
        }
        String excerpt = SPACES.matcher(text.substring(start, end)).replaceAll(" ").strip();
        return (start > passage.start() ? "… " : "") + excerpt + (end < passage.end() ? " …" : "");
    }

    static Set<String> words(String text) {
        Set<String> words = new LinkedHashSet<>();
        Matcher word = WORD.matcher(text == null ? "" : text);
        while (word.find()) {
            words.add(word.group().toLowerCase(Locale.ROOT));
        }
        return words;
    }

    @Override
    public void put(Entry entry) {
        index.put(entry);
    }

    @Override
    public Optional<String> inputSha256(PageKey key) {
        return index.inputSha256(key);
    }

    @Override
    public Optional<String> text(PageKey key) {
        return index.text(key);
    }

    @Override
    public void putAttachment(AttachmentEntry entry) {
        index.putAttachment(entry);
    }

    @Override
    public void replaceAttachment(PageKey page, String attachmentId, Iterable<AttachmentEntry> entries) {
        index.replaceAttachment(page, attachmentId, entries);
    }

    @Override
    public void replaceDocument(PageKey page, String attachmentId, String partId, Iterable<AttachmentEntry> entries) {
        index.replaceDocument(page, attachmentId, partId, entries);
    }

    @Override
    public Optional<String> attachmentInputSha256(PageKey page, String attachmentId) {
        return index.attachmentInputSha256(page, attachmentId);
    }

    @Override
    public void removeAttachment(PageKey page, String attachmentId) {
        index.removeAttachment(page, attachmentId);
    }

    @Override
    public void retainAttachments(PageKey page, Set<String> attachmentIds) {
        index.retainAttachments(page, attachmentIds);
    }

    @Override
    public void remove(PageKey key) {
        index.remove(key);
    }

    @Override
    public void removeSource(String sourceId) {
        index.removeSource(sourceId);
    }

    @Override
    public void flush() {
        index.flush();
    }
}
