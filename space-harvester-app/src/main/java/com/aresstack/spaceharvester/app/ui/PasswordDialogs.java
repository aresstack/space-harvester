package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.ui.controls.PasswordReveal;
import com.aresstack.spaceharvester.app.ui.deck.editor.EditorIcons;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.PasswordRules;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Die Dialoge des Passwortwechsels einer Rolle (Proving Ground, Auftrag 3b), im Ablauf von WD4J ({@code LoginTool}):
 * neues Passwort mit Vorschlag, Rückfrage mit verzögertem Ja, und der Dialog, der ein nicht gespeichertes Passwort
 * hält, bis man ausdrücklich schließt. Wortlaut vom UX-Manager (30.11.2026). Kein Passwort steht in einer Meldung.
 */
public final class PasswordDialogs {

    public static final String NEW_TITLE = "Passwort ändern";
    public static final String NEW_PASSWORD = "Neues Passwort";
    public static final String REPEAT = "Wiederholung";
    public static final String SUGGEST = "Neuer Vorschlag";
    public static final String CHANGE = "Ändern";
    public static final String CANCEL = "Abbrechen";
    public static final String REPEAT_MISMATCH = "Die Wiederholung stimmt nicht überein.";
    public static final String ACCEPTED_TITLE = "Passwort angenommen?";
    public static final String ACCEPTED_QUESTION = "Hat die Webseite das neue Passwort angenommen? Erst bei Ja wird es "
            + "in KeePass gespeichert.";
    public static final String KEEP_TITLE = "Neues Passwort";
    public static final String NOT_SAVED = "Nicht in KeePass gespeichert: ";
    public static final String KEPT = "Das neue Passwort bleibt hier, bis du schließt.";
    public static final String NOT_SAVED_AFTER_NO = "Nicht in KeePass gespeichert, weil du Nein gewählt hast.";
    public static final String RETRY = "Erneut speichern";
    public static final String SAVE_ANYWAY = "Doch in KeePass speichern";
    public static final String CLOSE = "Schließen";
    public static final String COPY_TIP = "Kopieren";
    public static final String CLOSE_QUESTION = "Das neue Passwort ist dann weg. Trotzdem schließen?";
    /** Ein Takt der Uhr, die Ja nach der Wartezeit freigibt. */
    private static final int MILLIS_PER_SECOND = 1000;

    private PasswordDialogs() {
    }

    /** Speichert das neue Passwort in KeePass; wirft mit einem Grund ohne geheimen Wert. */
    public interface Saver {
        void save(char[] password) throws Exception;
    }

    /**
     * Fragt das neue Passwort: im Feld der Vorschlag, darunter die Wiederholung; alle verletzten Regeln stehen rot
     * untereinander, „Ändern“ ist aus, solange eine verletzt ist oder die Wiederholung nicht passt (UX 30.11.2026).
     *
     * @return das neue Passwort, oder null = abgebrochen
     */
    public static String askNew(Component parent, PasswordRules rules, String userName, String oldPassword,
                                Supplier<String> suggest) {
        String[] result = {null};
        JDialog dialog = Dialogs.dialog(parent, NEW_TITLE);
        Form form = new Form(rules, userName, oldPassword, suggest);
        form.cancel.addActionListener(e -> dialog.dispose());
        form.change.addActionListener(e -> {
            if (form.problems().isEmpty()) {
                result[0] = new String(form.fresh.getPassword());
                dialog.dispose();
            }
        });
        Dialogs.show(dialog, NEW_TITLE, form.body, form.cancel, form.change);
        return result[0];
    }

    /** Der Inhalt von {@link #askNew} ohne Fenster (im Test bedienbar). */
    static final class Form {
        final JPasswordField fresh = new JPasswordField(24);
        final JPasswordField repeat = new JPasswordField(24);
        final ComposerButton suggestion = Comic.button(SUGGEST, null);
        final ComposerButton change = Comic.primary(CHANGE, null);
        final ComposerButton cancel = Comic.button(CANCEL, null);
        /** Untereinander, jede Zeile so hoch, wie sie umbricht (eine Rasterzeile schnitt lange Regeln ab). */
        final JPanel problemList = new JPanel();
        final JPanel body = new JPanel(new BorderLayout(0, 8));
        private final PasswordRules rules;
        private final String userName;
        private final String oldPassword;

