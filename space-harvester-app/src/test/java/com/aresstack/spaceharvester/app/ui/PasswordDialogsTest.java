package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.provingground.site.PasswordRules;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The dialogs of the password change (Auftrag 3b, UX 30.11.2026), without windows; all data invented. */
class PasswordDialogsTest {

    private static final String USER = "obstladen";
    private static final String OLD = "Apfel.Kern";
    private static final long WAIT_SECONDS = 10;

    @Test
    void theSuggestionStandsInBothFieldsAndMeetsTheRules() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PasswordDialogs.Form form = new PasswordDialogs.Form(PasswordRules.DEFAULTS, USER, OLD,
                    () -> PasswordRules.DEFAULTS.suggest(USER, OLD, LocalDate.now(), new java.util.Random(5)));
            String suggested = new String(form.fresh.getPassword());
            assertThat(new String(form.repeat.getPassword())).isEqualTo(suggested);
            assertThat(form.problems()).isEmpty();
            assertThat(form.change.isEnabled()).isTrue();
            assertThat(form.problemList.getComponentCount()).isZero();
        });
    }

    @Test
    void everyBrokenRuleIsListedAndChangeIsOffUntilAllAreMet() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PasswordDialogs.Form form = new PasswordDialogs.Form(PasswordRules.DEFAULTS, USER, OLD, () -> "Qx7#Wv9+");
            assertThat(form.change.isEnabled()).isTrue();
            form.fresh.setText("olse a11234");
            form.repeat.setText("olse a11234");
            assertThat(form.problems()).hasSize(6).doesNotContain(PasswordDialogs.REPEAT_MISMATCH);
            assertThat(form.problemList.getComponentCount()).isEqualTo(6);
            assertThat(form.change.isEnabled()).isFalse();

            form.fresh.setText("Qx7#Wv9+");
            assertThat(form.problems()).containsExactly(PasswordDialogs.REPEAT_MISMATCH);
            assertThat(form.change.isEnabled()).isFalse();
            form.repeat.setText("Qx7#Wv9+");
            assertThat(form.change.isEnabled()).isTrue();

            form.suggestion.doClick();
            assertThat(form.problems()).isEmpty();
        });
    }

    @Test
    void yesWaitsTheSecondsOfTheSettings() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            com.aresstack.enterpriseai.ui.comic.control.ComposerButton yes = Comic.primary(Dialogs.YES, null);
            Timer release = PasswordDialogs.delayed(yes, 2);
            assertThat(yes.isEnabled()).isFalse();
            assertThat(yes.getText()).isEqualTo(Dialogs.YES + " (2)");
            assertThat(release.isRunning()).isTrue();
            // eine Sekunde: zählt herunter
            release.getActionListeners()[0].actionPerformed(null);
            assertThat(yes.getText()).isEqualTo(Dialogs.YES + " (1)");
            assertThat(yes.isEnabled()).isFalse();
            release.getActionListeners()[0].actionPerformed(null);
            assertThat(yes.getText()).isEqualTo(Dialogs.YES);
            assertThat(yes.isEnabled()).isTrue();
            assertThat(release.isRunning()).isFalse();
            Timer none = PasswordDialogs.delayed(yes, 0);
            assertThat(yes.isEnabled()).isTrue();
            assertThat(yes.getText()).isEqualTo(Dialogs.YES);
            assertThat(none.isRunning()).isFalse();
        });
    }

    @Test
    void aFailedSaveStaysOpenWithoutTheSecretAndRetrySucceeds() throws Exception {
        String fresh = "Qx7#Wv9+";
        AtomicInteger tries = new AtomicInteger();
        List<String> saved = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        PasswordDialogs.Keeper[] keeper = new PasswordDialogs.Keeper[1];
        SwingUtilities.invokeAndWait(() -> {
            keeper[0] = new PasswordDialogs.Keeper(fresh, "KeePass antwortet nicht", true, password -> {
                if (tries.incrementAndGet() == 1) {
                    throw new IllegalStateException("Schreiben von " + new String(password) + " abgelehnt");
                }
                saved.add(new String(password));
            }, done::countDown);
            assertThat(keeper[0].save.getText()).isEqualTo(PasswordDialogs.RETRY);
            assertThat(keeper[0].reasonLine.getText()).isEqualTo(PasswordDialogs.NOT_SAVED + "KeePass antwortet nicht");
            assertThat(keeper[0].shown.isEditable()).isFalse();
            assertThat(keeper[0].reasonLine.getForeground()).isEqualTo(Comic.RED);
            keeper[0].save.doClick();
        });
        waitUntil(() -> tries.get() == 1 && keeper[0].save.isEnabled());
        SwingUtilities.invokeAndWait(() -> {
            assertThat(done.getCount()).as("the dialog stays open").isOne();
            assertThat(keeper[0].reasonLine.getText()).startsWith(PasswordDialogs.NOT_SAVED).doesNotContain(fresh)
                    .contains("***");
            keeper[0].save.doClick();
        });
        assertThat(done.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(saved).containsExactly(fresh);
    }

    @Test
    void afterNoThePasswordIsKeptWithSaveAnyway() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PasswordDialogs.Keeper keeper = new PasswordDialogs.Keeper("Qx7#Wv9+", null, false, password -> { },
                    () -> { });
            assertThat(keeper.save.getText()).isEqualTo(PasswordDialogs.SAVE_ANYWAY);
            assertThat(keeper.reasonLine.getText()).isEqualTo(PasswordDialogs.NOT_SAVED_AFTER_NO);
            assertThat(keeper.reasonLine.getForeground()).as("kein Fehler, nicht rot").isEqualTo(Comic.TEXT);
            assertThat(new String(keeper.shown.getPassword())).isEqualTo("Qx7#Wv9+");
        });
    }

    /** Nach der Wahl gescheitert (Review von #1873): Grund rot, Speichern nur auf „Doch in KeePass speichern“. */
    @Test
    void aFailureAfterChoosingKeepsThePasswordWithSaveAnyway() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            PasswordDialogs.Keeper keeper = new PasswordDialogs.Keeper("Qx7#Wv9+", "Passwortwechsel: Zeitüberschreitung",
                    false, password -> { }, () -> { });
            assertThat(keeper.save.getText()).isEqualTo(PasswordDialogs.SAVE_ANYWAY);
            assertThat(keeper.reasonLine.getText())
                    .isEqualTo(PasswordDialogs.NOT_SAVED + "Passwortwechsel: Zeitüberschreitung");
            assertThat(keeper.reasonLine.getForeground()).isEqualTo(Comic.RED);
        });
    }

    /**
     * Review von #1873: das gehaltene Passwort gibt {@code Dialogs.show} seine Rückfrage als Abbrechen mit; Escape und
     * ✕ des Rahmens laufen über genau diese, nicht über ein stilles Schließen.
     */
    @Test
    void escapeAndTheCrossRunTheGivenCloseAction() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            int[] asked = {0};
            javax.swing.JPanel content = Dialogs.surface(PasswordDialogs.KEEP_TITLE, new javax.swing.JPanel(),
                    () -> asked[0]++);
            content.getActionForKeyStroke(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0))
                    .actionPerformed(null);
            assertThat(asked[0]).isOne();
            cross(content).doClick();
            assertThat(asked[0]).isEqualTo(2);
        });
    }

    private static javax.swing.AbstractButton cross(java.awt.Container root) {
        for (java.awt.Component child : root.getComponents()) {
            if (child instanceof javax.swing.AbstractButton button) {
                return button;
            }
            if (child instanceof java.awt.Container container) {
                javax.swing.AbstractButton found = cross(container);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < end) {
            boolean[] met = {false};
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("condition not met");
    }
}
