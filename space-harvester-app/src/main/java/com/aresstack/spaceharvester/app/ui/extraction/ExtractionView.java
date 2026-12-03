package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.StatusLabel;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReview;
import com.aresstack.spaceharvester.application.deadlines.UserInput;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysisProvider;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import com.aresstack.spaceharvester.application.observe.Subscription;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * Die Ansicht „Extraktion“ eines Dokuments (experimentell): eine Tabelle Information · Wert · Stand · Fundstelle,
 * gruppiert nach fachlichen Abschnitten, darüber fest die gelbe Zeile „Experimentell – nicht fachlich geprüft“ und
 * darunter die Hinweise der Analyse ({@link DocumentAnalysis#notes()}), etwa „nur die Mustersuche ist gelaufen“.
 *
 * <p>Kennt keine Feldnamen und keine Regeln; sie zeigt nur, was der {@link DocumentAnalysisProvider} liefert. Ohne
 * angeschlossene Analyse ({@link DocumentAnalysisProvider#NONE}) steht „Noch nicht analysiert“, und „Analyse starten“
 * bleibt deaktiviert. Eigene Leiste und Knöpfe hat sie nicht (UX): {@link #actions()} gehört in die Fußleiste des Deck
 * bzw. die Tab-Zeile der Seitenansicht, {@link #statusInfo()} in die Statuszeile der App.
 *
 * <p>Gelesen und angestoßen wird im Hintergrund ({@link Runner}); ein spätes Ergebnis eines inzwischen gewechselten
 * Dokuments wird verworfen. Beim Wechsel ist die Tabelle sofort leer. Neue Ergebnisse meldet der Anbieter über
 * {@link DocumentAnalysisProvider#observe} (ADR 0027, kein Polling); dann liest die Ansicht neu. {@link #close()} meldet
 * ab. Ändert nie ein Dokument. Nur auf dem EDT.
 */
public final class ExtractionView extends JPanel {

    static final String EXPERIMENTAL = "Experimentell – nicht fachlich geprüft";
    static final String SAMPLE = " · Beispieldaten, keine echten Analyseergebnisse";
    static final String START = "Analyse starten";
    static final String START_LATER = "Analyse starten – folgt, noch kein Analysedienst angeschlossen";
    static final String LOADING = "Wird geladen …";

    private static final String TABLE_CARD = "table";
    private static final String MESSAGE_CARD = "message";
    private static final String REVIEW_CARD = "review";

    /** Holt Werte im Hintergrund und meldet sie auf dem EDT; in Tests sofort. */
    public interface Runner {
        <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure);
    }

    private final Runner runner;
    private DocumentAnalysisProvider provider;
    private final FactTable facts = new FactTable(source -> this.onSource.accept(source));
    private final ReviewPanel reviewPanel = new ReviewPanel(new ReviewListener());
    private ReviewAccess reviews = ReviewAccess.NONE;
    private ReviewActions reviewActions = ReviewActions.NONE;
    /** Dokument, das der Benutzer per Kontextmenü als Rechtsquelle ablegen will; seine Einordnung folgt beim Laden. */
    private DocumentRef legalSourceWanted;
    /** Die Auswahl aus der E-Akte für „Ablegen…“; {@code null} ohne E-Akte. */
    private Runnable eaktePicker;
    private Subscription reviewSubscription = Subscription.NONE;
    /** Das gezeigte Prüfergebnis; {@code null}, solange der Prüfpfad nicht zu sehen ist. */
    private DeadlineReview review;
    private final JLabel experimental = notice(EXPERIMENTAL);
    /** Höchstens so viele Hinweiszeilen stehen ohne Scrollen da; der Rest scrollt, die Tabelle bleibt sichtbar. */
    static final int VISIBLE_HINTS = 3;

    /** Die Hinweise der Analyse unter der gelben Zeile, je Hinweis eine Zeile. */
    private final JPanel hints = new JPanel();
    /** Rahmen der Hinweise: scrollt ab {@link #VISIBLE_HINTS} Zeilen; unsichtbar ohne Hinweise. */
    private final JPanel hintArea = new JPanel(new BorderLayout()) {
        @Override
        public java.awt.Dimension getPreferredSize() {
            java.awt.Dimension size = super.getPreferredSize();
            size.height = Math.min(size.height, hintHeight());
            return size;
        }
    };
    private final JLabel message = Comic.muted(" ");
    private final CardLayout cards = new CardLayout();
    private final JPanel stage = new JPanel(cards);
    private final IconButton start = new IconButton(Glyph.SPARKLE, START_LATER);
    private final JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.CENTER, 6, 0));
    private final StatusLabel status = new StatusLabel();
    private Consumer<SourceReference> onSource = source -> { };
    private Consumer<StatusNote> statusObserver = note -> { };
    private StatusNote currentStatus = StatusNote.plain(" ");

    private Subscription subscription = Subscription.NONE;
    private DocumentRef shown;
    private DocumentAnalysis analysis;
    /** Zählt jeden Wechsel und jeden Auftrag; nur das Ergebnis des letzten zählt. */
    private long generation;
    /** Ob der Anbieter das gezeigte Dokument analysieren kann (für „Neu analysieren“ im Prüfpfad). */
    private boolean canStart;

    public ExtractionView(DocumentAnalysisProvider provider) {
        this(provider, new Runner() {
            @Override
            public <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
                Background.run(work, onSuccess, onFailure);
            }
        });
    }

    ExtractionView(DocumentAnalysisProvider provider, Runner runner) {
        super(new BorderLayout());
        this.provider = Objects.requireNonNull(provider, "provider");
        this.runner = Objects.requireNonNull(runner, "runner");
        setBackground(Comic.SURFACE);

        hints.setLayout(new BoxLayout(hints, BoxLayout.Y_AXIS));
        hints.setOpaque(false);
        var hintScroll = Comic.scroll(hints);
        hintScroll.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        hintArea.setOpaque(false);
        hintArea.add(hintScroll, BorderLayout.CENTER);
        hintArea.setVisible(false);
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(experimental, BorderLayout.NORTH);
        head.add(hintArea, BorderLayout.CENTER);
        add(head, BorderLayout.NORTH);

        message.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel messagePanel = new JPanel(new BorderLayout());
        messagePanel.setOpaque(false);
        messagePanel.add(message, BorderLayout.CENTER);
        stage.setOpaque(false);
        stage.add(facts.scrolling(), TABLE_CARD);
        stage.add(messagePanel, MESSAGE_CARD);
        stage.add(reviewPanel, REVIEW_CARD);
        add(stage, BorderLayout.CENTER);

        start.addActionListener(e -> startAnalysis());
        actions.setOpaque(false);
        actions.add(start);
        subscribe();
        refresh();
    }

    /** Meldet sich beim Anbieter ab; danach liest die Ansicht nur noch auf {@link #show}. */
    public void close() {
        subscription.close();
        subscription = Subscription.NONE;
        reviewSubscription.close();
        reviewSubscription = Subscription.NONE;
    }

    private void subscribe() {
        subscription.close();
        subscription = provider.observe(changed -> SwingUtilities.invokeLater(() -> {
            if (changed != null && changed.equals(shown)) {
                reload();
            }
        }));
    }

    /** Die Aktionen für Fußleiste bzw. Tab-Zeile; derselbe Baustein über die ganze Laufzeit. */
    public JComponent actions() {
        return actions;
    }

    /** Der Stand des Dokuments für die Statuszeile der App. */
    public JComponent statusInfo() {
        return status;
    }

    /** Meldet jeden neuen Stand für eine Statuszeile, die der Bereich selbst führt. */
    public void onStatus(Consumer<StatusNote> observer) {
        statusObserver = Objects.requireNonNull(observer, "observer");
    }

    /** Der zuletzt gemeldete Stand. */
    public StatusNote currentStatus() {
        return currentStatus;
    }

    /** Wird mit der Fundstelle gerufen, wenn der Nutzer auf sie klickt (Sprung in die Vorschau). */
    public void onSource(Consumer<SourceReference> action) {
        onSource = Objects.requireNonNull(action, "action");
    }

    /** Tauscht die Analyse aus, etwa wenn der Analysedienst angeschlossen wird; liest das gezeigte Dokument neu. */
    public void provider(DocumentAnalysisProvider other) {
        provider = Objects.requireNonNull(other, "other");
        subscribe();
        show(shown);
    }

    /**
     * Schließt die Fristprüfung an (ADR 0035, Paket 4d): Bei einer fertigen Analyse zeigt die Ansicht dann den Prüfpfad
     * statt nur der Faktentabelle. {@link ReviewAccess#NONE} trennt sie. Liest das gezeigte Dokument neu.
     *
     * @param access  Zugang zur Fristprüfung des Core
     * @param actions was der Prüfpfad außerhalb der Ansicht öffnet (Einstellungen, Ablegen)
     */
    public void reviews(ReviewAccess access, ReviewActions actions) {
        reviews = Objects.requireNonNull(access, "access");
        reviewActions = actions == null ? ReviewActions.NONE : actions;
        reviewSubscription.close();
        reviewSubscription = reviews.observe(changed -> SwingUtilities.invokeLater(() -> {
            if (changed != null && changed.equals(shown)) {
                reload();
            }
        }));
        show(shown);
    }

    /** Das gezeigte Dokument; {@code null}: keins. Die Tabelle ist sofort leer, das Ergebnis kommt im Hintergrund. */
    public void show(DocumentRef document) {
        long mine = ++generation;
        if (!Objects.equals(document, shown)) {
            reviewPanel.reset();
        }
        shown = document;
        analysis = null;
        review = null;
        facts.rows(List.of());
        if (document == null) {
            refresh();
            return;
        }
        message.setText(LOADING);
        refresh();
        load(mine, document);
    }

    /** Liest das Ergebnis des gezeigten Dokuments neu, ohne die Tabelle vorher zu leeren (Meldung des Anbieters). */
    void reload() {
        if (shown != null) {
            load(++generation, shown);
        }
    }

    private void load(long mine, DocumentRef document) {
        DocumentAnalysisProvider asked = provider;
        ReviewAccess checked = reviews;
        runner.run(() -> loaded(asked, checked, document),
                loaded -> {
                    if (mine == generation) {
                        apply(loaded.analysis(), loaded.canAnalyze(), loaded.review());
                    }
                },
                failure -> {
                    if (mine == generation) {
                        apply(DocumentAnalysis.failed(document, reason(failure)), false, null);
                    }
                });
    }

    /** Liest Analyse und, bei fertiger Analyse, das Prüfergebnis; im Hintergrund. */
    private static Loaded loaded(DocumentAnalysisProvider asked, ReviewAccess checked, DocumentRef document)
            throws Exception {
        DocumentAnalysis result = asked.result(document);
        DeadlineReview checkedReview = null;
        if (checked.connected() && result != null && result.state() == AnalysisState.COMPLETED
                && document.equals(result.document())) {
            checkedReview = checked.review(document);
        }
        return new Loaded(result, asked.canAnalyze(document), checkedReview);
    }

    /** Das gezeigte Dokument; {@code null} ohne. */
    public DocumentRef shown() {
        return shown;
    }

    /** Das gezeigte Ergebnis; {@code null} solange keins geladen ist. */
    DocumentAnalysis analysis() {
        return analysis;
    }

    void clipboard(Consumer<String> target) {
        facts.clipboard(target);
        reviewPanel.clipboard(target);
    }

    JTable table() {
        return facts.table();
    }

    ReviewPanel reviewPanel() {
        return reviewPanel;
    }

    /** Ob der Prüfpfad statt der Faktentabelle zu sehen ist. */
    boolean reviewShown() {
        return review != null;
    }

    IconButton startButton() {
        return start;
    }

    String messageText() {
        return message.getText();
    }

    String experimentalText() {
        return experimental.getText();
    }

    /** Die gezeigten Hinweise; leer, wenn keine sichtbar sind. */
    List<String> hintTexts() {
        if (!hintArea.isVisible()) {
            return List.of();
        }
        return java.util.Arrays.stream(hints.getComponents())
                .map(component -> ((JLabel) component).getText()).toList();
    }

    /**
     * Zeigt, was bei der Analyse nicht gelaufen ist (KI nicht freigegeben, kein Modell, Angaben verworfen, Text
     * gekürzt), in derselben gelben Zeile wie „Experimentell“; ohne sie hielte man das Ergebnis für vollständig.
     */
    private void showHints(List<String> notes) {
        hints.removeAll();
        for (String note : notes) {
            JLabel line = notice(ExtractionRows.HINT + note);
            line.setToolTipText(note);
            line.setAlignmentX(Component.LEFT_ALIGNMENT);
            line.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, line.getPreferredSize().height));
            hints.add(line);
        }
        hintArea.setVisible(!notes.isEmpty());
        hintArea.revalidate();
        hintArea.repaint();
    }

    /** Die Höhe der ersten {@link #VISIBLE_HINTS} Hinweiszeilen. */
    private int hintHeight() {
        int height = 0;
        Component[] lines = hints.getComponents();
        for (int i = 0; i < Math.min(VISIBLE_HINTS, lines.length); i++) {
            height += lines[i].getPreferredSize().height;
        }
        return height;
    }

    /** Die Höhe, die die Hinweise oben einnehmen; 0 ohne Hinweise. */
    int hintAreaHeight() {
        return hintArea.isVisible() ? hintArea.getPreferredSize().height : 0;
    }

    /** Eine gelbe Hinweiszeile wie „Experimentell – nicht fachlich geprüft“. */
    private static JLabel notice(String text) {
        JLabel label = new JLabel(text);
        label.setOpaque(true);
        label.setBackground(Comic.NOTICE);
        label.setForeground(StatusLabel.WARNING_COLOR);
        label.setFont(Comic.semiBold(12.5f));
        label.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Comic.YELLOW), BorderFactory.createEmptyBorder(4, 8, 4, 8)));
        return label;
    }

    /** Kopiert den Wert der gewählten Zeile; Überschriften und leere Werte nicht. */
    void copySelectedValue() {
        facts.copySelectedValue();
    }

    private void startAnalysis() {
        DocumentRef document = shown;
        DocumentAnalysisProvider asked = provider;
        if (document == null || !asked.canAnalyze(document)) {
            return;
        }
        long mine = ++generation;
        ReviewAccess checked = reviews;
        apply(DocumentAnalysis.inProgress(document), false, null);
        runner.run(() -> {
                    asked.startAnalysis(document);
                    return loaded(asked, checked, document);
                },
                loaded -> {
                    if (mine == generation) {
                        apply(loaded.analysis(), loaded.canAnalyze(), loaded.review());
                    }
                },
                failure -> {
                    if (mine == generation) {
                        apply(DocumentAnalysis.failed(document, reason(failure)), asked.canAnalyze(document), null);
                    }
                });
    }

    private void apply(DocumentAnalysis result, boolean canAnalyze, DeadlineReview checked) {
        if (result == null || !Objects.equals(result.document(), shown)) {
            // Ein Ergebnis, das nicht zum gezeigten Dokumentstand gehört, erscheint nie
            result = shown == null ? null : DocumentAnalysis.notAnalyzed(shown);
            checked = null;
        }
        analysis = result;
        review = checked != null && result != null && result.state() == AnalysisState.COMPLETED
                && checked.document().equals(result.document()) ? checked : null;
        canStart = canAnalyze;
        facts.rows(ExtractionRows.rows(result));
        if (review != null) {
            reviewPanel.show(result, review, reviewActions);
            if (review.document().equals(legalSourceWanted)) {
                legalSourceWanted = null;
                if (!review.classification().legalSource()) {
                    // „Als Rechtsquelle ablegen“ ist die Wahl des Benutzers: als seine Einordnung angeben (UX 2).
                    act(document -> reviews.enter(document, "", UserInput.Field.CLASSIFICATION,
                            UserInput.LEGAL_SOURCE));
                }
            }
        }
        start.setEnabled(canAnalyze && result != null && result.state() != AnalysisState.IN_PROGRESS);
        start.setToolTipText(canAnalyze ? START : START_LATER);
        message.setText(ExtractionRows.status(result));
        refresh();
    }

    private void refresh() {
        if (shown == null) {
            message.setText(ExtractionRows.status(null));
            start.setEnabled(false);
        }
        boolean sample = analysis != null && analysis.sample();
        experimental.setText(sample ? EXPERIMENTAL + SAMPLE : EXPERIMENTAL);
        // Was der Prüfpfad schon als Eintrag zeigt (Platte oder Zeile), steht nicht zusätzlich als Hinweis da.
        showHints(review == null ? ExtractionRows.notes(analysis)
                : ExtractionRows.notes(analysis, reviewPanel.notesShownAsEntries()));
        cards.show(stage, review != null ? REVIEW_CARD : facts.rowCount() > 0 ? TABLE_CARD : MESSAGE_CARD);
        StatusNote.Tone tone = analysis != null && analysis.state() == AnalysisState.FAILED
                ? StatusNote.Tone.ERROR : StatusNote.Tone.PLAIN;
        String text = shown != null && analysis == null ? LOADING : ExtractionRows.status(analysis);
        currentStatus = new StatusNote("Extraktion: " + text, tone, null, null);
        status.show(currentStatus);
        statusObserver.accept(currentStatus);
    }

    private static String reason(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String text = cause.getMessage();
        return text == null || text.isBlank() ? cause.getClass().getSimpleName() : text;
    }

    /** Ob die App Rechtsquellen ablegen kann ({@link ReviewActions#canFile()}). */
    public boolean canFile() {
        return reviews.connected() && reviewActions.canFile();
    }

    /**
     * Zeigt beim Dokument die Seite „Rechtsquelle“ mit dem Steckbrief, sobald seine Analyse fertig ist (Kontextmenü
     * „Als Rechtsquelle ablegen“ im Baum). Ohne fertige Analyse startet der Benutzer sie wie sonst per Klick.
     */
    /** Die Auswahl aus der E-Akte für „Ablegen…“ → „Aus der E-Akte…“ (Paket 4b2); {@code null} nimmt sie weg. */
    public void eaktePicker(Runnable picker) {
        eaktePicker = picker;
    }

    public void wantLegalSource(DocumentRef document) {
        legalSourceWanted = Objects.requireNonNull(document, "document");
        if (review != null) {
            apply(analysis, canStart, review);
        }
    }

    /** Ein Satz in der Statuszeile der Extraktion. */
    private void say(String text) {
        currentStatus = StatusNote.plain(text);
        status.show(currentStatus);
        statusObserver.accept(currentStatus);
    }

    private record Loaded(DocumentAnalysis analysis, boolean canAnalyze, DeadlineReview review) {
    }

    /** Gibt die Schritte des Prüfpfads an den Core weiter (im Hintergrund) und zeigt das neue Prüfergebnis. */
    private final class ReviewListener implements ReviewPanel.Listener {

        @Override
        public void enter(String matterKey, UserInput.Field field, String value) {
            act(document -> reviews.enter(document, matterKey, field, value));
        }

        @Override
        public void close(String matterKey) {
            act(document -> reviews.close(document, matterKey));
        }

        @Override
        public void reopen(String matterKey) {
            act(document -> reviews.reopen(document, matterKey));
        }

        @Override
        public void remove(String matterKey, UserInput.Field field) {
            act(document -> reviews.remove(document, matterKey, field));
        }

        @Override
        public void reanalyze() {
            if (canStart) {
                startAnalysis();
            }
        }

        @Override
        public void source(SourceReference source) {
            onSource.accept(source);
        }

        @Override
        public boolean confirm(String title, String question) {
            return Dialogs.confirm(ExtractionView.this, title, question);
        }

        @Override
        public void status(String text) {
            say(text);
        }

        @Override
        public boolean canPickFromEakte() {
            return eaktePicker != null;
        }

        @Override
        public void pickFromEakte() {
            if (eaktePicker != null) {
                eaktePicker.run();
            }
        }
    }

    /** Ein Schritt des Benutzers: der Core prüft sofort neu (das ist der Klick, kein Hintergrund ohne Klick). */
    private void act(java.util.function.Function<DocumentRef, DeadlineReview> step) {
        DocumentRef document = shown;
        DocumentAnalysis current = analysis;
        if (document == null || current == null) {
            return;
        }
        long mine = ++generation;
        boolean startable = canStart;
        runner.run(() -> step.apply(document),
                checked -> {
                    if (mine == generation) {
                        apply(current, startable, checked);
                    }
                },
                failure -> {
                    if (mine == generation) {
                        StatusNote note = new StatusNote("Extraktion: " + reason(failure), StatusNote.Tone.ERROR,
                                null, null);
                        currentStatus = note;
                        status.show(note);
                        statusObserver.accept(note);
                    }
                });
    }
}
