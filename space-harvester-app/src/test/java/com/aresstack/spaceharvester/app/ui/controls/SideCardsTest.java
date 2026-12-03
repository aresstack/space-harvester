package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SideCardsTest {

    /**
     * Angelo 30.11.2026 („oben ganz viel Luft“): Unter dem Kopf „Diagramm“ (ohne Filterfeld) stand die Höhe des
     * Filterfelds der anderen Reiter leer, weil ein CardLayout den höchsten aller Köpfe misst.
     */
    @Test
    void theHeadIsAsTallAsTheShownOneNotTheTallestOfAll() throws Exception {
        AtomicInteger withFilter = new AtomicInteger();
        AtomicInteger without = new AtomicInteger();
        AtomicInteger shownWith = new AtomicInteger();
        AtomicInteger shownWithout = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            SideHead filtered = new SideHead("Gliederung", new PlaceholderField(8, "Filtern"));
            SideHead plain = new SideHead("Diagramm", null);
            SideCards cards = new SideCards("Test")
                    .card(new SideViews.View("Gliederung", null, "Gliederung", true), filtered, new JLabel("a"))
                    .card(new SideViews.View("Diagramm", null, "Diagramm", false), plain, new JLabel("b"));
            withFilter.set(filtered.getPreferredSize().height);
            without.set(plain.getPreferredSize().height);
            shownWith.set(cards.getPreferredSize().height);
            cards.show("Diagramm");
            shownWithout.set(cards.getPreferredSize().height);
        });

        assertThat(without.get()).isLessThan(withFilter.get());
        assertThat(shownWith.get() - shownWithout.get()).isEqualTo(withFilter.get() - without.get());
    }
}
