package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.Cursors;
import com.aresstack.spaceharvester.app.ui.controls.MessagePlate;
import com.aresstack.spaceharvester.app.ui.controls.ScrollColumn;
import com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReview;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository;
import com.aresstack.spaceharvester.application.deadlines.LegalSourceProfile;
import com.aresstack.spaceharvester.application.deadlines.MatterKeys;
import com.aresstack.spaceharvester.application.deadlines.UserInput;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Entry;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.SourceReference;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Der Prüfpfad in der Extraktion (ADR 0035, Paket 4d; Gestaltung des UX-Managers vom 03.12.2026): oben die Einordnung
 * „Einzelfall | Rechtsquelle“ und die Meldungsplatte für das, was nicht gelaufen ist; darunter beim Einzelfall je
 * Sachverhalt ein aufklappbarer Abschnitt mit der Faktentabelle, der Liste „Was fehlt“ und dem Abschluss „Ausnahmen
 * geprüft“, bei einer Rechtsquelle die Faktentabelle des ganzen Dokuments.
 *
 * <p>Zeigt nur, was der Core liefert ({@link DeadlineReview}); jede Zeile hat genau eine Aktion je Art. Was eine Aktion
 * bewirkt, entscheidet der Core: Die Ansicht meldet sie über {@link Listener} und zeigt danach das neue Ergebnis. Die
 * Sätze der Einträge kommen aus dem Core und sind überall dieselben. Nur auf dem EDT.
 */
final class ReviewPanel extends JPanel {

    static final String SINGLE_CASE = "Einzelfall";
    static final String LEGAL_SOURCE = "Rechtsquelle";
    static final String CLASSIFICATION_TIP = "Einschätzung der App: %s";
    static final String CLASSIFICATION_USER_TIP = "Deine Wahl. Einschätzung der App: %s";
    static final String DOCUMENT_HEADING = "Dokument";
    /** Kennung des Blocks „Dokument“ für Aufklappen und „Erledigt“; ein Sachverhalt hat nie eine leere. */
    private static final String DOCUMENT_KEY = "";
    static final String MISSING_HEADING = "Was fehlt";
    static final String DONE = "Erledigt (%d)";
    /** Schriftgröße der erledigten Einträge, wie gedämpfter Text. */
    private static final float DONE_SIZE = 12f;
    static final String STILL_OPEN = "noch %d offen";
    static final String CLOSED = "abgeschlossen";
    static final String STALE = "veraltet";
    static final String NOT_CHECKED = "Ausnahmen noch nicht geprüft";
    static final String NO_MATTERS = "Die App hat in diesem Dokument keinen Sachverhalt gefunden.";
    static final String CLOSE_TEXT = "Die App kennt nur die abgelegten Unterlagen. Mit der Bestätigung erklärst du, "
            + "dass es keine weitere Ausnahme gibt.";
    static final String CLOSE = "Ausnahmen geprüft";
    static final String CLOSE_TIP = "Bestätigt, dass es keine weitere Ausnahme gibt";
    static final String NOT_COMPLETE = "Erst möglich, wenn nichts mehr fehlt";
    static final String CLOSED_BY = "Abgeschlossen von %s am %s · Regelstand %s · Rechtsquellen %s";
    static final String CLOSED_BY_TIP = "Regelkatalog %s · Stand der Rechtsquellen %s";
    static final String NO_SOURCES = "keine";
    static final String SOURCES_STAND = "Stand %s";
    static final String MORE_TIP = "Weitere Aktionen";
    static final String REOPEN = "Abschluss zurücknehmen…";
    static final String REOPEN_TITLE = "Abschluss zurücknehmen";
    static final String REOPEN_QUESTION = "Abschluss der Ausnahmenprüfung für „%s“ wirklich zurücknehmen?";
    static final String STALE_DOCUMENT = "Seit dem Abschluss gibt es eine neue Fassung des Dokuments. Bitte erneut "
            + "prüfen.";
    static final String STALE_CATALOG = "Seit dem Abschluss hat sich der Regelkatalog geändert. Bitte erneut prüfen.";
    static final String STALE_SOURCES = "Seit dem Abschluss haben sich die Rechtsquellen geändert. Bitte erneut "
            + "prüfen.";
    static final String APPLY = "Übernehmen";
    static final String CHANGE = "Ändern";
    static final String CHANGE_TIP = "Nimmt deine Angabe zurück; du gibst sie danach neu ein";
    static final String APPLY_TIP = "Übernimmt die Angabe und prüft sofort neu";
    static final String FILE = "Ablegen…";
    static final String FILE_TIP = "Unterlage aus der E-Akte oder als Datei ablegen";
    static final String FILE_FROM_EAKTE = "Aus der E-Akte…";
    static final String FILE_FROM_DISK = "Datei…";
    static final String FILE_AS_LEGAL_SOURCE = ProfileForm.FILE_AS_LEGAL_SOURCE;
    static final String FILE_AS_LEGAL_SOURCE_TIP = "Kopiert das Dokument in die Rechtsquellen-Ablage, liest es ein "
            + "und bestätigt den Steckbrief";
    static final String NO_FILING_TARGET = "Es gibt noch keine Rechtsquellen-Ablage: eine Ordner-Quelle, die als "
            + "Rechtsquelle markiert ist.";
    static final String FILING_TARGET = "Ablage: %s";
    static final String FILING = "Wird abgelegt …";
    static final String PROFILE_HEADING = "Steckbrief";
    static final String RELEASE = "Freigabe einstellen";
    static final String RELEASE_TIP = "Öffnet die KI-Freigaben in den Einstellungen. Die Analyse startest du danach "
            + "neu.";
    /** Satz, wenn die Quelle des Dokuments ein Häkchen bei den KI-Freigaben hat (UX-Manager 03.12.2026). */
    static final String NOT_RELEASED = "Die %s ist für die KI nicht freigegeben. Gelaufen ist nur die Mustersuche.";
    static final String SET_UP_MODEL = "Modell einrichten";
    static final String SET_UP_SOURCES = "Rechtsquellen-Ablage einrichten";
    static final String SET_UP_TIP = "Öffnet die Einstellungen";
    static final String REANALYZE = "Neu analysieren";
    static final String REANALYZE_TIP = "Analysiert das Dokument erneut";
    static final String ADVANCE = "Vorschuss";
    static final String CUSTODY = "Verwahrung";
    static final String SOURCE_TIP = "Klick springt zur Fundstelle";
    static final String YEAR_PLACEHOLDER = "Jahr";
    static final String OPEN_RESULT = "Frist offen";
    static final String PROVISIONAL = "Frist vorläufig %s";
    static final String CONFIRMED = "Frist %s";
    static final String DEVIATION = "Abweichende Frist %s";

