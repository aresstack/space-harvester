package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import java.util.List;
import java.util.Optional;
import javax.swing.BoxLayout;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * Die Zeile des Anmeldeverfahrens „API-Schlüssel“ im Verbindungsformular des SQL Lab: der KeePass-Eintrag, in dessen
 * Kennwortfeld der persönliche API-Schlüssel steht. Wie in den anderen Formularen des Command Deck ist nur der
 * Eintrag zu wählen; gemerkt wird sein Titel, nie der Schlüssel. Gelesen wird der Schlüssel erst beim Verbinden, von
 * {@link KeePassApiKeys}.
 */
public final class ApiKeyEntryField implements SqlLabLoginField {

    /** Kennung des Anmeldeverfahrens; unter ihr merkt sich das Formular die Auswahl. */
    public static final String LOGIN = "api-key";
    /** Name des Verfahrens in der Auswahl. */
    public static final String LOGIN_LABEL = "API-Schlüssel";
    static final String LABEL = "KeePass-Eintrag";
    static final String HINT = "Kennwortfeld: der API-Schlüssel. URL-Feld: die Adresse des Superset-Servers.";
    static final String MISSING = "KeePass-Eintrag mit dem API-Schlüssel fehlt";
    private static final String READING = "Lese KeePass …";

    final JComboBox<String> entry = Comic.combo();
    private final JLabel hint = Comic.muted(HINT);
    private final JPanel field = new JPanel();
    private final ServerAccounts accounts;
    /** Die Ablehnung, deren Grund im Formular schon zu lesen war; nur sie darf „Verbinden“ übergehen. */
    private LoginGuard.Failure shownFailure;

    public ApiKeyEntryField(ServerAccounts accounts) {
        this.accounts = accounts;
        entry.setEditable(true);
        field.setOpaque(false);
        field.setLayout(new BoxLayout(field, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[] {entry, hint}) {
            part.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            field.add(part);
        }
        entry.addActionListener(e -> describeChoice());
        entry.getAccessibleContext().setAccessibleName(LABEL + " mit dem API-Schlüssel");
        choose(KeePassApiKeys.savedEntry());
    }

    @Override
    public String login() {
        return LOGIN;
    }

    @Override
    public String label() {
        return LABEL;
    }

    @Override
    public JComponent field() {
        return field;
    }

    /** Die Zeile erscheint: die Einträge aus KeePass lesen, im Hintergrund. */
    @Override
    public void shown() {
        hint.setText(READING);
        Background.run(accounts::accounts, this::entries, this::unreadable);
    }

    /**
     * Vor dem Verbinden: die Auswahl merken. Ohne Eintrag wird nicht verbunden. Hat der Server den Schlüssel des
     * Eintrags zuletzt abgelehnt, wird einmal nicht verbunden, sondern der Grund gezeigt: So versucht das Verbinden
     * ohne Formular (Wechsel in den Bereich) es nicht von selbst wieder. Wer den Grund gesehen hat und „Verbinden“
     * drückt, hat die Daten geprüft und darf es versuchen ({@link LoginGuard}).
     */
    @Override
    public Optional<String> accept() {
        String title = entryTitle();
        if (title.isEmpty()) {
            return Optional.of(MISSING);
        }
        AppState.shared().put(KeePassApiKeys.ENTRY_KEY, title);
        Optional<LoginGuard.Failure> failure = DeckLogin.guard().failure(title);
        if (failure.isPresent() && !failure.get().equals(shownFailure)) {
            shownFailure = failure.get();
            String notice = DeckLogin.notice(title);
            hint.setText(notice);
            return Optional.of(notice);
        }
        return Optional.empty();
    }

    String entryTitle() {
        Object typed = entry.getEditor().getItem();
        return typed == null ? "" : typed.toString().strip();
    }

    String hintText() {
        return hint.getText();
    }

    /** Legt die Titel der Einträge in die Auswahl; die bisherige Wahl bleibt, auch wenn KeePass sie nicht nennt. */
    void entries(List<ServerAccount> found) {
        String keep = entryTitle();
        entry.removeAllItems();
        found.stream().map(ServerAccount::entry).forEach(entry::addItem);
        choose(keep);
        describeChoice();
    }

    void unreadable(Throwable error) {
        hint.setText(error.getMessage() == null || error.getMessage().isBlank()
                ? "KeePass: " + error.getClass().getSimpleName() : error.getMessage());
    }

    private void choose(String title) {
        if (title.isEmpty()) {
            entry.setSelectedItem(null);
            return;
        }
        boolean listed = false;
        for (int index = 0; index < entry.getItemCount(); index++) {
            listed |= title.equals(entry.getItemAt(index));
        }
        if (!listed) {
            entry.addItem(title);
        }
        entry.setSelectedItem(title);
    }

    /** Unter dem Feld steht, was im Eintrag stehen muss, oder warum seine letzte Anmeldung abgelehnt wurde. */
    private void describeChoice() {
        String title = entryTitle();
        String notice = DeckLogin.notice(title);
        hint.setText(notice.isEmpty() ? HINT : notice);
        if (!notice.isEmpty() && field.isShowing()) {
            // Der Grund steht sichtbar unter dem Feld: „Verbinden“ ist dann schon die geprüfte Entscheidung.
            shownFailure = DeckLogin.guard().failure(title).orElse(null);
        }
    }
}
