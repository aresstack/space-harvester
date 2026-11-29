package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * „Abschnitt als Testfall übernehmen“ (Auftrag 3, Punkt 6): die Protokolle des Projekts, das neueste zuerst; der
 * markierte Abschnitt wird ein Testfall, seine Rückmeldungen und Bemerkungen stehen daneben. Erfundene Daten.
 */
class SessionCutPanelTest {

    @TempDir
    Path project;

    private static TestStep fill(String text) {
        JsonObject action = new JsonObject();
        action.addProperty("name", "fill");
        action.addProperty("selector", "internal:label=\"Suche\"i");
        action.addProperty("text", text);
        return TestStep.action("page@1", action);
    }

    @Test
    void theMarkedSectionBecomesATestCaseWithItsNotesShown() throws Exception {
        Path folder = project.resolve(SessionCutPanel.FOLDER);
        Path older = SessionCutPanel.newLog(folder, LocalDateTime.of(2026, 11, 28, 9, 0));
        Path newer = SessionCutPanel.newLog(folder, LocalDateTime.of(2026, 11, 29, 9, 0));
        try (SessionLog log = SessionLog.open(older, 0, null)) {
            log.append(new SessionEntry.Started(1, "Testseite", "sb"));
        }
        try (SessionLog log = SessionLog.open(newer, 0, null)) {
            log.append(new SessionEntry.Started(1_000, "Testseite", "sb"));
            log.append(new SessionEntry.Action(2_000, TestStep.navigate("page@1", "http://127.0.0.1/suche"),
                    "http://127.0.0.1/suche"));
            log.append(new SessionEntry.Action(3_000, fill("Apfel"), "http://127.0.0.1/suche"));
            log.append(new SessionEntry.Feedback(4_000, false, "Eine Trefferliste mit Äpfeln"));
            log.append(new SessionEntry.Remark(5_000, 6_000, "Die Suche ist langsam", true));
            log.append(new SessionEntry.Ended(7_000));
        }
        List<Path> logs = SessionCutPanel.logs(folder);
        assertThat(logs).containsExactly(newer, older);

        SwingUtilities.invokeAndWait(() -> {
            SessionCutPanel panel = new SessionCutPanel(logs, null, ZoneOffset.UTC, Runnable::run);
            javax.swing.JButton accept = new javax.swing.JButton(SessionCutPanel.ACCEPT);
            panel.accept(accept);
            assertThat(accept.isEnabled()).as("erst mit Abschnitt und Name").isFalse();
            assertThat(panel.problem()).isEqualTo("Kein Abschnitt markiert");
            panel.choose(1, 4, "");
            assertThat(accept.isEnabled()).isFalse();
            assertThat(panel.problem()).isEqualTo("Der Testfall braucht einen Namen");
            panel.choose(1, 4, "Suche nach Apfel");
            assertThat(accept.isEnabled()).isTrue();
            assertThat(SessionCutPanel.label(newer)).isEqualTo("29.11.2026 09:00");
            TestCase cut = panel.testCase();
            assertThat(cut.name()).isEqualTo("Suche nach Apfel");
            assertThat(cut.steps()).extracting(TestStep::name).containsExactly("navigate", "fill");
            assertThat(panel.role()).isEqualTo("sb");
            assertThat(panel.line(new SessionEntry.Feedback(4_000, false, "Eine Trefferliste mit Äpfeln")))
                    .isEqualTo("00:00:04  Nicht bestanden: Eine Trefferliste mit Äpfeln");
            assertThat(panel.line(new SessionEntry.Remark(5_000, 6_000, "Die Suche ist langsam", true)))
                    .isEqualTo("00:00:05  Gesprochen bis 00:00:06: Die Suche ist langsam");
            assertThat(panel.line(new SessionEntry.Action(3_000, fill("Apfel"), null)))
                    .isEqualTo("00:00:03  Eingabe in ‚Suche‘: Apfel");
            panel.choose(3, 4, "Nur Notizen");
            assertThat(accept.isEnabled()).isFalse();
            assertThat(panel.testCase()).isNull();
            assertThat(panel.problem()).isEqualTo("Im markierten Abschnitt ist keine Aktion");
        });
    }
}