    /** Spalten für die Eingabe einer Jahreszahl. */
    private static final int YEAR_COLUMNS = String.valueOf(UserInput.LAST_YEAR).length() + 1;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final int GAP = 6;
    private static final int INDENT = 18;

    /** Was der Benutzer im Prüfpfad tut; die Ansicht gibt es an den Core weiter und zeigt das neue Ergebnis. */
    interface Listener {
        void enter(String matterKey, UserInput.Field field, String value);

        /** Nimmt eine Angabe zurück; der Eintrag steht danach wieder offen mit seinem Eingabefeld. */
        default void remove(String matterKey, UserInput.Field field) {
        }

        void close(String matterKey);

        void reopen(String matterKey);

        void reanalyze();

        void source(SourceReference source);

        /** Fragt vor dem Zurücknehmen nach; {@code true} nur nach „Ja“. */
        boolean confirm(String title, String question);

        /** Ein Satz für den Benutzer in der Statuszeile, etwa nach dem Ablegen. */
        void status(String text);

        /** Ob es eine Auswahl aus der E-Akte gibt („Ablegen…“ → „Aus der E-Akte…“). */
        default boolean canPickFromEakte() {
            return false;
        }

        /** Öffnet die Auswahl aus der E-Akte; danach geht es weiter wie über das Kontextmenü im Baum. */
        default void pickFromEakte() {
        }
    }

    private final Listener listener;
    private final SegmentedToggle classification = new SegmentedToggle().segment(SINGLE_CASE).segment(LEGAL_SOURCE);
    private final MessagePlate plate = new MessagePlate();
    private final ScrollColumn column = new ScrollColumn(new BorderLayout());
    private final JPanel rows = new JPanel();
    /** Aufgeklappte Sachverhalte je stabiler Kennung; bleiben über ein neues Prüfergebnis hinweg erhalten. */
    private final Map<String, Boolean> expanded = new HashMap<>();
    /** Aufgeklappte „Erledigt“-Listen je Kennung (Dokument: leer). */
    private final Set<String> doneExpanded = new HashSet<>();
    /** Weggeklickte Sätze der Meldungsplatte; sie erscheinen beim selben Dokument nicht wieder. */
    private final Set<String> dismissed = new HashSet<>();
    private final List<FactTable> tables = new ArrayList<>();
    private String plateShown;
    private boolean plateActed;
    private boolean updating;
    private ReviewActions actions = ReviewActions.NONE;
    private DocumentAnalysis analysis;
    private DeadlineReview review;
    private Consumer<String> clipboard;
    /** Der Steckbrief in Arbeit; bleibt über ein neues Prüfergebnis desselben Dokuments erhalten. */
    private ProfileForm profileForm;
    private DocumentRef profileDocument;
    private String filedNote = "";