        Form(PasswordRules rules, String userName, String oldPassword, Supplier<String> suggest) {
            this.rules = rules;
            this.userName = userName;
            this.oldPassword = oldPassword;
            for (JPasswordField field : List.of(fresh, repeat)) {
                Comic.style(field);
                PasswordReveal.install(field);
                field.getDocument().addDocumentListener(new DocumentListener() {
                    @Override
                    public void insertUpdate(DocumentEvent event) {
                        check();
                    }

                    @Override
                    public void removeUpdate(DocumentEvent event) {
                        check();
                    }

                    @Override
                    public void changedUpdate(DocumentEvent event) {
                        check();
                    }
                });
            }
            fresh.getAccessibleContext().setAccessibleName(NEW_PASSWORD);
            repeat.getAccessibleContext().setAccessibleName(REPEAT);
            suggestion.addActionListener(e -> {
                String suggested = suggest.get();
                fresh.setText(suggested);
                repeat.setText(suggested);
            });
            problemList.setLayout(new javax.swing.BoxLayout(problemList, javax.swing.BoxLayout.Y_AXIS));
            problemList.setOpaque(false);
            JPanel fields = new JPanel(new GridLayout(0, 1, 0, 4));
            fields.setOpaque(false);
            fields.add(Comic.formLabel(NEW_PASSWORD));
            JPanel freshRow = new JPanel(new BorderLayout(6, 0));
            freshRow.setOpaque(false);
            freshRow.add(fresh, BorderLayout.CENTER);
            freshRow.add(suggestion, BorderLayout.EAST);
            fields.add(freshRow);
            fields.add(Comic.formLabel(REPEAT));
            fields.add(repeat);
            body.setOpaque(false);
            body.add(fields, BorderLayout.NORTH);
            body.add(problemList, BorderLayout.CENTER);
            suggestion.doClick();
            SwingUtilities.invokeLater(fresh::requestFocusInWindow);
        }

        /** Was gegen das Ändern spricht: die verletzten Regeln, dann eine falsche Wiederholung. */
        List<String> problems() {
            char[] typed = fresh.getPassword();
            char[] again = repeat.getPassword();
            try {
                List<String> found = new java.util.ArrayList<>(rules.violations(new String(typed), userName,
                        oldPassword, LocalDate.now()));
                if (!Arrays.equals(typed, again)) {
                    found.add(REPEAT_MISMATCH);
                }
                return found;
            } finally {
                Arrays.fill(typed, '\0');
                Arrays.fill(again, '\0');
            }
        }

        private void check() {
            List<String> found = problems();
            problemList.removeAll();
            // so breit wie die Felder umbrechen, nicht das Fenster auf eine lange Regel verbreitern
            int width = Math.max(body.getWidth(), body.getPreferredSize().width);
            for (String problem : found) {
                javax.swing.JTextArea line = Comic.note(problem);
                line.setForeground(Comic.RED);
                line.setSize(width, Short.MAX_VALUE);
                line.setPreferredSize(new java.awt.Dimension(width, line.getPreferredSize().height));
                line.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
                problemList.add(line);
            }
            change.setEnabled(found.isEmpty());
            body.revalidate();
            body.repaint();
            // das Fenster wächst nach unten mit, damit keine Regel abgeschnitten wird
            java.awt.Window window = SwingUtilities.getWindowAncestor(body);
            if (window != null && window.isShowing()) {
                int height = window.getPreferredSize().height;
                if (height > window.getHeight()) {
                    window.setSize(window.getWidth(), height);
                }
            }
        }
    }

    /**
     * Fragt nach dem Absenden, ob die Webseite das Passwort angenommen hat; „Ja“ wird erst nach {@code delaySeconds}
     * bedienbar (WD4J: „Speichern“ nach drei Sekunden). Escape und ✕ heißen Nein.
     */
    public static boolean askAccepted(Component parent, int delaySeconds) {
        boolean[] result = {false};
        JDialog dialog = Dialogs.dialog(parent, ACCEPTED_TITLE);
        ComposerButton yes = Comic.primary(Dialogs.YES, null);
        ComposerButton no = Comic.button(Dialogs.NO, null);
        yes.addActionListener(e -> {
            result[0] = true;
            dialog.dispose();
        });
        no.addActionListener(e -> dialog.dispose());
        Timer release = delayed(yes, delaySeconds);
        Dialogs.show(dialog, ACCEPTED_TITLE, Comic.note(ACCEPTED_QUESTION), no, yes);
        release.stop();
        return result[0];
    }

    /**
     * Schaltet {@code button} jetzt aus und nach {@code seconds} an; solange zählt er im Text herunter („Ja (3)“,
     * „Ja (2)“ …), damit man sieht, warum er aus ist (UX 30.11.2026). Die zurückgegebene Uhr läuft schon.
     */
    static Timer delayed(ComposerButton button, int seconds) {
        String text = button.getText();
        int[] left = {Math.max(0, seconds)};
        button.setEnabled(left[0] == 0);
        button.setText(left[0] == 0 ? text : counting(text, left[0]));
        Timer tick = new Timer(MILLIS_PER_SECOND, null);
        tick.addActionListener(e -> {
            left[0]--;
            if (left[0] <= 0) {
                tick.stop();
                button.setText(text);
                button.setEnabled(true);
            } else {
                button.setText(counting(text, left[0]));
            }
        });
        if (left[0] > 0) {
            tick.start();
        }
        return tick;
    }

