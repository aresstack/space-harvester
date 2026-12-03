package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import java.awt.Component;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Angelo 01.12.2026: Anhang-Pillen nutzen die volle Breite, solange Platz ist, teilen sie sich sonst und kürzen ihren
 * Text mit „…“; erst wenn auch das nicht reicht, bricht die Zeile um. Nie überlagern sie sich oder ragen über den Rand.
 */
class PillRowLayoutTest {

    private static final String LONG = "WG_ HOUR-7236 Rollenänderung- Angelo Fernandez Iglesias.msg";

    @Test
    void oneAttachmentUsesTheFullWidthItNeeds() throws Exception {
        List<Rectangle> bounds = layOut(900, 1);
        QuoteChip probe = chip(LONG);
        assertThat(bounds).singleElement().satisfies(b -> assertThat(b.width).isEqualTo(probe.getPreferredSize().width));
    }

    @Test
    void severalLongAttachmentsShareANarrowRowWithoutOverlapping() throws Exception {
        List<Rectangle> bounds = layOut(320, 3);
        assertThat(bounds).hasSize(3);
        assertThat(bounds).allSatisfy(b -> assertThat(b.x + b.width).isLessThanOrEqualTo(320));
        assertThat(bounds.stream().map(b -> b.y).distinct()).as("eine Zeile, solange gekürzt alles passt").hasSize(1);
        assertNoOverlap(bounds);
        assertThat(bounds).allSatisfy(b -> assertThat(b.width).isLessThan(chip(LONG).getPreferredSize().width));
    }

    @Test
    void whenEvenShortenedPillsDoNotFitTheRowWraps() throws Exception {
        List<Rectangle> bounds = layOut(260, 5);
        assertThat(bounds).hasSize(5);
        assertThat(bounds.stream().map(b -> b.y).distinct().count()).isGreaterThan(1);
        assertThat(bounds).allSatisfy(b -> {
            assertThat(b.x).isGreaterThanOrEqualTo(0);
            assertThat(b.x + b.width).isLessThanOrEqualTo(260);
            assertThat(b.width).isGreaterThanOrEqualTo(PillRowLayout.SHRUNK_WIDTH);
        });
        assertNoOverlap(bounds);
    }

    @Test
    void fixedSuggestionsKeepTheirWidthAndAttachmentsShareTheRest() throws Exception {
        List<Rectangle> bounds = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel row = new JPanel(new PillRowLayout(4, 2));
            JButton fixed = new JButton("Was ist neu?");
            row.add(fixed);
            row.add(PillRowLayout.shrinkable(chip(LONG)));
            row.add(PillRowLayout.shrinkable(chip(LONG)));
            row.setSize(500, 200);
            row.doLayout();
            for (Component c : row.getComponents()) {
                bounds.add(c.getBounds());
            }
            assertThat(bounds.get(0).width).isEqualTo(fixed.getPreferredSize().width);
        });
        assertThat(bounds.stream().map(b -> b.y).distinct()).hasSize(1);
        assertThat(bounds.get(1).width).isEqualTo(bounds.get(2).width);
        assertNoOverlap(bounds);
    }

    private static List<Rectangle> layOut(int width, int count) throws Exception {
        List<Rectangle> bounds = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            JPanel row = new JPanel(new PillRowLayout(4, 2));
            for (int i = 0; i < count; i++) {
                row.add(PillRowLayout.shrinkable(chip(LONG)));
            }
            row.setSize(width, row.getPreferredSize().height * count);
            row.doLayout();
            for (Component c : row.getComponents()) {
                bounds.add(c.getBounds());
            }
        });
        return bounds;
    }

    private static QuoteChip chip(String name) {
        return new QuoteChip("chat.attachmentChip", ComposerIcons.paperclip(), name, name, "Anhang entfernen");
    }

    private static void assertNoOverlap(List<Rectangle> bounds) {
        for (int i = 0; i < bounds.size(); i++) {
            for (int j = i + 1; j < bounds.size(); j++) {
                assertThat(bounds.get(i).intersects(bounds.get(j))).as("Pille %d und %d überlagern sich", i, j)
                        .isFalse();
            }
        }
    }
}
