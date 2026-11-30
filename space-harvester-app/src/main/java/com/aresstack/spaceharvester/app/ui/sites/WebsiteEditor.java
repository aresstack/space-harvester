package com.aresstack.spaceharvester.app.ui.sites;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.paint.StrokeIcon;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.provingground.site.LoginAdapter;
import com.aresstack.spaceharvester.provingground.site.LoginDetection;
import com.aresstack.spaceharvester.provingground.site.LoginFields;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import com.aresstack.spaceharvester.provingground.site.Website;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;

/**
 * Ein Eintrag der Webseiten-Bibliothek (ADR 0050 Abschnitt 6) zum Bearbeiten: welche Webseite, ihre Rollen mit
 * Standardrolle, der Anmelde-Adapter und unter „Erweitert“ Selektoren, Erkennung der Anmeldeseite und die zwei Häkchen
 * für den Chat. Ein eigenes Steuerelement ohne Bezug zum Proving Ground (UX 28.11.2026): wer es zeigt, speichert über
 * {@link Host}. Sichtbar ist nur das Entscheidungsfeld des gewählten Wegs.
 */
public final class WebsiteEditor extends JPanel {

    public static final String ADD_TIP = "Webseite hinzufügen";
    public static final String RENAME_TIP = "Webseite umbenennen";
    public static final String DELETE_TIP = "Webseite löschen";
    public static final String JAVA_TIP = "Java des Anmelde-Adapters in der Mitte bearbeiten";
    public static final String NO_WEBSITE = "– keine –";
    static final String ADVANCED_KEY = "websites.advancedOpen";
    /** Abstand über und unter jeder Formularzeile. */
    static final int GAP = 2;
    /** Abstand zwischen Beschriftung und Feld. */
    static final int LABEL_GAP = 12;
    /** Abstand über und unter der Rollentabelle. */
    static final int SECTION_GAP = 8;
    /** Breite eines Zahlenfelds in Zeichen. */
    static final int NUMBER_COLUMNS = 5;
    private static final String NUMBER_PATTERN = "#";
    private static final float NUMBER_FONT_SIZE = 13f;

    /** Was das Steuerelement braucht: Speichern und Fragen übernimmt, wer es zeigt. */
    public interface Host {
        /** Die gezeigte Webseite wird gewählt ({@code id} null = keine). */
        void choose(String id);

        /** Eine neue Webseite anlegen (fragt den Namen). */
        void create();

        void rename(Website website);

        /** Löschen (fragt Ja/Nein mit der Zahl der Verweise). */
        void delete(Website website);

        /** Die Webseite hat sich geändert; {@code renamedRoles}: alter Name → neuer. */
        void changed(Website website, Map<String, String> renamedRoles);

        /**
         * Ohne Webseite wurden Rollen eingetragen: Wer das Steuerelement zeigt, legt dafür eine Webseite an (es soll
         * niemand erst eine Webseite anlegen müssen, um einen Testbenutzer einzutragen).
         */
        void rolesWithoutWebsite(List<com.aresstack.spaceharvester.provingground.model.TestUser> roles,
                                 String defaultRole);

        /** Das eigene Java des Adapters bearbeiten. */
        void editJava(Website website);

        /** Eine Eingabe ist ungültig (für die Statuszeile). */
        void problem(String message);

        /** „Passwort ändern“ für {@code role} der Webseite (Auftrag 3b). */
        default void changePassword(Website website, com.aresstack.spaceharvester.provingground.model.TestUser role) {
        }
    }

