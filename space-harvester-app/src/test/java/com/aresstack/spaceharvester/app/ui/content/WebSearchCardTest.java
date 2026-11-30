package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.proasteion.application.browser.WebExplorationProgress;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WebSearchCardTest {

    @Test
    void theCardNamesStepsAndCountsLikeTheEnterpriseAiClient() {
        WebExplorationProgress progress = new WebExplorationProgress(true, true, 12, 37, 3, 1, 0, 2,
                List.of(new WebExplorationProgress.Step(WebExplorationProgress.StepKind.OPENED, "Wetter", 0),
                        new WebExplorationProgress.Step(WebExplorationProgress.StepKind.LINKS, "Regen", 5),
                        new WebExplorationProgress.Step(WebExplorationProgress.StepKind.CHALLENGE, "login", 0)),
                "");
        assertThat(WebSearchCard.body(progress)).isEqualTo("""
                3 Seiten besucht · 37 Links geprüft · 2 relevant · 1 übersprungen
                „Wetter“ geöffnet
                5 Links passend zu „Regen“
                Anmeldung nötig: bitte im Browserfenster anmelden
                Browser arbeitet …""");
        assertThat(WebSearchCard.summary(progress, false))
                .isEqualTo("Browserrecherche abgeschlossen · 3 Seiten besucht · 37 Links geprüft · 2 relevante "
                        + "Seiten verwendet");
        assertThat(WebSearchCard.summary(progress, true)).startsWith("Browserrecherche abgebrochen");
    }

    @Test
    void aTurnWithoutBrowserCallsShowsNoCard() {
        int[] opened = {0};
        WebSearchCard card = new WebSearchCard(body -> {
            opened[0]++;
            return null;
        });
        card.update(WebExplorationProgress.none());
        card.finish(null, false);
        assertThat(opened[0]).isZero();
    }

    /**
     * Angelo 30.11.2026 („ganz viel Weiß zwischen Frage und Antwort“): Eine geplatzte Blase zeichnet nichts mehr, behält
     * aber die Höhe ihres Textes. Die Karte meldet deshalb, wann sie fertig geplatzt ist, damit der Chat ihre Zeile
     * entfernt (wie {@code ChatTranscriptPanel} im EAC).
     */
    @Test
    void afterTheBurstTheCardReportsSoItsEmptyRowCanGo() throws Exception {
        WebExplorationProgress progress = new WebExplorationProgress(true, true, 3, 9, 1, 0, 0, 1,
                List.of(new WebExplorationProgress.Step(WebExplorationProgress.StepKind.OPENED, "Reisekosten", 0)),
                "");
        com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel[] bubble = {null};
        java.util.concurrent.CountDownLatch settled = new java.util.concurrent.CountDownLatch(1);
        int[] heightWhenSettled = {0};
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            WebSearchCard card = new WebSearchCard(body -> bubble[0] =
                    new com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel(
                            com.aresstack.enterpriseai.ui.comic.bubble.BubbleSide.LEFT,
                            com.aresstack.enterpriseai.ui.comic.bubble.BubblePalette.windowsPhoneInspired(), WebSearchCard.TITLE, body));
            card.update(progress);
            assertThat(card.bubble()).isSameAs(bubble[0]);
            card.finish(null, false, () -> {
                heightWhenSettled[0] = bubble[0].getPreferredSize().height;
                settled.countDown();
            });
        });
        assertThat(settled.await(10, java.util.concurrent.TimeUnit.SECONDS)).as("Platzen gemeldet").isTrue();
        assertThat(bubble[0].getVisualState()).isEqualTo(
                com.aresstack.enterpriseai.ui.comic.bubble.AnimatedThoughtBubblePanel.VisualState.FINISHED);
        // Der Grund, warum die Zeile weg muss: leer, aber nicht flach.
        assertThat(heightWhenSettled[0]).isPositive();
    }

    @Test
    void withoutACardTheReportComesAtOnce() {
        WebSearchCard card = new WebSearchCard(body -> null);
        boolean[] settled = {false};
        card.finish(null, false, () -> settled[0] = true);
        assertThat(settled[0]).isTrue();
    }
}
