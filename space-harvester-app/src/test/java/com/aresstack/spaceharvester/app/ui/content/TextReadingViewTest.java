package com.aresstack.spaceharvester.app.ui.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.application.enrichment.PageText;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Der gespeicherte Lesetext als Leseansicht: Überschriften bleiben Überschriften, nichts wird gekürzt oder ausgeführt. */
class TextReadingViewTest {

    @Test
    void headingsBecomeHeadingsAndEveryLineAParagraph() {
        String text = "Betrieb\nNeustart <sofort> & prüfen\nTabelle | Wert";
        PageText page = new PageText("document-text/v1", text, List.of(new PageText.Section("Betrieb", 2, 0,
                text.length())));

        assertThat(TextReadingView.html(page)).isEqualTo(
                "<h2>Betrieb</h2><p>Neustart &lt;sofort&gt; &amp; prüfen</p><p>Tabelle | Wert</p>");
    }

    @Test
    void markdownHeadingsLoseTheirHashes() {
        String text = "# Titel\n\nAbsatz";

        assertThat(TextReadingView.html(new PageText("md", text, PageText.markdownSections(text))))
                .isEqualTo("<h1>Titel</h1><p>Absatz</p>");
    }
}