    static String counting(String text, int seconds) {
        return text + " (" + seconds + ")";
    }

    /**
     * Hält ein nicht gespeichertes neues Passwort (UX 30.11.2026): nach einem Schreibfehler mit dem Grund und
     * „Erneut speichern“, nach Nein mit „Doch in KeePass speichern“. Verdeckt, mit Anzeigen und Kopieren; „Schließen“
     * fragt nach. Gespeichert wird im Hintergrund, nie auf dem EDT.
     *
     * @param reason der Grund (Schreibfehler oder Fehler nach der Wahl), oder null nach Nein
     * @param retry  ob KeePass das Schreiben schon versucht hat („Erneut speichern“, sonst „Doch in KeePass speichern“)
     * @return true, wenn das Passwort am Ende in KeePass steht
     */
    public static boolean keep(Component parent, String password, String reason, boolean retry, Saver saver) {
        boolean[] saved = {false};
        JDialog dialog = Dialogs.dialog(parent, KEEP_TITLE);
        Keeper keeper = new Keeper(password, reason, retry, saver, () -> {
            saved[0] = true;
            dialog.dispose();
        });
        // jeder Weg hinaus fragt nach: Schließen, Escape, ✕ und das Schließen des Fensters (Review von #1873)
        Runnable closing = () -> {
            if (Dialogs.confirm(dialog, KEEP_TITLE, CLOSE_QUESTION)) {
                dialog.dispose();
            }
        };
        keeper.close.addActionListener(e -> closing.run());
        dialog.setDefaultCloseOperation(javax.swing.WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent event) {
                closing.run();
            }
        });
        Dialogs.show(dialog, KEEP_TITLE, keeper.body, closing, keeper.close, keeper.save);
        return saved[0];
    }

    /** Der Inhalt von {@link #keep} ohne Fenster (im Test bedienbar). */
    static final class Keeper {
        final JPasswordField shown = new JPasswordField(24);
        final javax.swing.JTextArea reasonLine = Comic.note(" ");
        final ComposerButton copy = Comic.button(COPY_TIP, null);
        final ComposerButton save;
        final ComposerButton close = Comic.button(CLOSE, null);
        final JPanel body = new JPanel(new BorderLayout(0, 8));

        Keeper(String password, String reason, boolean retry, Saver saver, Runnable done) {
            save = Comic.primary(retry ? RETRY : SAVE_ANYWAY, null);
            shown.setText(password);
            shown.setEditable(false);
            Comic.style(shown);
            PasswordReveal.install(shown);
            shown.getAccessibleContext().setAccessibleName(KEEP_TITLE);
            copy.setIcon(EditorIcons.copy());
            copy.setToolTipText(COPY_TIP);
            copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(new String(shown.getPassword())), null));
            if (reason == null) {
                // kein Fehler: normale Schriftfarbe; rot nur der Schreibfehler in KeePass (UX 30.11.2026)
                reasonLine.setText(NOT_SAVED_AFTER_NO);
                reasonLine.setForeground(Comic.TEXT);
            } else {
                reason(NOT_SAVED + reason);
            }
            save.addActionListener(e -> {
                save.setEnabled(false);
                char[] value = shown.getPassword();
                new SwingWorker<String, Void>() {
                    @Override
                    protected String doInBackground() {
                        try {
                            saver.save(value);
                            return null;
                        } catch (Exception failed) {
                            String why = failed.getMessage() == null ? failed.getClass().getSimpleName()
                                    : failed.getMessage();
                            return why.replace(new String(value), PasswordChange.HIDDEN);
                        } finally {
                            Arrays.fill(value, '\0');
                        }
                    }

                    @Override
                    protected void done() {
                        save.setEnabled(true);
                        String why;
                        try {
                            why = get();
                        } catch (Exception interrupted) {
                            why = interrupted.getMessage();
                        }
                        if (why == null) {
                            done.run();
                        } else {
                            save.setText(RETRY);
                            reason(NOT_SAVED + why);
                        }
                    }
                }.execute();
            });
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.setOpaque(false);
            row.add(shown, BorderLayout.CENTER);
            row.add(copy, BorderLayout.EAST);
            JPanel text = new JPanel(new GridLayout(0, 1, 0, 4));
            text.setOpaque(false);
            text.add(reasonLine);
            text.add(Comic.note(KEPT));
            body.setOpaque(false);
            body.add(text, BorderLayout.NORTH);
            body.add(row, BorderLayout.CENTER);
        }

        private void reason(String text) {
            reasonLine.setText(text);
            reasonLine.setForeground(Comic.RED);
        }
    }
}
