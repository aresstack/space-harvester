package com.aresstack.spaceharvester.app.ui.extraction;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.SettingDialogs;
import com.aresstack.spaceharvester.application.deadlines.IdentifierNormalizer;
import com.aresstack.spaceharvester.application.deadlines.LegalKnowledgeRepository;
import com.aresstack.spaceharvester.application.deadlines.LegalSourceProfile;

import javax.swing.JComboBox;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Der Steckbrief einer Rechtsquelle als Formular (ADR 0035, Paket 4b2; UX-Manager 03.12.2026): Art, Aussteller, Datum,
 * Geschäftszeichen, gültig von, gültig bis, Kennzeichen. Vorbefüllt aus der Extraktion; was der Benutzer hier stehen
 * lässt, bestätigt er mit dem Ablegen. Dieselbe Form im Prüfpfad und beim Ablegen einer Datei. Nur auf dem EDT.
 */
public final class ProfileForm extends javax.swing.JPanel {

    static final String KIND = "Art";
    static final String ISSUER = "Aussteller";
    static final String DATE = "Datum";
    static final String FILE_REFERENCE = "Geschäftszeichen";
    static final String VALID_FROM = "Gültig von";
    static final String VALID_UNTIL = "Gültig bis";
    /** Die Kennzeichen, für die die Rechtsquelle gilt (UX-Manager 03.12.2026: „Gilt für“ statt „Kennzeichen“). */
    static final String IDENTIFIERS = "Gilt für";
    /** Der Hauptknopf im Prüfpfad und im Formular beim Ablegen einer Datei: legt wirklich ab, daher ohne Punkte. */
    public static final String FILE_AS_LEGAL_SOURCE = "Als Rechtsquelle ablegen";
    static final String DATE_PLACEHOLDER = "TT.MM.JJJJ";
    static final String IDENTIFIERS_HINT = "Buchungsstellen, Objektkonten oder Bewirtschafternummern, durch Komma "
            + "getrennt";
    static final String ISSUER_HINT = "Eine Einzelgenehmigung wirkt nur vom Bundesministerium der Finanzen (BMF)";
    static final String BAD_DATE = "„%s“ ist kein Datum. Bitte als TT.MM.JJJJ eingeben.";
    static final String INCOMPLETE = "Erst möglich, wenn der Steckbrief vollständig ist. Es fehlt: %s.";
    /** Abstand zwischen zwei Zeilen; ein Hinweis steht eng unter seinem Feld. */
    private static final int ROW_GAP = 10;
    /** Spaltenbreite der Datumsfelder. */
    private static final int DATE_COLUMNS = 10;
    /** Spaltenbreite der Textfelder. */
    private static final int TEXT_COLUMNS = 28;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** Die Arten mit ihrem Namen, in der Reihenfolge der Auswahl. */
    static final Map<LegalKnowledgeRepository.Kind, String> KIND_NAMES = Map.of(
            LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL, "Einzelgenehmigung",
            LegalKnowledgeRepository.Kind.DECREE, "Erlass",
            LegalKnowledgeRepository.Kind.GUIDELINE, "Rundschreiben",
            LegalKnowledgeRepository.Kind.SERVICE_INSTRUCTION, "Dienstanweisung",
            LegalKnowledgeRepository.Kind.NORM, "Rechtsnorm",
            LegalKnowledgeRepository.Kind.UNKNOWN, "Sonstiges");
    private static final List<LegalKnowledgeRepository.Kind> KIND_ORDER = List.of(
            LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL, LegalKnowledgeRepository.Kind.DECREE,
            LegalKnowledgeRepository.Kind.GUIDELINE, LegalKnowledgeRepository.Kind.SERVICE_INSTRUCTION,
            LegalKnowledgeRepository.Kind.NORM, LegalKnowledgeRepository.Kind.UNKNOWN);

    private final JComboBox<LegalKnowledgeRepository.Kind> kind = Comic.combo(
            value -> value == null ? "" : KIND_NAMES.get((LegalKnowledgeRepository.Kind) value));
    private final JTextField issuer = Comic.field(TEXT_COLUMNS);
    private final JTextField date = new PlaceholderField(DATE_COLUMNS, DATE_PLACEHOLDER);
    private final JTextField fileReference = Comic.field(TEXT_COLUMNS);
    private final JTextField validFrom = new PlaceholderField(DATE_COLUMNS, DATE_PLACEHOLDER);
    private final JTextField validUntil = new PlaceholderField(DATE_COLUMNS, DATE_PLACEHOLDER);
    private final JTextField identifiers = Comic.field(TEXT_COLUMNS);
    private Runnable onChange = () -> { };

