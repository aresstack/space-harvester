package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReview;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReviewer;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository;
import com.aresstack.spaceharvester.application.deadlines.LegalSourceProfile;
import com.aresstack.spaceharvester.application.deadlines.DeadlineReviews;
import com.aresstack.spaceharvester.application.deadlines.DeadlineRuleEvaluator;
import com.aresstack.spaceharvester.application.deadlines.InMemoryDeadlineReviewStore;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository.State;
import com.aresstack.spaceharvester.application.deadlines.PublicDeadlineRules;
import com.aresstack.spaceharvester.application.deadlines.UserInput;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysisProvider;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.SourceReference;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import java.awt.Component;
import java.awt.Container;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.BOOKING_POINT;
import static org.assertj.core.api.Assertions.assertThat;

/** Der Prüfpfad in der Extraktion (ADR 0035, Paket 4d), mit erfundenen Daten und der echten Fristprüfung des Core. */
class ReviewPanelTest {

    private static final DocumentRef DOC = new DocumentRef("eakte", "/akte/erfunden-42.pdf", "etag-1");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC);

    private static final ExtractionView.Runner NOW = new ExtractionView.Runner() {
        @Override
        public <T> void run(Callable<T> work, Consumer<T> onSuccess, Consumer<Throwable> onFailure) {
            try {
                onSuccess.accept(work.call());
            } catch (Exception e) {
                onFailure.accept(e);
            }
        }
    };

    private final AtomicReference<DocumentAnalysis> analysis = new AtomicReference<>(analysis(List.of()));
    private final DeadlineReviews core = new DeadlineReviews(
            new DeadlineReviewer(new DeadlineRuleEvaluator(new PublicDeadlineRules(), CLOCK)),
            new InMemoryDeadlineReviewStore(), document -> analysis.get(), LegalKnowledgeRepository.NONE, () -> "",
            CLOCK);
    private final ReviewAccess access = ReviewAccess.of(core, () -> "tester");
    private final DocumentAnalysisProvider provider = document -> analysis.get();

    /** Ein erfundenes Schreiben mit einem Konto (Buchungsstelle), ohne Buch und ohne Entstehungsjahr. */
    private static DocumentAnalysis analysis(List<AnalysisNote> notes) {
        ExtractedField point = new ExtractedField(BOOKING_POINT, "Buchungsstelle", "9099 0000 42", "9099 0000 42",
                FieldStatus.EXPLICIT, ExtractionOrigin.REGEX, null, true,
                new SourceReference("", 1, 2, 10, 22, "9099 0000 42"), null, "", "");
        ExtractedField issuer = new ExtractedField(
                com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.ISSUER, "Aussteller",
                "Musterbehörde (erfunden)", "Musterbehörde (erfunden)", FieldStatus.EXPLICIT, ExtractionOrigin.REGEX,
                null, true, new SourceReference("", 1, 1, 0, 24, "Musterbehörde (erfunden)"), null, "", "");
        return new DocumentAnalysis(DOC, AnalysisState.COMPLETED, List.of(
                new AnalysisSection("", "", "Dokument", List.of(issuer)),
                new AnalysisSection("sachverhalt-1", "Konto 1", "Konto", List.of(point))), "", false, notes,
                List.of());
    }

    private ExtractionView view(ReviewActions actions) {
        ExtractionView view = new ExtractionView(provider, NOW);
        view.reviews(access, actions);
        view.show(DOC);
        return view;
    }

    @Test
    void completedAnalysisShowsTheReviewPathWithTheSentencesOfTheCore() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(ReviewActions.NONE);
            DeadlineReview review = core.review(DOC);

            assertThat(view.reviewShown()).isTrue();
            assertThat(view.reviewPanel().classification().selected()).isEqualTo(ReviewPanel.SINGLE_CASE);
            List<String> texts = texts(view.reviewPanel().rows());
            assertThat(review.matters()).hasSize(1);
            for (WhatIsMissing.Entry entry : review.matters().getFirst().missing().open()) {
                assertThat(texts).contains(entry.full());
            }
            for (WhatIsMissing.Entry entry : review.missing().open()) {
                assertThat(texts).contains(entry.full());
            }
            // Die Zahl entspricht den Zeilen unter „Was fehlt“
            int rows = review.matters().getFirst().missing().open().size();
            assertThat(rows).isPositive();
            assertThat(texts).contains(ReviewPanel.STILL_OPEN.formatted(rows), ReviewPanel.CLOSE_TEXT);
            AbstractButton close = button(view.reviewPanel().rows(), ReviewPanel.CLOSE);
            assertThat(close.isEnabled()).isFalse();
            assertThat(close.getToolTipText()).isEqualTo(ReviewPanel.NOT_COMPLETE);
            // Ohne Ablegen keine halbe Seite „Rechtsquelle“: kein Umschalter
            assertThat(view.reviewPanel().classification().isVisible()).isFalse();
            // Die Kopfdaten des Dokuments stehen mit Fundstelle im Block „Dokument“, die Faktentabelle des
            // Sachverhalts im Abschnitt
            assertThat(view.reviewPanel().tables()).hasSize(2);
            assertThat(view.reviewPanel().tables().getFirst().rowCount()).isEqualTo(1);
            assertThat(view.reviewPanel().tables().get(1).rowCount()).isPositive();
        });
    }

    @Test
    void choosingTheBookInTheRowGoesToTheCoreAndMovesTheEntryToDone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(ReviewActions.NONE);
            assertThat(core.review(DOC).matters().getFirst().missing().open())
                    .anyMatch(entry -> entry.subject().equals(UserInput.Field.BOOK.name()));

            SegmentedToggle book = toggle(view.reviewPanel().rows(), UserInput.Field.BOOK.label());
            AbstractButton apply = button(book.getParent(), ReviewPanel.APPLY);
            assertThat(apply.isEnabled()).isFalse();
            assertThat(book.selected()).isNull();
            book.select(ReviewPanel.ADVANCE);
            assertThat(apply.isEnabled()).isTrue();
            apply.doClick();

            DeadlineReview.Matter after = core.review(DOC).matters().getFirst();
            assertThat(after.missing().open())
                    .noneMatch(entry -> entry.subject().equals(UserInput.Field.BOOK.name()));
            assertThat(after.missing().done()).anyMatch(entry -> entry.settledBy().equals("Angabe von dir"));
            assertThat(texts(view.reviewPanel().rows()))
                    .contains(ReviewPanel.DONE.formatted(after.missing().done().size()));

            // Eine eigene Angabe bleibt korrigierbar: „Ändern“ nimmt sie zurück, das Eingabefeld ist wieder da.
            javax.swing.JLabel change = find(view.reviewPanel().rows(), javax.swing.JLabel.class).stream()
                    .filter(label -> ReviewPanel.CHANGE.equals(label.getText())).findFirst().orElseThrow();
            for (java.awt.event.MouseListener listener : change.getMouseListeners()) {
                listener.mouseClicked(new java.awt.event.MouseEvent(change, java.awt.event.MouseEvent.MOUSE_CLICKED,
                        0, 0, 1, 1, 1, false));
            }
            assertThat(core.review(DOC).matters().getFirst().missing().open())
                    .anyMatch(entry -> entry.subject().equals(UserInput.Field.BOOK.name()));
            assertThat(toggle(view.reviewPanel().rows(), UserInput.Field.BOOK.label())).isNotNull();
        });
    }

    @Test
    void choosingLegalSourceIsAnInputOfTheUser() throws Exception {
        ReviewActions filing = new ReviewActions() {
            @Override
            public boolean canFile() {
                return true;
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(filing);
            assertThat(view.reviewPanel().classification().isVisible()).isTrue();
            view.reviewPanel().classification().select(ReviewPanel.LEGAL_SOURCE);

            DeadlineReview review = core.review(DOC);
            assertThat(review.classification().legalSource()).isTrue();
            assertThat(review.classification().fromUser()).isTrue();
            assertThat(view.reviewPanel().classification().selected()).isEqualTo(ReviewPanel.LEGAL_SOURCE);
            // Bei einer Rechtsquelle der Steckbrief statt der Sachverhalte; ohne Ablage ist „Ablegen“ aus
            List<String> texts = texts(view.reviewPanel().rows());
            assertThat(texts).doesNotContain(ReviewPanel.CLOSE_TEXT)
                    .contains(ReviewPanel.PROFILE_HEADING, ReviewPanel.NO_FILING_TARGET);
            assertThat(button(view.reviewPanel().rows(), ReviewPanel.FILE_AS_LEGAL_SOURCE).isEnabled()).isFalse();
        });
    }

    @Test
    void fileAsLegalSourceHandsTheConfirmedProfileToTheAppAndShowsTheResult() throws Exception {
        List<LegalSourceProfile.Facts> filed = new ArrayList<>();
        ReviewActions filing = new ReviewActions() {
            @Override
            public boolean canFile() {
                return true;
            }

            @Override
            public Optional<String> filingTarget() {
                return Optional.of("Rechtsquellen (erfunden)");
            }

            @Override
            public void fileAsLegalSource(DocumentRef document, LegalSourceProfile.Facts facts,
                                          java.util.function.Consumer<String> done) {
                filed.add(facts);
                done.accept("Abgelegt (erfunden).");
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(filing);
            view.reviewPanel().classification().select(ReviewPanel.LEGAL_SOURCE);
            assertThat(texts(view.reviewPanel().rows())).contains("Ablage: Rechtsquellen (erfunden)");
            ProfileForm form = find(view.reviewPanel().rows(), ProfileForm.class).getFirst();
            assertThat(form.field(ProfileForm.IDENTIFIERS).getText()).as("vorbefüllt aus der Extraktion")
                    .isEqualTo("9099000042");
            form.field(ProfileForm.VALID_UNTIL).setText("31.13.2027");
            AbstractButton file = button(view.reviewPanel().rows(), ReviewPanel.FILE_AS_LEGAL_SOURCE);
            assertThat(file.isEnabled()).as("kein lesbares Datum").isFalse();
            form.field(ProfileForm.VALID_UNTIL).setText("31.12.2027");
            form.field(ProfileForm.ISSUER).setText("");
            form.field(ProfileForm.DATE).setText("");
            assertThat(file.isEnabled()).as("Pflichtangaben fehlen").isFalse();
            assertThat(file.getToolTipText()).isEqualTo(ProfileForm.INCOMPLETE.formatted("Aussteller, Datum"));
            form.field(ProfileForm.ISSUER).setText("Bundesministerium der Finanzen");
            form.field(ProfileForm.DATE).setText("01.02.2026");
            form.kind().setSelectedItem(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL);
            form.field(ProfileForm.IDENTIFIERS).setText("");
            assertThat(file.getToolTipText()).as("eine Einzelgenehmigung braucht „Gilt für“")
                    .isEqualTo(ProfileForm.INCOMPLETE.formatted(ProfileForm.IDENTIFIERS));
            form.field(ProfileForm.IDENTIFIERS).setText("9099 0000 42");
            assertThat(file.isEnabled()).isTrue();
            file.doClick();

            assertThat(filed).singleElement().satisfies(facts -> {
                assertThat(facts.kind()).isEqualTo(LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL);
                assertThat(facts.validUntil()).contains(java.time.LocalDate.of(2027, 12, 31));
                assertThat(facts.identifiers()).containsExactly("9099000042");
            });
            assertThat(texts(view.reviewPanel().rows())).contains("Abgelegt (erfunden).");
        });
    }

    @Test
    void whatDidNotRunStandsOnThePlateAndNotTwiceAsHint() throws Exception {
        analysis.set(analysis(List.of(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                "Das Dokument ist nicht für die KI freigegeben; nur die Mustersuche ist gelaufen."),
                new AnalysisNote(AnalysisNote.Code.TEXT_TRUNCATED, ""))));
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(ReviewActions.NONE);
            WhatIsMissing.Entry aiEntry = core.review(DOC).missing().open().stream()
                    .filter(entry -> entry.kind() == WhatIsMissing.Kind.AI_NOT_RUN).findFirst().orElseThrow();

            assertThat(view.reviewPanel().plate().sentence()).isEqualTo(aiEntry.sentence());
            assertThat(view.hintTexts()).containsExactly(
                    "Hinweis: Der Dokumenttext wurde gekürzt; nicht alles wurde gelesen.");
            // Weggeklickt bleibt sie weg, auch nach neuem Prüfergebnis
            view.reviewPanel().plate().clickClose();
            view.reload();
            assertThat(view.reviewPanel().plate().isVisible()).isFalse();
        });
    }

    @Test
    void releaseLinkOpensTheReleaseOfTheWholeStoreAndSetsNothing() throws Exception {
        // Den Namen der Ablage nennt die Fristprüfung; die App schließt ihn mit der E-Akte an.
        core.sourceNames(origin -> "E-Akte");
        analysis.set(analysis(List.of(new AnalysisNote(AnalysisNote.Code.AI_NOT_RELEASED,
                "Das Dokument ist nicht für die KI freigegeben; nur die Mustersuche ist gelaufen."))));
        List<DocumentRef> opened = new ArrayList<>();
        ReviewActions actions = new ReviewActions() {
            @Override
            public boolean canRelease() {
                return true;
            }

            @Override
            public void release(DocumentRef document) {
                opened.add(document);
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(actions);
            assertThat(view.reviewPanel().plate().sentence()).as("nennt die Quelle")
                    .isEqualTo("Die E-Akte ist für die KI nicht freigegeben. Gelaufen ist nur die Mustersuche.");
            view.reviewPanel().plate().clickAction();
            assertThat(opened).as("öffnet die Freigabe der Ablage des Dokuments").containsExactly(DOC);
            assertThat(core.review(DOC).missing().open()).as("gesetzt wird nichts")
                    .anyMatch(entry -> entry.kind() == WhatIsMissing.Kind.AI_NOT_RUN);
        });
    }

    @Test
    void setupLinksOnlyWhereTheAppCanOpenSomething() throws Exception {
        List<String> opened = new ArrayList<>();
        ReviewActions actions = new ReviewActions() {
            @Override
            public boolean canSetUp(String subject) {
                return true;
            }

            @Override
            public void setUp(String subject) {
                opened.add(subject);
            }
        };
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(actions);
            AbstractButton setUp = button(view.reviewPanel().rows(), ReviewPanel.SET_UP_SOURCES);
            setUp.doClick();
            assertThat(opened).containsExactly(State.NOT_CONFIGURED.name());

            ExtractionView without = view(ReviewActions.NONE);
            assertThat(find(without.reviewPanel().rows(), ReviewPanel.SET_UP_SOURCES)).isEmpty();
        });
    }

    @Test
    void closedAndStaleMattersSayWhoClosedAndWhatChanged() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = view(ReviewActions.NONE);
            DeadlineReview review = core.review(DOC);
            DeadlineReview.Matter matter = review.matters().getFirst();
            ExceptionCheckClosure closure = new ExceptionCheckClosure("tester", CLOCK.instant(),
                    review.catalogVersion(), "", DOC, matter.matterKey());
            DeadlineReview.Matter closed = new DeadlineReview.Matter(matter.matterKey(), matter.matterId(),
                    matter.heading(), matter.assessment(), matter.candidates(), WhatIsMissing.NOTHING,
                    Optional.of(closure), false);
            DeadlineReview done = new DeadlineReview(DOC, review.classification(), WhatIsMissing.NOTHING,
                    List.of(closed), review.catalogVersion(), "");
            view.reviewPanel().show(analysis.get(), done, ReviewActions.NONE);
            List<String> texts = texts(view.reviewPanel().rows());
            assertThat(texts).contains(ReviewPanel.CLOSED, ReviewPanel.closedBy(closure));
            assertThat(ReviewPanel.closedBy(closure)).isEqualTo(
                    "Abgeschlossen von tester am 03.12.2026 · Regelstand "
                            + ReviewPanel.readable(review.catalogVersion()) + " · Rechtsquellen keine");
            assertThat(ReviewPanel.readable("public-2")).isEqualTo("2");

            DeadlineReview.Matter stale = new DeadlineReview.Matter(matter.matterKey(), matter.matterId(),
                    matter.heading(), matter.assessment(), matter.candidates(), WhatIsMissing.NOTHING,
                    Optional.of(closure), true);
            DeadlineReview later = new DeadlineReview(DOC, review.classification(), WhatIsMissing.NOTHING,
                    List.of(stale), review.catalogVersion(), "g2");
            view.reviewPanel().show(analysis.get(), later, ReviewActions.NONE);
            assertThat(texts(view.reviewPanel().rows())).contains(ReviewPanel.STALE);
            assertThat(view.reviewPanel().plate().sentence()).isEqualTo(ReviewPanel.STALE_SOURCES);
            AbstractButton again = button(view.reviewPanel().rows(), ReviewPanel.CLOSE);
            assertThat(again.isEnabled()).isTrue();
        });
    }

    @Test
    void withoutReviewAccessTheFactTableStays() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ExtractionView view = new ExtractionView(provider, NOW);
            view.show(DOC);
            assertThat(view.reviewShown()).isFalse();
            assertThat(view.table().getRowCount()).isPositive();
        });
    }

    // --- Hilfen ---------------------------------------------------------------------------------------------------

    private static List<String> texts(Container root) {
        List<String> texts = new ArrayList<>();
        collect(root, texts);
        return texts;
    }

    private static void collect(Component component, List<String> texts) {
        if (component instanceof JLabel label && label.getText() != null) {
            texts.add(label.getText());
        } else if (component instanceof AbstractButton button && button.getText() != null) {
            texts.add(button.getText());
        } else if (component instanceof JTextComponent text) {
            texts.add(text.getText());
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collect(child, texts);
            }
        }
    }

    private static SegmentedToggle toggle(Component component, String name) {
        if (component instanceof SegmentedToggle toggle
                && name.equals(toggle.getAccessibleContext().getAccessibleName())) {
            return toggle;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                try {
                    return toggle(child, name);
                } catch (AssertionError ignored) {
                    // weiter suchen
                }
            }
        }
        throw new AssertionError("Kein Umschalter „" + name + "“");
    }

    private static <T> List<T> find(Component component, Class<T> type) {
        List<T> found = new ArrayList<>();
        if (type.isInstance(component)) {
            found.add(type.cast(component));
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                found.addAll(find(child, type));
            }
        }
        return found;
    }

    private static AbstractButton button(Container root, String text) {
        return find(root, text).orElseThrow(() -> new AssertionError("Kein Knopf „" + text + "“"));
    }

    private static Optional<AbstractButton> find(Component component, String text) {
        if (component instanceof AbstractButton button && text.equals(button.getText())) {
            return Optional.of(button);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                Optional<AbstractButton> found = find(child, text);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }
}
