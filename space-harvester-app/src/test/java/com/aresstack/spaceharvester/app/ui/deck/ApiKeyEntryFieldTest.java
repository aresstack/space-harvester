package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.deck.access.ServerAccount;
import com.aresstack.spaceharvester.deck.access.ServerAccounts;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Die Zeile „KeePass-Eintrag“ des Anmeldeverfahrens „API-Schlüssel“: gemerkt wird der Titel, nie der Schlüssel. */
class ApiKeyEntryFieldTest {

    private static final List<ServerAccount> FOUND = List.of(
            new ServerAccount("Großrechner", "tn3270://grossrechner.example.test:23", "ada"),
            new ServerAccount("Superset API", "https://superset.example.test", "ada"));

    private String before;

    @BeforeEach
    void keep() {
        before = AppState.shared().get(KeePassApiKeys.ENTRY_KEY);
        AppState.shared().put(KeePassApiKeys.ENTRY_KEY, (String) null);
    }

    @AfterEach
    void restore() {
        AppState.shared().put(KeePassApiKeys.ENTRY_KEY, before);
    }

    @Test
    void itIsTheRowOfTheApiKeyLogin() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);

            assertThat(field.login()).isEqualTo("api-key");
            assertThat(field.label()).isEqualTo("KeePass-Eintrag");
            assertThat(field.field().isAncestorOf(field.entry)).isTrue();
            assertThat(field.hintText()).isEqualTo(ApiKeyEntryField.HINT);
        });
    }

    @Test
    void withoutAnEntryConnectingIsBlockedWithAReason() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);

            assertThat(field.accept()).contains(ApiKeyEntryField.MISSING);
            assertThat(KeePassApiKeys.savedEntry()).isEmpty();
        });
    }

    @Test
    void theChosenEntryIsRememberedAndOfferedAgain() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);
            field.entries(FOUND);
            field.entry.setSelectedItem("Superset API");

            assertThat(field.accept()).isEmpty();

            assertThat(KeePassApiKeys.savedEntry()).isEqualTo("Superset API");
            assertThat(new ApiKeyEntryField(ServerAccounts.NONE).entryTitle()).isEqualTo("Superset API");
        });
    }

    @Test
    void aTypedTitleCountsLikeAChosenOne() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);
            field.entry.getEditor().setItem("  Von Hand  ");

            assertThat(field.accept()).isEmpty();

            assertThat(KeePassApiKeys.savedEntry()).isEqualTo("Von Hand");
        });
    }

    @Test
    void loadingTheEntriesKeepsTheChoiceEvenIfKeePassDoesNotListIt() throws Exception {
        AppState.shared().put(KeePassApiKeys.ENTRY_KEY, "Umbenannt");
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);

            field.entries(FOUND);

            assertThat(field.entryTitle()).isEqualTo("Umbenannt");
            assertThat(field.entry.getItemCount()).isEqualTo(FOUND.size() + 1);
        });
    }

    @Test
    void anUnreadableKeePassIsNamedUnderTheField() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);

            field.unreadable(new IllegalStateException(KeePassServerAccounts.NOT_PAIRED));

            assertThat(field.hintText()).isEqualTo(KeePassServerAccounts.NOT_PAIRED);
        });
    }

    @Test
    void aRejectedEntryIsNotTriedAgainUntilItsReasonWasShownOnce() throws Exception {
        String entry = "ApiKeyEntryFieldTest-" + System.nanoTime();
        try {
            DeckLogin.guard().failed(entry, "Der Server lehnt das Token ab (HTTP 401)");
            SwingUtilities.invokeAndWait(() -> {
                ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);
                field.entry.getEditor().setItem(entry);

                // Verbinden ohne Formular (Wechsel in den Bereich): kein Versuch, der Grund erscheint.
                assertThat(field.accept()).hasValueSatisfying(reason -> assertThat(reason).contains("HTTP 401"));
                assertThat(field.hintText()).contains("HTTP 401");
                // Der Mensch hat den Grund gelesen und drückt „Verbinden“: Er darf es versuchen.
                assertThat(field.accept()).isEmpty();

                // Eine neue Ablehnung wird wieder erst gezeigt.
                DeckLogin.guard().failed(entry, "Der Server lehnt das Token ab (HTTP 401), zweiter Versuch");
                assertThat(field.accept()).hasValueSatisfying(reason -> assertThat(reason).contains("zweiter"));
                assertThat(field.accept()).isEmpty();
            });
        } finally {
            DeckLogin.guard().succeeded(entry);
        }
    }

    @Test
    void aRejectedEntryShowsWhyUnderTheField() throws Exception {
        String entry = "ApiKeyEntryFieldTest-" + System.nanoTime();
        try {
            DeckLogin.guard().failed(entry, "Der Server lehnt das Token ab (HTTP 401)");
            SwingUtilities.invokeAndWait(() -> {
                ApiKeyEntryField field = new ApiKeyEntryField(ServerAccounts.NONE);
                field.entries(List.of(new ServerAccount(entry, "https://superset.example.test", "")));

                field.entry.setSelectedItem(entry);

                assertThat(field.hintText()).contains("HTTP 401");
            });
        } finally {
            DeckLogin.guard().succeeded(entry);
        }
    }
}
