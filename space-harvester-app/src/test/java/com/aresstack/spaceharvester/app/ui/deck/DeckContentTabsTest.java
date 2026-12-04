package com.aresstack.spaceharvester.app.ui.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/** Die Reiterregeln vom 02.12.2026 in {@link DeckContentTabs}, ohne Bereich dahinter; alle Namen erfunden. */
class DeckContentTabsTest {

    private final List<String> shown = new ArrayList<>();

    private DeckContentTabs tabs() {
        return new DeckContentTabs(new DeckContentTabs.Owner() {
            @Override
            public void reveal(String key, String title, String view) {
                shown.add(key);
            }

            @Override
            public void empty() {
                shown.add("leer");
            }

            @Override
            public String view() {
                return null;
            }
        });
    }

    @Test
    void afterABlankTabWasInFrontBackNoLongerClosesTheNewTab() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DeckContentTabs tabs = tabs();
            tabs.chosen("sternkarte", "Sternkarte");
            DeckContentTabs.Tab first = tabs.front();
            tabs.openPinned("bordbuch", "Bordbuch");
            DeckContentTabs.Tab opened = tabs.front();
            tabs.plus();
            tabs.bringToFront(opened);
            assertThat(tabs.back()).as("ein anderer Reiter war vorn: kein Schließen mit Zurück").isFalse();
            assertThat(tabs.tabs()).contains(first, opened);
        });
    }

    @Test
    void unpinningWhileABlankTabIsInFrontShowsTheUnpinnedTab() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DeckContentTabs tabs = tabs();
            tabs.chosen("sternkarte", "Sternkarte");
            DeckContentTabs.Tab chart = tabs.front();
            chart.pill.pin().doClick();
            tabs.plus();
            assertThat(tabs.front().key).as("der leere Reiter vorn").isNull();
            shown.clear();
            chart.pill.pin().doClick(); // lösen, ohne ihn vorher zu wählen
            assertThat(tabs.tabs()).containsExactly(chart);
            assertThat(tabs.front()).as("der gelöste kommt nach vorn").isSameAs(chart);
            assertThat(tabs.reusable()).isSameAs(chart);
            assertThat(shown).containsExactly("sternkarte");
        });
    }
}