    ReviewPanel(Listener listener) {
        super(new BorderLayout());
        this.listener = Objects.requireNonNull(listener, "listener");
        setOpaque(false);
        classification.onSelect(choice -> {
            if (!updating && review != null) {
                listener.enter("", UserInput.Field.CLASSIFICATION,
                        LEGAL_SOURCE.equals(choice) ? UserInput.LEGAL_SOURCE : UserInput.SINGLE_CASE);
            }
        });
        JPanel toggleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        toggleRow.setOpaque(false);
        toggleRow.add(classification);
        JPanel head = new JPanel(new BorderLayout(0, GAP));
        head.setOpaque(false);
        head.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, 0, GAP));
        head.add(toggleRow, BorderLayout.NORTH);
        head.add(plate, BorderLayout.CENTER);
        add(head, BorderLayout.NORTH);

        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setOpaque(false);
        rows.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP));
        column.add(rows, BorderLayout.NORTH);
        add(Comic.scroll(column), BorderLayout.CENTER);
    }

    /** Neues Dokument: Weggeklicktes und Aufgeklapptes gelten nicht mehr. */
    void reset() {
        profileForm = null;
        profileDocument = null;
        filedNote = "";
        dismissed.clear();
        expanded.clear();
        doneExpanded.clear();
        plateShown = null;
        plate.dismiss();
    }

    void clipboard(Consumer<String> target) {
        clipboard = target;
        tables.forEach(table -> table.clipboard(target));
    }

    /**
     * Zeigt ein Prüfergebnis.
     *
     * @param analysis das Analyseergebnis, aus dem die Faktentabellen stammen
     * @param review   das Prüfergebnis des Core
     * @param actions  was außerhalb der Ansicht angestoßen werden kann
     */
    void show(DocumentAnalysis analysis, DeadlineReview review, ReviewActions actions) {
        this.analysis = Objects.requireNonNull(analysis, "analysis");
        this.review = Objects.requireNonNull(review, "review");
        this.actions = actions == null ? ReviewActions.NONE : actions;
        rememberDismissal();
        // Die Seite „Rechtsquelle“ gibt es nur, wo die App ablegen kann (Steckbrief und Ablegen, 4b2); sonst kein
        // Umschalter und immer der Einzelfall (UX-Manager 03.12.2026).
        boolean legalSourcePage = this.actions.canFile();
        classification.setVisible(legalSourcePage);
        updating = true;
        try {
            classification.show(review.classification().legalSource() ? LEGAL_SOURCE : SINGLE_CASE);
            classification.setToolTipText((review.classification().fromUser() ? CLASSIFICATION_USER_TIP
                    : CLASSIFICATION_TIP).formatted(review.classification().reason()));
        } finally {
            updating = false;
        }
        showPlate();
        rows.removeAll();
        tables.clear();
        Optional<Entry> onPlate = plateEntry();
        List<Entry> documentOpen = review.missing().open().stream()
                .filter(entry -> onPlate.map(shown -> shown != entry).orElse(true)).toList();
        boolean legalPage = legalSourcePage && review.classification().legalSource();
        // Kopfdaten des ganzen Dokuments (Aussteller, Datum, Geschäftszeichen …) neben benannten Sachverhalten: sie
        // gehören zu keinem Sachverhalt und stehen mit ihren Fundstellen im Block „Dokument“.
        List<AnalysisSection> documentSections = legalPage || review.matters().isEmpty() ? List.of()
                : analysis.sections().stream().filter(section -> section.matterId().isEmpty()
                && !section.fields().isEmpty()).toList();
        if (!documentOpen.isEmpty() || !review.missing().done().isEmpty() || !documentSections.isEmpty()) {
            rows.add(documentSection(documentSections, documentOpen, review.missing().done()));
        }
        if (legalPage) {
            rows.add(legalSourcePage());
        } else if (review.matters().isEmpty()) {
            rows.add(left(Comic.muted(NO_MATTERS)));
            rows.add(left(table(analysis.sections(), true).embedded()));
        } else {
            Map<String, List<AnalysisSection>> sections = sectionsByMatter(analysis);
            for (DeadlineReview.Matter matter : review.matters()) {
                rows.add(matter(matter, sections.getOrDefault(matter.matterKey(), List.of())));
            }
        }
        rows.revalidate();
        rows.repaint();
    }

    /** Die Hinweiscodes, die der Prüfpfad schon als Eintrag zeigt (Platte oder Zeile); die Ansicht lässt sie weg. */
    Set<AnalysisNote.Code> notesShownAsEntries() {
        Set<AnalysisNote.Code> codes = new HashSet<>();
        if (review == null) {
            return codes;
        }
        for (Entry entry : review.missing().open()) {
            if (entry.kind() == WhatIsMissing.Kind.AI_NOT_RUN) {
                for (AnalysisNote.Code code : AnalysisNote.Code.values()) {
                    if (code.name().equals(entry.subject())) {
                        codes.add(code);
                    }
                }
            }
        }
        return codes;
    }

    // --- Kopf ---------------------------------------------------------------------------------------------------

    /** Veraltete Abschlüsse zuerst; sonst der erste Eintrag des Dokuments, der sagt, was nicht gelaufen ist. */
    private void showPlate() {
        Optional<String> stale = staleSentence();
        if (stale.isPresent()) {
            showOnPlate(stale.get(), null, null);
            return;
        }
        Optional<Entry> entry = plateEntry();
        if (entry.isEmpty()) {
            plateShown = null;
            plate.dismiss();
            return;
        }
        Action action = action(entry.get());
        showOnPlate(sentence(entry.get()), action == null ? null : action.text(),
                action == null ? null : action.run());
    }

    /**
     * Der Satz eines Eintrags. Kann die App die Freigabe öffnen, nennt er die Quelle, denn sie gilt für die ganze
     * Quelle, nicht je Dokument (UX-Manager 03.12.2026); sonst der Satz des Prüfergebnisses.
     */
    private String sentence(Entry entry) {
        if (entry.remedy() == WhatIsMissing.Remedy.RELEASE && actions.canRelease() && review != null) {
            return NOT_RELEASED.formatted(actions.releaseTitle(review.document()));
        }
        return entry.sentence();
    }

    private void showOnPlate(String sentence, String actionText, Runnable action) {
        if (dismissed.contains(sentence)) {
            plateShown = null;
            plate.dismiss();
            return;
        }
        plateActed = false;
        plateShown = sentence;
        plate.show(sentence, actionText, action == null ? null : () -> {
            plateActed = true;
            action.run();
        });
    }

    /** War die Platte zu sehen und ist sie jetzt ohne Aktion verschwunden, hat der Benutzer sie weggeklickt. */
    private void rememberDismissal() {
        if (plateShown != null && !plate.isVisible() && !plateActed) {
            dismissed.add(plateShown);
        }
    }

    private Optional<Entry> plateEntry() {
        if (review == null || staleSentence().isPresent()) {
            return Optional.empty();
        }
        return review.missing().open().stream().filter(entry -> entry.kind() == WhatIsMissing.Kind.AI_NOT_RUN)
                .findFirst();
    }

    private Optional<String> staleSentence() {
        if (review == null) {
            return Optional.empty();
        }
        for (DeadlineReview.Matter matter : review.matters()) {
            if (!matter.closureStale() || matter.closure().isEmpty()) {
                continue;
            }
            ExceptionCheckClosure closure = matter.closure().get();
            if (!closure.document().equals(review.document())) {
                return Optional.of(STALE_DOCUMENT);
            }
            if (!closure.catalogVersion().equals(review.catalogVersion())) {
                return Optional.of(STALE_CATALOG);
            }
            return Optional.of(STALE_SOURCES);
        }
        return Optional.empty();
    }

    // --- Sachverhalte -------------------------------------------------------------------------------------------

    private JComponent matter(DeadlineReview.Matter matter, List<AnalysisSection> sections) {
        // Die Zahl entspricht den Zeilen unter „Was fehlt“; abschließen geht erst, wenn auch beim Dokument nichts fehlt.
        int rowsOpen = matter.missing().open().size();
        int open = review.missing().open().size() + rowsOpen;
        String state = matter.closed() ? CLOSED : matter.closureStale() ? STALE
                : rowsOpen > 0 ? STILL_OPEN.formatted(rowsOpen) : NOT_CHECKED;
        String title = matter.heading().isEmpty() ? result(matter) : matter.heading() + " · " + result(matter);
        JLabel stateLabel = Comic.muted(state);
        stateLabel.setForeground(matter.closureStale() ? Comic.ORANGE : matter.closed() ? Comic.STANDING_CURRENT
                : Comic.MUTED);
        List<JComponent> parts = new ArrayList<>();
        parts.add(left(table(sections, false).embedded()));
        if (!matter.missing().open().isEmpty() || !matter.missing().done().isEmpty()) {
            parts.add(heading(MISSING_HEADING, matter.matterKey()));
        }
        parts.add(missing(matter.matterKey(), matter.missing().open(), matter.missing().done()));
        parts.add(closure(matter, open));
        return section(matter.matterKey(), title, stateLabel, parts);
    }

    /**
     * Der Block „Dokument“ als erster Abschnitt, mit demselben aufklappbaren Kopf wie ein Sachverhalt (UX-Manager
     * 03.12.2026): die Kopfdaten des ganzen Dokuments mit Fundstellen und was beim Dokument fehlt.
     */
    private JComponent documentSection(List<AnalysisSection> sections, List<Entry> open, List<Entry> done) {
        List<JComponent> parts = new ArrayList<>();
        if (!sections.isEmpty()) {
            parts.add(left(table(sections, false).embedded()));
        }
        if (!open.isEmpty() || !done.isEmpty()) {
            if (!sections.isEmpty()) {
                parts.add(heading(MISSING_HEADING, DOCUMENT_KEY));
            }
            parts.add(missing(DOCUMENT_KEY, open, done));
        }
        return section(DOCUMENT_KEY, DOCUMENT_HEADING, Comic.muted(open.isEmpty() ? ""
                : STILL_OPEN.formatted(open.size())), parts);
    }

    /** Ein aufklappbarer Abschnitt: Kopf mit Dreieck, Titel und Stand rechts, darunter eingerückt {@code parts}. */
    private JComponent section(String key, String title, JLabel stateLabel, List<JComponent> parts) {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        boolean isOpen = expanded.getOrDefault(key, Boolean.TRUE);
        JButton toggle = Comic.disclosure(title, null);
        Comic.disclose(toggle, isOpen);
        stateLabel.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, GAP));
        JPanel header = new JPanel(new BorderLayout(GAP, 0));
        header.setOpaque(false);
        header.add(toggle, BorderLayout.CENTER);
        header.add(stateLabel, BorderLayout.EAST);
        panel.add(header, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setOpaque(false);
        body.setBorder(BorderFactory.createEmptyBorder(0, INDENT, GAP, 0));
        parts.forEach(body::add);
        body.setVisible(isOpen);
        panel.add(body, BorderLayout.CENTER);
        toggle.addActionListener(e -> {
            boolean now = !Comic.disclosed(toggle);
            Comic.disclose(toggle, now);
            expanded.put(key, now);
            body.setVisible(now);
            rows.revalidate();
        });
        return panel;
    }

    /** Das Ergebnis für die Kopfzeile, etwa „Frist 31.12.2028“; ohne Datum die abstrakte Regel. */
    static String result(DeadlineReview.Matter matter) {
        if (matter.assessment().isEmpty()) {
            return OPEN_RESULT;
        }
        DeadlineAssessment assessment = matter.assessment().get();
        String deadline = assessment.deadline().concrete().map(DATE::format).orElse(assessment.deadline().rule());
        return switch (assessment) {
            case DeadlineAssessment.StandardProvisional ignored -> PROVISIONAL.formatted(deadline);
            case DeadlineAssessment.StandardConfirmed ignored -> CONFIRMED.formatted(deadline);
            case DeadlineAssessment.DeviationConfirmed ignored -> DEVIATION.formatted(deadline);
        };
    }

    private JComponent closure(DeadlineReview.Matter matter, int open) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.setBorder(BorderFactory.createEmptyBorder(GAP, 0, 0, 0));
        if (matter.closed()) {
            ExceptionCheckClosure closure = matter.closure().orElseThrow();
            JLabel text = Comic.text(closedBy(closure));
            text.setToolTipText(CLOSED_BY_TIP.formatted(closure.catalogVersion(),
                    closure.knowledgeGeneration().isEmpty() ? NO_SOURCES : closure.knowledgeGeneration()));
            // Ein Menü: derselbe gezeichnete „…“-Knopf wie an den Nachrichten im Chat (das Dreieck heißt aufklappen).
            com.aresstack.spaceharvester.app.ui.IconButton more =
                    new com.aresstack.spaceharvester.app.ui.IconButton(
                            com.aresstack.spaceharvester.app.ui.Glyph.MORE, MORE_TIP).compact();
            more.addActionListener(e -> {
                JPopupMenu menu = new JPopupMenu();
                JMenuItem reopen = new JMenuItem(REOPEN);
                reopen.addActionListener(event -> {
                    String name = matter.heading().isEmpty() ? result(matter) : matter.heading();
                    if (listener.confirm(REOPEN_TITLE, REOPEN_QUESTION.formatted(name))) {
                        listener.reopen(matter.matterKey());
                    }
                });
                menu.add(reopen);
                menu.show(more, 0, more.getHeight());
            });
            panel.add(flush(text, more));
            return panel;
        }
        WrappedText sentence = Comic.wrapped(CLOSE_TEXT, Comic.TEXT, 13f);
        sentence.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(sentence);
        ComposerButton close = Comic.primary(CLOSE, open > 0 ? NOT_COMPLETE : CLOSE_TIP);
        close.setEnabled(open == 0);
        close.addActionListener(e -> listener.close(matter.matterKey()));
        panel.add(Box.createVerticalStrut(GAP / 2));
        panel.add(flush(close));
        return panel;
    }

    /** Die Abschlusszeile, lesbar: die Nummer des Regelstands und den Stand der Rechtsquellen statt Kennungen. */
    static String closedBy(ExceptionCheckClosure closure) {
        String day = DATE.format(LocalDate.ofInstant(closure.closedAt(), ZoneId.systemDefault()));
        return CLOSED_BY.formatted(closure.closedBy(), day, readable(closure.catalogVersion()),
                closure.knowledgeGeneration().isEmpty() ? NO_SOURCES
                        : SOURCES_STAND.formatted(readable(closure.knowledgeGeneration())));
    }

    /** Die letzte Zahl einer Kennung, etwa 2 aus „public-2“; ohne Zahl die Kennung selbst. */
    static String readable(String id) {
        java.util.regex.Matcher number = TRAILING_NUMBER.matcher(id);
        return number.find() ? number.group(1) : id;
    }

    private static final java.util.regex.Pattern TRAILING_NUMBER = java.util.regex.Pattern.compile("(\\d+)\\D*$");

    // --- Was fehlt ------------------------------------------------------------------------------------------------

    private JComponent missing(String matterKey, List<Entry> open, List<Entry> done) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setAlignmentX(Component.LEFT_ALIGNMENT);
        for (Entry entry : open) {
            panel.add(openRow(matterKey, entry));
        }
        if (!done.isEmpty()) {
            JButton toggle = Comic.disclosure(DONE.formatted(done.size()), null);
            boolean shown = doneExpanded.contains(matterKey);
            Comic.disclose(toggle, shown);
            JPanel list = new JPanel();
            list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
            list.setOpaque(false);
            list.setBorder(BorderFactory.createEmptyBorder(0, INDENT, 0, 0));
            for (Entry entry : done) {
                list.add(doneRow(matterKey, entry));
            }
            list.setVisible(shown);
            toggle.addActionListener(e -> {
                boolean now = !Comic.disclosed(toggle);
                Comic.disclose(toggle, now);
                if (now) {
                    doneExpanded.add(matterKey);
                } else {
                    doneExpanded.remove(matterKey);
                }
                list.setVisible(now);
                rows.revalidate();
            });
            panel.add(left(toggle));
            panel.add(list);
        }
        return panel;
    }

    private JComponent openRow(String matterKey, Entry entry) {
        JPanel row = new JPanel(new BorderLayout(GAP, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        // Satz und Fundstelle gehören zusammen; der Abstand kommt danach, bei allen Zeilen gleich.
        row.setBorder(BorderFactory.createEmptyBorder(0, 0, GAP, 0));
        // Satz oben, die Fundstelle direkt darunter; Platz, den die Zeile mehr hat, bleibt unter beiden.
        JPanel text = new JPanel(new BorderLayout());
        text.setOpaque(false);
        text.add(Comic.wrapped(sentence(entry), Comic.TEXT, 13f), BorderLayout.NORTH);
        String where = ExtractionRows.source(entry.location());
        if (!where.isEmpty()) {
            JPanel below = new JPanel(new BorderLayout());
            below.setOpaque(false);
            below.add(sourceLink(where, entry.location()), BorderLayout.NORTH);
            text.add(below, BorderLayout.CENTER);
        }
        row.add(text, BorderLayout.CENTER);
        JComponent action = actionComponent(matterKey, entry);
        if (action != null) {
            // Oben bündig: Die Aktion steht auf der Höhe der ersten Zeile des Satzes.
            JPanel east = new JPanel(new BorderLayout());
            east.setOpaque(false);
            east.add(action, BorderLayout.NORTH);
            row.add(east, BorderLayout.EAST);
        }
        return row;
    }

    private JComponent doneRow(String matterKey, Entry entry) {
        // Kein Satzpunkt vor dem Mittelpunkt (UX-Manager 03.12.2026).
        String sentence = entry.settledBy().isEmpty() ? entry.sentence()
                : entry.sentence().replaceFirst("\\.$", "") + " · " + entry.settledBy();
        // Umbrechend statt abgeschnitten (Bild 03.12.2026: lange Sätze endeten mitten im Wort).
        JComponent text = Comic.wrapped(sentence, Comic.MUTED, DONE_SIZE);
        text.setAlignmentX(Component.LEFT_ALIGNMENT);
        Optional<UserInput.Field> field = correctable(entry);
        if (field.isEmpty()) {
            return text;
        }
        // Eine eigene Angabe (Jahr, Buch) bleibt korrigierbar: „Ändern“ nimmt sie zurück, das Eingabefeld kommt
        // wieder. Die Einordnung ändert der Umschalter oben.
        String key = field.get().documentWide() ? "" : matterKey;
        JLabel change = new JLabel(CHANGE);
        change.setFont(Comic.regular(DONE_SIZE));
        change.setForeground(Comic.BLUE);
        change.setToolTipText(CHANGE_TIP);
        Cursors.set(change, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        change.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                listener.remove(key, field.get());
            }
        });
        JPanel row = new JPanel(new BorderLayout(GAP, 0));
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.add(text, BorderLayout.CENTER);
        JPanel east = new JPanel(new BorderLayout());
        east.setOpaque(false);
        east.add(change, BorderLayout.NORTH);
        row.add(east, BorderLayout.EAST);
        return row;
    }

    /** Das Feld einer erledigten eigenen Angabe, die sich korrigieren lässt; sonst leer. */
    static Optional<UserInput.Field> correctable(Entry entry) {
        if (entry.remedy() != WhatIsMissing.Remedy.INPUT || entry.settledBy().isEmpty()) {
            return Optional.empty();
        }
        try {
            UserInput.Field field = UserInput.Field.valueOf(entry.subject());
            return field == UserInput.Field.CLASSIFICATION ? Optional.empty() : Optional.of(field);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private JLabel sourceLink(String text, SourceReference source) {
        JLabel link = new JLabel(text);
        link.setFont(Comic.regular(12.5f));
        link.setForeground(Comic.BLUE);
        link.setToolTipText(source.excerpt().isEmpty() ? SOURCE_TIP : "„" + source.excerpt() + "“. " + SOURCE_TIP);
        link.setAlignmentX(Component.LEFT_ALIGNMENT);
        Cursors.set(link, Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                listener.source(source);
            }
        });
        return link;
    }

    /**
     * Die Seite „Rechtsquelle“ (UX 2): statt der Sachverhalte der Steckbrief als Formular, vorbefüllt aus der
     * Extraktion, darunter „Als Rechtsquelle ablegen“. Ohne eingerichtete Ablage ist der Knopf aus, daneben
     * „Rechtsquellen-Ablage einrichten“.
     */
    private JComponent legalSourcePage() {
        if (profileForm == null || !review.document().equals(profileDocument)) {
            profileForm = new ProfileForm(LegalSourceProfile.draft(analysis));
            profileDocument = review.document();
            filedNote = "";
        }
        ProfileForm form = profileForm;
        JPanel page = new JPanel();
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        page.setOpaque(false);
        page.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(heading(PROFILE_HEADING, ""));
        form.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(form);
        Optional<String> target = actions.filingTarget();
        ComposerButton file = Comic.primary(FILE_AS_LEGAL_SOURCE, FILE_AS_LEGAL_SOURCE_TIP);
        WrappedText note = Comic.wrapped(filedNote.isEmpty()
                ? target.map(FILING_TARGET::formatted).orElse(NO_FILING_TARGET) : filedNote, Comic.MUTED, DONE_SIZE);
        Runnable update = () -> {
            file.setEnabled(target.isPresent() && form.facts().isPresent() && !FILING.equals(filedNote));
            file.setToolTipText(form.problem().isEmpty() ? FILE_AS_LEGAL_SOURCE_TIP : form.problem());
        };
        form.onChange(update);
        update.run();
        DocumentRef document = review.document();
        file.addActionListener(e -> form.facts().ifPresent(facts -> {
            filedNote = FILING;
            note.setText(FILING);
            update.run();
            actions.fileAsLegalSource(document, facts, message -> {
                filedNote = message;
                note.setText(message);
                update.run();
                listener.status(message);
            });
        }));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        buttons.setOpaque(false);
        buttons.add(file);
        if (target.isEmpty() && actions.canSetUp(LegalKnowledgeRepository.State.NOT_CONFIGURED.name())) {
            buttons.add(javax.swing.Box.createHorizontalStrut(GAP));
            ComposerButton setUp = Comic.button(SET_UP_SOURCES, SET_UP_TIP);
            setUp.addActionListener(e -> actions.setUp(LegalKnowledgeRepository.State.NOT_CONFIGURED.name()));
            buttons.add(setUp);
        }
        page.add(flush(buttons));
        note.setAlignmentX(Component.LEFT_ALIGNMENT);
        page.add(note);
        return page;
    }

    /**
     * „Ablegen…“: Auswahl aus der E-Akte oder einer Datei (UX 4); ohne E-Akte hat es nur ein Ziel und öffnet ohne Menü
     * gleich die Dateiauswahl (UX-Manager 03.12.2026).
     */
    private void fileMenu(JComponent anchor) {
        if (!listener.canPickFromEakte()) {
            actions.fileFromDisk(listener::status);
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem eakte = new JMenuItem(FILE_FROM_EAKTE);
        eakte.addActionListener(e -> listener.pickFromEakte());
        menu.add(eakte);
        JMenuItem disk = new JMenuItem(FILE_FROM_DISK);
        disk.addActionListener(e -> actions.fileFromDisk(listener::status));
        menu.add(disk);
        menu.show(anchor, 0, anchor.getHeight());
    }

    /** Genau eine Aktion je Art des Eintrags; ohne mögliche Aktion keine (die Fundstelle bleibt). */
    private JComponent actionComponent(String matterKey, Entry entry) {
        if (entry.remedy() == WhatIsMissing.Remedy.INPUT) {
            return input(matterKey, entry);
        }
        Action action = action(entry);
        if (action == null) {
            return null;
        }
        ComposerButton button = Comic.primary(action.text(), action.tip());
        if (entry.remedy() == WhatIsMissing.Remedy.DOCUMENT) {
            button.addActionListener(e -> fileMenu(button));
        } else {
            button.addActionListener(e -> action.run().run());
        }
        return button;
    }

    /** Die Aktion eines Eintrags ohne Eingabe; {@code null}, wenn die App sie nicht anbieten kann. */
    private Action action(Entry entry) {
        return switch (entry.remedy()) {
            case DOCUMENT -> actions.canFile() ? new Action(FILE, FILE_TIP, () -> { }) : null;
            case RELEASE -> actions.canRelease()
                    ? new Action(RELEASE, RELEASE_TIP, () -> actions.release(review.document())) : null;
            case SETUP -> actions.canSetUp(entry.subject())
                    ? new Action(setUpText(entry.subject()), SET_UP_TIP, () -> actions.setUp(entry.subject())) : null;
            case REANALYZE -> new Action(REANALYZE, REANALYZE_TIP, listener::reanalyze);
            default -> null; // Eingabe hat ihr Feld, Prüfen nur die Fundstelle
        };
    }

    static String setUpText(String subject) {
        return ReviewActions.legalSources(subject) ? SET_UP_SOURCES : SET_UP_MODEL;
    }

    /** Eine Angabe direkt in der Zeile: Jahreszahl als Feld, Buch und Einordnung als Umschalter, dazu „Übernehmen“. */
    private JComponent input(String matterKey, Entry entry) {
        UserInput.Field field;
        try {
            field = UserInput.Field.valueOf(entry.subject());
        } catch (IllegalArgumentException e) {
            return null;
        }
        String key = field.documentWide() ? "" : matterKey;
        ComposerButton apply = Comic.primary(APPLY, APPLY_TIP);
        // Abstand nur zwischen Feld und Knopf, nicht am Rand: alle Aktionen enden an derselben rechten Kante
        // (UX-Manager 03.12.2026).
        JPanel panel = new JPanel(new BorderLayout(GAP, 0));
        panel.setOpaque(false);
        if (field == UserInput.Field.ORIGIN_YEAR) {
            JTextField year = new PlaceholderField(YEAR_COLUMNS, YEAR_PLACEHOLDER);
            year.getAccessibleContext().setAccessibleName(field.label());
            BooleanSupplier valid = () -> validYear(year.getText());
            apply.setEnabled(false);
            year.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    apply.setEnabled(valid.getAsBoolean());
                }

                @Override
                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    apply.setEnabled(valid.getAsBoolean());
                }

                @Override
                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    apply.setEnabled(valid.getAsBoolean());
                }
            });
            Runnable submit = () -> {
                if (valid.getAsBoolean()) {
                    listener.enter(key, field, year.getText().strip());
                }
            };
            year.addActionListener(e -> submit.run());
            apply.addActionListener(e -> submit.run());
            panel.add(year, BorderLayout.CENTER);
        } else {
            Map<String, String> choices = new LinkedHashMap<>();
            if (field == UserInput.Field.BOOK) {
                choices.put(ADVANCE, DeadlineFieldKeys.BOOK_ADVANCE);
                choices.put(CUSTODY, DeadlineFieldKeys.BOOK_CUSTODY);
            } else {
                choices.put(SINGLE_CASE, UserInput.SINGLE_CASE);
                choices.put(LEGAL_SOURCE, UserInput.LEGAL_SOURCE);
            }
            SegmentedToggle toggle = new SegmentedToggle();
            // Ohne Vorwahl: Die Angabe macht der Benutzer, die App schlägt nichts vor.
            choices.keySet().forEach(name -> toggle.segment(name, null, choices.size()));
            toggle.getAccessibleContext().setAccessibleName(field.label());
            apply.setEnabled(false);
            toggle.onSelect(choice -> apply.setEnabled(true));
            apply.addActionListener(e -> {
                String value = choices.get(toggle.selected());
                if (value != null) {
                    listener.enter(key, field, value);
                }
            });
            panel.add(toggle, BorderLayout.CENTER);
        }
        panel.add(apply, BorderLayout.EAST);
        return panel;
    }

    private static boolean validYear(String text) {
        try {
            int year = Integer.parseInt(text.strip());
            return year >= UserInput.FIRST_YEAR && year <= UserInput.LAST_YEAR;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // --- Bausteine ------------------------------------------------------------------------------------------------

    private FactTable table(List<AnalysisSection> sections, boolean headings) {
        FactTable table = new FactTable(listener::source);
        if (clipboard != null) {
            table.clipboard(clipboard);
        }
        DocumentAnalysis part = new DocumentAnalysis(analysis.document(), analysis.state(), sections, "",
                analysis.sample(), List.of(), List.of());
        table.rows(headings ? ExtractionRows.rows(part)
                : ExtractionRows.rows(part).stream().filter(row -> !row.isHeading()).toList());
        tables.add(table);
        return table;
    }

    private static JComponent heading(String text, String key) {
        JLabel label = new JLabel(text);
        label.setFont(Comic.semiBold(13f));
        label.setForeground(Comic.INK);
        label.setBorder(BorderFactory.createEmptyBorder(GAP, 0, GAP / 2, 0));
        label.setName(key);
        return left(label);
    }

    /** Bausteine nebeneinander, bündig an der linken Kante von Text und Tabelle. */
    private static JComponent flush(Component... components) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        row.setOpaque(false);
        for (int i = 0; i < components.length; i++) {
            if (i > 0) {
                row.add(Box.createHorizontalStrut(GAP));
            }
            row.add(components[i]);
        }
        return left(row);
    }

    private static JComponent left(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        return component;
    }

    /**
     * Die Abschnitte der Analyse je stabiler Kennung des Sachverhalts, so wie der Core sie bildet
     * ({@link MatterKeys}); ohne benannten Sachverhalt gehört alles zum ganzen Dokument.
     */
    static Map<String, List<AnalysisSection>> sectionsByMatter(DocumentAnalysis analysis) {
        Map<String, List<AnalysisSection>> byId = new LinkedHashMap<>();
        for (AnalysisSection section : analysis.sections()) {
            byId.computeIfAbsent(section.matterId(), id -> new ArrayList<>()).add(section);
        }
        if (byId.keySet().stream().anyMatch(id -> !id.isEmpty())) {
            byId.remove("");
        }
        Map<String, List<AnalysisSection>> byKey = new LinkedHashMap<>();
        byId.forEach((id, sections) -> {
            List<ExtractedField> fields = new ArrayList<>();
            sections.forEach(section -> fields.addAll(section.fields()));
            byKey.computeIfAbsent(MatterKeys.of(id, fields), key -> new ArrayList<>()).addAll(sections);
        });
        return byKey;
    }

    // --- für Tests ------------------------------------------------------------------------------------------------

    MessagePlate plate() {
        return plate;
    }

    SegmentedToggle classification() {
        return classification;
    }

    JPanel rows() {
        return rows;
    }

    List<FactTable> tables() {
        return List.copyOf(tables);
    }

    /** Eine Aktion mit Text, Tooltip und Wirkung. */
    private record Action(String text, String tip, Runnable run) {
    }
}