    /** @param draft der Vorschlag aus der Extraktion, {@link LegalSourceProfile.Facts#EMPTY} ohne */
    public ProfileForm(LegalSourceProfile.Facts draft) {
        super(new BorderLayout());
        setOpaque(false);
        KIND_ORDER.forEach(kind::addItem);
        kind.getAccessibleContext().setAccessibleName(KIND);
        SettingDialogs.Rows rows = new SettingDialogs.Rows(ROW_GAP);
        rows.add(KIND, kind, null);
        rows.add(ISSUER, named(issuer, ISSUER), ISSUER_HINT);
        rows.add(DATE, named(date, DATE), null);
        rows.add(FILE_REFERENCE, named(fileReference, FILE_REFERENCE), null);
        rows.add(VALID_FROM, named(validFrom, VALID_FROM), null);
        rows.add(VALID_UNTIL, named(validUntil, VALID_UNTIL), null);
        rows.add(IDENTIFIERS, named(identifiers, IDENTIFIERS), IDENTIFIERS_HINT);
        add(rows, BorderLayout.CENTER);
        show(Objects.requireNonNull(draft, "draft"));
        kind.addActionListener(e -> onChange.run());
        for (JTextField field : List.of(issuer, date, fileReference, validFrom, validUntil, identifiers)) {
            field.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    onChange.run();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    onChange.run();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    onChange.run();
                }
            });
        }
    }

    /**
     * Macht {@code button} nur wählbar, solange nichts fehlt ({@link #problem()}); der Tooltip nennt, was fehlt. Für das
     * Formular beim Ablegen einer Datei; ersetzt {@link #onChange}.
     */
    public void guard(javax.swing.JComponent button) {
        Runnable update = () -> {
            String problem = problem();
            button.setEnabled(problem.isEmpty());
            button.setToolTipText(problem.isEmpty() ? null : problem);
        };
        onChange(update);
        update.run();
    }

    /** Wird nach jeder Eingabe gerufen. */
    public void onChange(Runnable action) {
        onChange = Objects.requireNonNull(action, "action");
    }

    /** Die eingetragenen Angaben; leer, solange ein Datum nicht lesbar ist ({@link #problem()}). */
    public Optional<LegalSourceProfile.Facts> facts() {
        if (!problem().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new LegalSourceProfile.Facts((LegalKnowledgeRepository.Kind) kind.getSelectedItem(),
                issuer.getText(), day(date), fileReference.getText(), day(validFrom), day(validUntil),
                Arrays.stream(identifiers.getText().split("[,;]")).map(String::strip).filter(s -> !s.isEmpty())
                        .toList()));
    }

    /**
     * Der erste Grund, warum die Angaben noch nicht übernommen werden können, sonst leer: ein unlesbares Datum oder
     * fehlende Pflichtangaben (Aussteller und Datum; bei einer Einzelgenehmigung auch „Gilt für“, ohne Kennzeichen
     * trägt sie nichts).
     */
    public String problem() {
        for (JTextField field : List.of(date, validFrom, validUntil)) {
            String text = field.getText().strip();
            if (!text.isEmpty() && IdentifierNormalizer.germanDate(text).isEmpty()) {
                return BAD_DATE.formatted(text);
            }
        }
        List<String> missing = new java.util.ArrayList<>();
        if (issuer.getText().isBlank()) {
            missing.add(ISSUER);
        }
        if (date.getText().isBlank()) {
            missing.add(DATE);
        }
        if (kind.getSelectedItem() == LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL
                && Arrays.stream(identifiers.getText().split("[,;]"))
                .noneMatch(part -> IdentifierNormalizer.digits(part).isPresent())) {
            missing.add(IDENTIFIERS);
        }
        return missing.isEmpty() ? "" : INCOMPLETE.formatted(String.join(", ", missing));
    }

    private void show(LegalSourceProfile.Facts facts) {
        kind.setSelectedItem(facts.kind());
        issuer.setText(facts.issuer());
        date.setText(facts.date().map(DAY::format).orElse(""));
        fileReference.setText(facts.fileReference());
        validFrom.setText(facts.validFrom().map(DAY::format).orElse(""));
        validUntil.setText(facts.validUntil().map(DAY::format).orElse(""));
        identifiers.setText(String.join(", ", facts.identifiers()));
    }

    private static Optional<LocalDate> day(JTextField field) {
        return IdentifierNormalizer.germanDate(field.getText().strip());
    }

    private static JTextField named(JTextField field, String name) {
        field.getAccessibleContext().setAccessibleName(name);
        return field;
    }

    // --- für Tests ---

    JTextField field(String name) {
        return switch (name) {
            case ISSUER -> issuer;
            case DATE -> date;
            case FILE_REFERENCE -> fileReference;
            case VALID_FROM -> validFrom;
            case VALID_UNTIL -> validUntil;
            case IDENTIFIERS -> identifiers;
            default -> throw new IllegalArgumentException(name);
        };
    }

    JComboBox<LegalKnowledgeRepository.Kind> kind() {
        return kind;
    }
}