    /** Ein aufgenommener Testfall, der als Adapter gewählt werden kann. */
    public record Recorded(String directory, String reference, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final JComboBox<Object> websites = Comic.combo();
    private final IconButton add = new IconButton(ComposerIcons.plus(12), ADD_TIP).compact();
    private final IconButton rename = new IconButton(Glyph.PENCIL, RENAME_TIP).compact();
    private final IconButton delete = new IconButton(Glyph.TRASH, DELETE_TIP).compact();
    private final RolesEditor roles = new RolesEditor();
    private final JComboBox<LoginAdapter.Kind> kind = Comic.combo();
    private final JComboBox<Recorded> recorded = Comic.combo();
    private final IconButton java = new IconButton(codeIcon(), JAVA_TIP).compact();
    private final JPanel wayRow = new JPanel(new BorderLayout(8, 0));
    private final JLabel wayLabel = Comic.formLabel(" ");
    private final JButton advanced = Comic.disclosure("Erweitert",
            "Felder des Anmeldeformulars, Erkennung der Anmeldeseite, was der Chat darf und der Passwortwechsel");
    private final List<JComponent> advancedContent = new java.util.ArrayList<>();
    private final JPanel form = new JPanel(new GridBagLayout());
    private final JTextField userField = Comic.field(18);
    private final JTextField passwordField = Comic.field(18);
    private final JTextField otpField = Comic.field(18);
    private final JTextField submitField = Comic.field(18);
    private final JTextField prefixes = Comic.field(18);
    private final JTextField statusCodes = Comic.field(18);
    private final JCheckBox otherServer = Comic.checkBox("Anmeldeseite darf auf einem anderen Server liegen");
    private final JCheckBox chatMayLogin = Comic.checkBox("Chat darf sich anmelden");
    private final JCheckBox recordingsToAi = Comic.checkBox("Aufzeichnungen dürfen an die KI");
    // Passwortwechsel einer Rolle (Auftrag 3b): Seite, Felder, Regeln aus WD4J, alles einstellbar (UX 30.11.2026)
    private final JTextField changePath = Comic.field(18);
    private final JTextField currentField = Comic.field(18);
    private final JTextField newField = Comic.field(18);
    private final JTextField repeatField = Comic.field(18);
    private final JTextField changeSubmit = Comic.field(18);
    private final JSpinner length = number(PasswordRules.DEFAULT_LENGTH, 1);
    private final JTextField allowed = Comic.field(18);
    private final JCheckBox noMonthYear = Comic.checkBox("Kein Monat und kein Jahr zweistellig");
    private final JCheckBox limitUserChars = Comic.checkBox("Höchstens");
    private final JSpinner maxUserChars = number(PasswordRules.DEFAULT_MAX_USER_CHARS, 0);
    private final JCheckBox limitDigitRun = Comic.checkBox("Keine Ziffernfolge mit mehr als");
    private final JSpinner maxDigitRun = number(PasswordRules.DEFAULT_MAX_DIGIT_RUN, 1);
    private final JCheckBox differFromOld = Comic.checkBox("Ab Stelle");
    /** Die Stelle ab 1, wie man zählt; gespeichert ab 0 wie in WD4J. */
    private final JSpinner differFrom = number(PasswordRules.DEFAULT_DIFFER_FROM + 1, 1);
    private final JSpinner confirmDelay = number(PasswordChange.DEFAULT_CONFIRM_DELAY_SECONDS, 0);
    private final JSpinner attempts = number(PasswordRules.DEFAULT_ATTEMPTS, 1);

    private Host host;
    private Website shown;
    private boolean filling;

    public WebsiteEditor() {
        super(new BorderLayout(0, 6));
        setOpaque(false);
        for (LoginAdapter.Kind each : LoginAdapter.Kind.values()) {
            kind.addItem(each);
        }
        websites.getAccessibleContext().setAccessibleName("Webseite");
        websites.addActionListener(event -> {
            if (!filling && host != null) {
                Object chosen = websites.getSelectedItem();
                host.choose(chosen instanceof Website website ? website.id() : null);
            }
        });
        add.addActionListener(event -> {
            if (host != null) {
                host.create();
            }
        });
        rename.addActionListener(event -> {
            if (host != null && shown != null) {
                host.rename(shown);
            }
        });
        delete.addActionListener(event -> {
            if (host != null && shown != null) {
                host.delete(shown);
            }
        });
        kind.addActionListener(event -> {
            if (!filling && shown != null && kind.getSelectedItem() instanceof LoginAdapter.Kind chosen) {
                Website next = shown.withAdapter(shown.adapter().withKind(chosen));
                if (chosen == LoginAdapter.Kind.RECORDED && next.adapter().recordedCase() == null
                        && recorded.getSelectedItem() instanceof Recorded first) {
                    next = next.withAdapter(next.adapter().withRecorded(first.directory(), first.reference()));
                }
                changed(next);
                if (chosen == LoginAdapter.Kind.JAVA && host != null) {
                    host.editJava(shown);
                }
            }
        });
        recorded.addActionListener(event -> {
            if (!filling && shown != null && recorded.getSelectedItem() instanceof Recorded chosen) {
                changed(shown.withAdapter(shown.adapter().withRecorded(chosen.directory(), chosen.reference())));
            }
        });
        java.addActionListener(event -> {
            if (host != null && shown != null) {
                host.editJava(shown);
            }
        });
        for (JTextField field : List.of(userField, passwordField, otpField, submitField, prefixes, statusCodes)) {
            field.addActionListener(event -> fieldsEdited());
            field.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent event) {
                    fieldsEdited();
                }
            });
        }
        otherServer.addActionListener(event -> {
            if (!filling && shown != null) {
                changed(shown.withDetection(shown.detection().withOtherServer(otherServer.isSelected())));
            }
        });
        chatMayLogin.addActionListener(event -> {
            if (!filling && shown != null) {
                changed(shown.withChatMayLogin(chatMayLogin.isSelected()));
            }
        });
        recordingsToAi.addActionListener(event -> {
            if (!filling && shown != null) {
                changed(shown.withRecordingsToAi(recordingsToAi.isSelected()));
            }
        });

        changePasswordButton().addActionListener(event -> {
            String chosen = roles.selectedName();
            if (host != null && shown != null && chosen != null && shown.role(chosen) != null) {
                host.changePassword(shown, shown.role(chosen));
            }
        });
        for (JTextField field : List.of(changePath, currentField, newField, repeatField, changeSubmit, allowed)) {
            field.addActionListener(event -> passwordChangeEdited());
            field.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent event) {
                    passwordChangeEdited();
                }
            });
        }
        for (JCheckBox box : List.of(noMonthYear, limitUserChars, limitDigitRun, differFromOld)) {
            box.addActionListener(event -> passwordChangeEdited());
        }
        for (JSpinner spinner : List.of(length, maxUserChars, maxDigitRun, differFrom, confirmDelay, attempts)) {
            spinner.addChangeListener(event -> passwordChangeEdited());
        }

        // Ein Formular, eine Beschriftungsspalte, alle Felder in einer Flucht (UX 28.11.2026); die Rollen dazwischen
        // nur so hoch wie ihre Zeilen, darunter gleich die Anmeldung.
        form.setOpaque(false);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        tools.setOpaque(false);
        tools.add(add);
        tools.add(rename);
        tools.add(delete);
        int row = 0;
        form.add(Comic.formLabel("Webseite"), labelAt(row));
        form.add(websites, fieldAt(row, 1));
        form.add(tools, new GridBagConstraints(2, row, 1, 1, 0, 0, GridBagConstraints.EAST,
                GridBagConstraints.NONE, new Insets(GAP, GAP, GAP, 0), 0, 0));
        row++;
        form.add(roles, new GridBagConstraints(0, row, 3, 1, 1, 0, GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL, new Insets(SECTION_GAP, 0, SECTION_GAP, 0), 0, 0));
        row++;
        form.add(Comic.formLabel("Anmeldung"), labelAt(row));
        form.add(kind, fieldAt(row, 2));
        row++;
        wayRow.setOpaque(false);
        form.add(wayLabel, labelAt(row));
        form.add(wayRow, fieldAt(row, 2));
        row++;
        form.add(advanced, new GridBagConstraints(0, row, 3, 1, 0, 0, GridBagConstraints.WEST,
                GridBagConstraints.NONE, new Insets(GAP, 0, GAP, 0), 0, 0));
        row++;
        row = line(row, "Feld Benutzername", userField, "Playwright-Selektor; Vorgabe " + LoginFields.DEFAULT_USERNAME);
        row = line(row, "Feld Passwort", passwordField, "Playwright-Selektor; Vorgabe " + LoginFields.DEFAULT_PASSWORD);
        row = line(row, "Feld Einmalcode", otpField, "Playwright-Selektor; leer = das Formular fragt keinen Code; "
                + "Vorgabe " + LoginFields.DEFAULT_OTP);
        row = line(row, "Knopf Anmelden", submitField, "Playwright-Selektor; Vorgabe " + LoginFields.DEFAULT_SUBMIT);
        row = line(row, "Pfade der Anmeldeseite", prefixes, "Pfade, mit Leerzeichen getrennt; der Rechner kommt aus "
                + "dem URL-Feld des KeePass-Eintrags; Vorgabe " + String.join(" ", LoginDetection.DEFAULT_PATH_PREFIXES));
        otherServer.setToolTipText("Für einen zentralen Anmeldeserver: Die Anmeldeseite zählt auf einem anderen Rechner "
                + "nur, wenn die Weiterleitung bei der Anwendung begann; keine Adresse wird gespeichert");
        form.add(otherServer, fieldAt(row, 2));
        advancedContent.add(otherServer);
        row++;
        row = line(row, "Statuscodes der Weiterleitung", statusCodes, "Mit Leerzeichen getrennt; Vorgabe "
                + LoginDetection.DEFAULTS.statusText());
        JPanel boxes = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        boxes.setOpaque(false);
        boxes.add(chatMayLogin);
        boxes.add(recordingsToAi);
        form.add(boxes, fieldAt(row, 2));
        advancedContent.add(boxes);
        row++;
        JLabel changeHeading = Comic.formLabel("Passwortwechsel");
        changeHeading.setFont(changeHeading.getFont().deriveFont(Font.BOLD));
        form.add(changeHeading, new GridBagConstraints(0, row, 3, 1, 0, 0, GridBagConstraints.WEST,
                GridBagConstraints.NONE, new Insets(SECTION_GAP, 0, GAP, 0), 0, 0));
        advancedContent.add(changeHeading);
        row++;
        row = line(row, PasswordChange.PATH_LABEL, changePath, "Pfad der Seite, auf der die Webseite das Passwort ändert; "
                + "der Rechner kommt aus dem URL-Feld des KeePass-Eintrags; leer = kein Passwortwechsel");
        row = line(row, PasswordChange.CURRENT_FIELD_LABEL, currentField, "Playwright-Selektor; leer = die Seite fragt das "
                + "aktuelle Passwort nicht");
        row = line(row, PasswordChange.NEW_FIELD_LABEL, newField, "Playwright-Selektor");
        row = line(row, PasswordChange.REPEAT_FIELD_LABEL, repeatField, "Playwright-Selektor des Felds, das das neue Passwort "
                + "wiederholt");
        row = line(row, PasswordChange.SUBMIT_LABEL, changeSubmit, "Playwright-Selektor");
        row = line(row, "Länge", inline(length, null), "Genau so viele Zeichen; Vorgabe "
                + PasswordRules.DEFAULT_LENGTH);
        row = line(row, "Erlaubte Zeichen", allowed, "Aus diesen Zeichen besteht ein Passwort; Vorgabe aus WD4J");
        row = rule(row, inline(noMonthYear, null));
        row = rule(row, inline(limitUserChars, maxUserChars, "Zeichen aus dem Benutzernamen"));
        row = rule(row, inline(limitDigitRun, maxDigitRun, "Ziffern"));
        row = rule(row, inline(differFromOld, differFrom, "kein Zeichen an derselben Stelle wie im alten Passwort"));
        JLabel delayFirst = Comic.text("Ja erst nach");
        row = rule(row, inline(delayFirst, confirmDelay, "Sekunden"));
        row = line(row, "Versuche für einen Vorschlag", inline(attempts, null), "So oft würfelt der Vorschlag höchstens, "
                + "bis ein Passwort alle Regeln erfüllt; Vorgabe " + PasswordRules.DEFAULT_ATTEMPTS);
        // Die Beschriftungsspalte ist immer so breit wie ihre längste Beschriftung, auch mit zugeklapptem
        // „Erweitert“: Die Felder springen beim Aufklappen nicht.
        int widest = 0;
        for (Component part : form.getComponents()) {
            if (part instanceof JLabel label && form.getLayout() instanceof GridBagLayout grid
                    && grid.getConstraints(label).gridx == 0 && grid.getConstraints(label).gridwidth == 1) {
                widest = Math.max(widest, label.getPreferredSize().width);
            }
        }
        form.add(javax.swing.Box.createHorizontalStrut(widest), new GridBagConstraints(0, row, 1, 1, 0, 0,
                GridBagConstraints.WEST, GridBagConstraints.NONE, new Insets(0, 0, 0, LABEL_GAP), 0, 0));
        boolean open = AppState.shared().getBoolean(ADVANCED_KEY, false);
        Comic.disclose(advanced, open);
        advancedContent.forEach(part -> part.setVisible(open));
        advanced.addActionListener(event -> {
            boolean now = !Comic.disclosed(advanced);
            Comic.disclose(advanced, now);
            advancedContent.forEach(part -> part.setVisible(now));
            AppState.shared().put(ADVANCED_KEY, now);
            revalidate();
        });
        add(form, BorderLayout.NORTH);
        fill(List.of(), null, List.of(), null);
    }

    private static GridBagConstraints labelAt(int row) {
        return new GridBagConstraints(0, row, 1, 1, 0, 0, GridBagConstraints.WEST, GridBagConstraints.NONE,
                new Insets(GAP, 0, GAP, LABEL_GAP), 0, 0);
    }

    private static GridBagConstraints fieldAt(int row, int columns) {
        return new GridBagConstraints(1, row, columns, 1, 1, 0, GridBagConstraints.WEST,
                GridBagConstraints.HORIZONTAL, new Insets(GAP, 0, GAP, 0), 0, 0);
    }

    private int line(int row, String label, JComponent field, String tip) {
        JLabel caption = Comic.formLabel(label);
        caption.setToolTipText(tip);
        field.setToolTipText(tip);
        field.getAccessibleContext().setAccessibleName(label);
        form.add(caption, labelAt(row));
        form.add(field, fieldAt(row, 2));
        advancedContent.add(caption);
        advancedContent.add(field);
        return row + 1;
    }

    /** Eine Regelzeile im Feldbereich (Häkchen mit Zahl in der Zeile, UX 30.11.2026). */
    private int rule(int row, JComponent content) {
        form.add(content, fieldAt(row, 2));
        advancedContent.add(content);
        return row + 1;
    }

    /** {@code first}, dahinter {@code number} und {@code after} in einer Zeile. */
    private static JPanel inline(JComponent first, JSpinner number, String after) {
        JPanel line = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        line.setOpaque(false);
        line.add(first);
        if (number != null) {
            line.add(number);
        }
        if (after != null) {
            line.add(Comic.text(after));
        }
        return line;
    }

    private static JPanel inline(JComponent only, String after) {
        return inline(only, null, after);
    }

    /** Ein Zahlenfeld ab {@code minimum}, ohne Obergrenze. */
    private static JSpinner number(int value, int minimum) {
        JSpinner spinner = new JSpinner(new SpinnerNumberModel(value, minimum, Integer.MAX_VALUE, 1));
        // wie die übrigen Zahlenfelder der App (LengthField), ohne Tausenderpunkt
        spinner.setEditor(new JSpinner.NumberEditor(spinner, NUMBER_PATTERN));
        spinner.setFont(Comic.regular(NUMBER_FONT_SIZE));
        if (spinner.getEditor() instanceof JSpinner.DefaultEditor editor) {
            Comic.style(editor.getTextField());
            editor.getTextField().setColumns(NUMBER_COLUMNS);
            editor.getTextField().setBorder(javax.swing.BorderFactory.createEmptyBorder(2, 6, 2, 4));
        }
        spinner.setBorder(Comic.fieldBorder());
        return spinner;
    }

    /** Der Knopf „Passwort ändern“ der gewählten Rolle (Auftrag 3b). */
    public IconButton changePasswordButton() {
        return roles.changePassword();
    }

    /**
     * Zeigt {@code current} aus {@code all}; {@code choices} sind die aufgenommenen Testfälle, die Adapter sein
     * können; {@code host} null = nur lesen.
     */
    public void show(List<Website> all, Website current, List<Recorded> choices, Host host) {
        this.host = null;
        fill(all, current, choices, host);
        this.host = host;
    }

    /** Die KeePass-Einträge als Auswahl in der Rollen-Tabelle. */
    public void entries(List<String> titles) {
        roles.entries(titles);
    }

    public Website shown() {
        return shown;
    }

    public RolesEditor roles() {
        return roles;
    }

    public JComboBox<Object> websites() {
        return websites;
    }

    public JComboBox<LoginAdapter.Kind> kind() {
        return kind;
    }

    public JComboBox<Recorded> recorded() {
        return recorded;
    }

    public JPanel wayRow() {
        return wayRow;
    }

    public JTextField statusCodes() {
        return statusCodes;
    }

    private void fill(List<Website> all, Website current, List<Recorded> choices, Host next) {
        filling = true;
        try {
            shown = current;
            websites.removeAllItems();
            websites.addItem(NO_WEBSITE);
            all.forEach(websites::addItem);
            websites.setSelectedItem(current == null ? NO_WEBSITE : current);
            recorded.removeAllItems();
            choices.forEach(recorded::addItem);
            boolean editable = current != null && next != null;
            rename.setEnabled(editable);
            delete.setEnabled(editable);
            kind.setEnabled(editable);
            recorded.setEnabled(editable);
            java.setEnabled(editable);
            for (JComponent field : List.of(userField, passwordField, otpField, submitField, prefixes, statusCodes,
                    otherServer, chatMayLogin, recordingsToAi, changePath, currentField, newField, repeatField,
                    changeSubmit, length, allowed, noMonthYear, limitUserChars, maxUserChars, limitDigitRun,
                    maxDigitRun, differFromOld, differFrom, confirmDelay, attempts)) {
                field.setEnabled(editable);
            }
            setPasswordChange(current == null ? PasswordChange.NONE : current.passwordChange());
            if (current == null) {
                roles.show(List.of(), null, next == null ? null
                        : (list, standard, renamed) -> next.rolesWithoutWebsite(list, standard));
                kind.setSelectedItem(LoginAdapter.Kind.NONE);
                setFields(LoginFields.DEFAULTS, LoginDetection.DEFAULTS, false, false);
            } else {
                roles.show(current.roles(), current.defaultRole(), next == null ? null
                        : (list, standard, renamed) -> changed(shown.withRoles(list, standard), renamed));
                kind.setSelectedItem(current.adapter().kind());
                for (Recorded choice : choices) {
                    if (Objects.equals(choice.reference(), current.adapter().recordedCase())
                            && Objects.equals(choice.directory(), current.adapter().recordedIn())) {
                        recorded.setSelectedItem(choice);
                    }
                }
                setFields(current.adapter().fields(), current.detection(), current.chatMayLogin(),
                        current.recordingsToAi());
            }
            showWay();
        } finally {
            filling = false;
        }
    }

    private void setFields(LoginFields fields, LoginDetection detection, boolean chat, boolean ai) {
        userField.setText(fields.username());
        passwordField.setText(fields.password());
        otpField.setText(fields.otp());
        submitField.setText(fields.submit());
        prefixes.setText(String.join(" ", detection.pathPrefixes()));
        statusCodes.setText(detection.statusText());
        otherServer.setSelected(detection.otherServer());
        chatMayLogin.setSelected(chat);
        recordingsToAi.setSelected(ai);
    }

    /** Unter dem Adapter nur das Entscheidungsfeld des gewählten Wegs; bei „Keiner“ und „Über Felder“ nichts. */
    private void showWay() {
        wayRow.removeAll();
        LoginAdapter.Kind chosen = shown == null ? LoginAdapter.Kind.NONE : shown.adapter().kind();
        if (chosen == LoginAdapter.Kind.RECORDED) {
            wayLabel.setText("Testfall");
            wayRow.add(recorded, BorderLayout.CENTER);
        } else if (chosen == LoginAdapter.Kind.JAVA) {
            wayLabel.setText("Java");
            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            left.setOpaque(false);
            left.add(java);
            wayRow.add(left, BorderLayout.WEST);
        }
        wayRow.setVisible(wayRow.getComponentCount() > 0);
        wayLabel.setVisible(wayRow.isVisible());
        revalidate();
        repaint();
    }

    private void setPasswordChange(PasswordChange change) {
        changePath.setText(change.path());
        currentField.setText(change.currentField());
        newField.setText(change.newField());
        repeatField.setText(change.repeatField());
        changeSubmit.setText(change.submit());
        PasswordRules rules = change.rules();
        length.setValue(rules.length());
        allowed.setText(rules.allowed());
        noMonthYear.setSelected(rules.noMonthYear());
        limitUserChars.setSelected(rules.limitUserChars());
        maxUserChars.setValue(rules.maxUserChars());
        limitDigitRun.setSelected(rules.limitDigitRun());
        maxDigitRun.setValue(rules.maxDigitRun());
        differFromOld.setSelected(rules.differFromOld());
        differFrom.setValue(rules.differFrom() + 1);
        confirmDelay.setValue(change.confirmDelaySeconds());
        attempts.setValue(rules.attempts());
    }

    private void passwordChangeEdited() {
        if (filling || shown == null || host == null) {
            return;
        }
        PasswordRules rules = new PasswordRules(value(length), allowed.getText(), noMonthYear.isSelected(),
                limitUserChars.isSelected(), value(maxUserChars), limitDigitRun.isSelected(), value(maxDigitRun),
                differFromOld.isSelected(), value(differFrom) - 1, value(attempts));
        PasswordChange next = new PasswordChange(changePath.getText(), currentField.getText(), newField.getText(),
                repeatField.getText(), changeSubmit.getText(), rules, value(confirmDelay));
        if (!next.equals(shown.passwordChange())) {
            changed(shown.withPasswordChange(next));
        }
    }

    private static int value(JSpinner spinner) {
        return ((Number) spinner.getValue()).intValue();
    }

    private void fieldsEdited() {
        if (filling || shown == null || host == null) {
            return;
        }
        LoginDetection detection;
        try {
            detection = new LoginDetection(LoginDetection.pathPrefixes(prefixes.getText()),
                    LoginDetection.statusCodes(statusCodes.getText()), otherServer.isSelected());
        } catch (IllegalArgumentException invalid) {
            host.problem(invalid.getMessage());
            statusCodes.setText(shown.detection().statusText());
            return;
        }
        Website next = shown.withAdapter(shown.adapter().withFields(new LoginFields(userField.getText(),
                passwordField.getText(), otpField.getText(), submitField.getText()))).withDetection(detection);
        if (!next.equals(shown)) {
            changed(next);
        }
    }

    private void changed(Website next) {
        changed(next, Map.of());
    }

    private void changed(Website next, Map<String, String> renamed) {
        shown = next;
        showWay();
        if (host != null) {
            host.changed(next, renamed);
        }
    }

    /** „Java bearbeiten“: spitze Klammern mit Schrägstrich. */
    private static Icon codeIcon() {
        return new StrokeIcon() {
            @Override
            protected void paint(Graphics2D g2) {
                g2.drawPolyline(new int[] {5, 1, 5}, new int[] {3, 8, 13}, 3);
                g2.drawPolyline(new int[] {11, 15, 11}, new int[] {3, 8, 13}, 3);
                g2.drawLine(9, 2, 7, 14);
            }
        };
    }
}
