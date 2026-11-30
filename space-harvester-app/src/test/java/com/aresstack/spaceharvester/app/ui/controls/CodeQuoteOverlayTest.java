package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/** „Zitieren“ auch über markiertem Code (Angelo 30.11.2026) und Zitat-Anhänge im Design des Knopfs. */
class CodeQuoteOverlayTest {

    @Test
    void everyCodeEditorOffersTheQuoteButton() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertThat(CodeQuoteOverlay.offers(new org.fife.ui.rsyntaxtextarea.RSyntaxTextArea("//JOB1 JOB")))
                    .isTrue();
            assertThat(CodeQuoteOverlay.offers(new JTextField("Suche"))).isFalse();
            assertThat(CodeQuoteOverlay.offers(new JPasswordField("erfunden"))).isFalse();
        });
    }

    @Test
    void anAreaCanSignUpForItsTextAndCodeBoxes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel explanation = new JPanel();
            JPanel codeBox = new JPanel();
            JTextArea code = new JTextArea("IF #X = 1");
            codeBox.add(code);
            explanation.add(codeBox);
            assertThat(CodeQuoteOverlay.offers(code)).isFalse();
            explanation.putClientProperty(CodeQuoteOverlay.ENABLED, Boolean.TRUE);
            assertThat(CodeQuoteOverlay.offers(code)).isTrue();
        });
    }

    @Test
    void theButtonHandsTheSelectionToTheChatWithoutSending() throws Exception {
        java.util.List<String> quoted = new java.util.ArrayList<>();
        TextContextMenu.QuoteTarget chat = new TextContextMenu.QuoteTarget() {
            @Override
            public boolean accepts(java.awt.Component field) {
                return true;
            }

            @Override
            public void quote(String text, String reference) {
                quoted.add(text);
            }
        };
        TextContextMenu.setQuoteTarget(chat);
        try {
            SwingUtilities.invokeAndWait(() -> {
                org.fife.ui.rsyntaxtextarea.RSyntaxTextArea editor =
                        new org.fife.ui.rsyntaxtextarea.RSyntaxTextArea("//STEP1 EXEC PGM=IEFBR14");
                editor.select(2, 7);
                assertThat(TextContextMenu.canQuote(editor)).isTrue();
                assertThat(TextContextMenu.quote(editor, editor.getSelectedText())).isTrue();
            });
        } finally {
            TextContextMenu.setQuoteTarget(null);
        }
        assertThat(quoted).containsExactly("STEP1");
    }

    @Test
    void aQuoteChipLooksLikeTheButtonWithAWhiteCross() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            QuoteChip chip = new QuoteChip("Zusammengefasst: Du betrach…", "Zitat: „Zusammengefasst …“",
                    "Zitat entfernen");
            assertThat(chip.isOpaque()).isFalse();
            assertThat(chip.removeButton().getToolTipText()).isEqualTo("Zitat entfernen");
            assertThat(chip.removeButton().getForeground())
                    .isEqualTo(com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette.TEXT_PRIMARY);
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(200, 30,
                    java.awt.image.BufferedImage.TYPE_INT_ARGB);
            chip.setSize(chip.getPreferredSize());
            java.awt.Graphics2D g = image.createGraphics();
            chip.paint(g); // malt ohne Fehler
            g.dispose();
        });
    }
}
