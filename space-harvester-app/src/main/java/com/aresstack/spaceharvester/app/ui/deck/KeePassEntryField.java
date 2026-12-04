package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Background;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import com.aresstack.spaceharvester.deck.access.LoginGuard;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import java.util.List;
import java.util.Optional;
import javax.swing.BoxLayout;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Eine Zeile „KeePass-Eintrag“ im Verbindungsformular des SQL Lab, für ein Anmeldeverfahren, das seinen Zugang aus
 * KeePass liest. Wie in den anderen Formularen des Command Deck ist nur der Eintrag zu wählen; gemerkt wird sein
 * Titel, nie ein Kennwort. Gelesen wird der Zugang erst beim Verbinden, von der Quelle des Verfahrens.
 */
public class KeePassEntryField implements SqlLabLoginField {

    static final String LABEL = "KeePass-Eintrag";
    private static final String READING = "Lese KeePass …";

    final JComboBox<String> entry = Comic.combo();
    private final WrappedText hint;
    private final JPanel field = new JPanel();
    private final ServerAccounts accounts;
    private final String login;
    private final String stateKey;
    private final String explanation;
    private final String missing;
    /** Die Ablehnung, deren Grund im Formular schon zu lesen war; nur sie darf „Verbinden“ übergehen. */
    private LoginGuard.Failure shownFailure;

    /**
     * @param login       Kennung des Anmeldeverfahrens
     * @param stateKey    unter diesem Schlüssel merkt sich die Zeile den Titel des gewählten Eintrags
     * @param explanation was im Eintrag stehen muss; steht unter dem Feld
     * @param missing     die Meldung, wenn kein Eintrag gewählt ist
     * @param what        wofür der Eintrag ist, für Bildschirmleser (etwa „mit dem API-Schlüssel“)
     */
    protected KeePassEntryField(ServerAccounts accounts, String login, String stateKey, String explanation,
                                String missing, String what) {
        this.accounts = accounts;
        this.login = login;
        this.stateKey = stateKey;
        this.explanation = explanation;
        this.missing = missing;
        this.hint = Comic.hint(explanation);
        entry.setEditable(true);
        field.setOpaque(false);
        field.setLayout(new BoxLayout(field, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[] {entry, hint}) {
            part.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            field.add(part);
        }
        entry.addActionListener(e -> describeChoice());
        entry.getAccessibleContext().setAccessibleName(LABEL + " " + what);
        choose(saved());
    }

    @Override
    public final String login() {
        return login;
    }

    @Override
    public final String label() {
        return LABEL;
    }

    @Override
    public final JComponent field() {
        return field;
    }

    /** Die Zeile erscheint: die Einträge aus KeePass lesen, im Hintergrund. */
    @Override
    public final void shown() {
        hint.setText(READING);
        Background.run(accounts::accounts, this::entries, this::unreadable);
    }

    /**
     * Vor dem Verbinden: die Auswahl merken. Ohne Eintrag wird nicht verbunden. Wurde die Anmeldung mit dem Eintrag
     * zuletzt abgelehnt, wird einmal nicht verbunden, sondern der Grund gezeigt: So versucht das Verbinden
     * ohne Formular (Wechsel in den Bereich) es nicht von selbst wieder. Wer den Grund gesehen hat und „Verbinden“
     * drückt, hat die Daten geprüft und darf es versuchen ({@link LoginGuard}).
     */
    @Override
    public final Optional<String> accept() {
        String title = entryTitle();
        if (title.isEmpty()) {
            return Optional.of(missing);
        }
        AppState.shared().put(stateKey, title);
        Optional<LoginGuard.Failure> failure = DeckLogin.guard().failure(title);
        if (failure.isPresent() && !failure.get().equals(shownFailure)) {
            shownFailure = failure.get();
            String notice = DeckLogin.notice(title);
            hint.setText(notice);
            return Optional.of(notice);
        }
        return Optional.empty();
    }

    /** Der gemerkte Titel; leer, wenn noch kein Eintrag gewählt wurde. */
    private String saved() {
        String saved = AppState.shared().get(stateKey);
        return saved == null ? "" : saved.strip();
    }

    final String entryTitle() {
        Object typed = entry.getEditor().getItem();
        return typed == null ? "" : typed.toString().strip();
    }

    final String hintText() {
        return hint.getText();
    }

    /** Legt die Titel der Einträge in die Auswahl; die bisherige Wahl bleibt, auch wenn KeePass sie nicht nennt. */
    final void entries(List<ServerAccount> found) {
        String keep = entryTitle();
        entry.removeAllItems();
        found.stream().map(ServerAccount::entry).forEach(entry::addItem);
        choose(keep);
        describeChoice();
    }

    final void unreadable(Throwable error) {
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
        hint.setText(notice.isEmpty() ? explanation : notice);
        if (!notice.isEmpty() && field.isShowing()) {
            // Der Grund steht sichtbar unter dem Feld: „Verbinden“ ist dann schon die geprüfte Entscheidung.
            shownFailure = DeckLogin.guard().failure(title).orElse(null);
        }
    }
}
