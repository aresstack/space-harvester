package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Die rote Meldung unter „Verbinden“ bricht am Rand des Formulars um, statt es breiter zu machen und rechts
 * abgeschnitten zu werden (Angelo, 04.12.2026, Dialog „Neue Verbindung zu SQL Lab“).
 */
class ConnectFormProblemWrapTest {

    private static final String LONG_REASON = "Anmeldung prüfen: Der Server hat die Anmeldung abgelehnt (HTTP 401). "
            + "Bitte den KeePass-Eintrag, das Kennwort und die Adresse des Servers kontrollieren und erneut verbinden. "
            + "https://superset.example.invalid/api/v1/security/csrf_token/ antwortete nicht wie erwartet.";

    @BeforeEach
    @AfterEach
    void clean() {
        List.of(SqlLabConnectForm.SERVER_KEY, SqlLabConnectForm.LOGIN_KEY, SqlLabConnectForm.USE_PROXY_KEY)
                .forEach(key -> AppState.shared().put(key, (String) null));
    }

    @Test
    void sqlLabProblemWrapsInsteadOfWideningTheForm() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SqlLabConnectForm form = new SqlLabConnectForm(List::of, List::of, profile -> { });
            assertWraps(form, () -> form.failed(LONG_REASON));
            assertThat(form.problemText()).isEqualTo(LONG_REASON);
        });
    }

    @Test
    void openMetadataProblemWrapsInsteadOfWideningTheForm() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            OpenMetadataConnectForm form = new OpenMetadataConnectForm(List::of, profile -> { });
            assertWraps(form, () -> form.failed(LONG_REASON));
            assertThat(form.problemText()).isEqualTo(LONG_REASON);
        });
    }

    private static void assertWraps(JPanel form, Runnable fail) {
        // Ausgelegt wie in der App (ohne Fenster: validate() tut ohne Peer nichts, deshalb von Hand).
        relayout(form);
        int width = form.getWidth();
        WrappedText problem = find(form, " ");
        int oneLine = problem.getHeight();
        fail.run();
        invalidateAll(form);
        Dimension wanted = form.getPreferredSize();
        // Die Meldung drückt das Formular nicht breiter ...
        assertThat(wanted.width).isEqualTo(width);
        // ... sondern bricht in mehrere Zeilen um, vollständig sichtbar in der Breite des Formulars.
        form.setSize(wanted);
        layoutAll(form);
        assertThat(problem.getWidth()).isLessThanOrEqualTo(width);
        assertThat(problem.getHeight()).isGreaterThan(oneLine);
        assertThat(problem.getHeight()).isEqualTo(problem.heightFor(problem.getWidth()));
    }

    private static WrappedText find(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof WrappedText wrapped && text.equals(wrapped.getText())
                    && wrapped.getForeground().equals(com.aresstack.spaceharvester.app.ui.Comic.RED)) {
                return wrapped;
            }
            if (child instanceof Container inner) {
                WrappedText found = find(inner, text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Vergisst die gemerkten Größen aller Layouts (wie invalidate() auf einem ausgelegten Fenster). */
    private static void invalidateAll(Container root) {
        root.invalidate();
        for (Component child : root.getComponents()) {
            if (child instanceof Container inner) {
                invalidateAll(inner);
            }
        }
    }

    private static void relayout(Container root) {
        invalidateAll(root);
        root.setSize(root.getPreferredSize());
        layoutAll(root);
    }

    /** Legt von oben nach unten aus, wie validate() es in einem Fenster täte. */
    private static void layoutAll(Container root) {
        root.doLayout();
        for (Component child : root.getComponents()) {
            if (child instanceof Container inner) {
                layoutAll(inner);
            }
        }
    }
}
