package com.aresstack.spaceharvester.app.ui;

import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Titeltreffer und abgesetzter Bereich über den Suchtreffern (Angelo, 23.11.2026). */
class SearchHeadingTest {

    @Test
    void titlesMatchExactlyOrAlmost() {
        assertThat(SearchView.similarTitle("Kurzbeschreibung DATENH V1.0", "kurzbeschreibung datenh v1.0")).isTrue();
        assertThat(SearchView.similarTitle("Ausgangsvalidierung IAR", "Ausgangsvalidierung  IAR!")).isTrue();
        assertThat(SearchView.similarTitle("Ausgangsvalidierung IAR", "Ausgangsvalidirung IAR")).as("Tippfehler")
                .isTrue();
        assertThat(SearchView.similarTitle("Betriebshandbuch", "Betriebshandbuch")).isTrue();
        assertThat(SearchView.similarTitle("Betriebshandbuch V2", "Betriebshandbuch")).isTrue();
        assertThat(SearchView.similarTitle("Protokoll der Sitzung zum Betriebshandbuch 2026", "Betriebshandbuch"))
                .isFalse();
        assertThat(SearchView.similarTitle("Release-Plan", "Betrieb")).isFalse();
        assertThat(SearchView.similarTitle("", "x")).isFalse();
    }

    @Test
    void titleTermsAddTheLongestWordAndAreaKeepsSpaces() {
        assertThat(SearchView.titleTerms("Ausgangsvalidirung IAR")).containsExactly("Ausgangsvalidirung IAR",
                "ausgangsvalidirung");
        assertThat(SearchView.titleTerms("Betrieb")).containsExactly("Betrieb");
        SearchView.Hit inX = new SearchView.Hit("b", "1", "T", "X", "", null);
        SearchView.Hit inY = new SearchView.Hit("b", "2", "T", "Y", "", null);
        List<Explorer.Scope> area = List.of(new Explorer.Scope("a", null), new Explorer.Scope("b", "X"));
        assertThat(SearchView.inArea(area, inX)).isTrue();
        assertThat(SearchView.inArea(area, inY)).isFalse();
        assertThat(SearchView.inArea(List.of(), inY)).isTrue();
    }

    @Test
    void pinnedHitsShowSelectAndOpen() throws Exception {
        List<String> selected = new ArrayList<>();
        List<String> opened = new ArrayList<>();
        PinnedHits[] pinned = new PinnedHits[1];
        SwingUtilities.invokeAndWait(() -> {
            pinned[0] = new PinnedHits();
            pinned[0].onSelect(hit -> selected.add(hit.pageId()));
            pinned[0].onOpen(hit -> opened.add(hit.pageId()));
        });
        assertThat(pinned[0].isVisible()).as("ohne Seiten ausgeblendet").isFalse();
        SwingUtilities.invokeAndWait(() -> pinned[0].show(PinnedHits.ADDRESS,
                List.of(new SearchView.Hit("s", "42", "Seite 42", "DEV", "", null))));
        assertThat(pinned[0].isVisible()).isTrue();
        assertThat(pinned[0].caption()).isEqualTo("Seite zur Adresse");
        SwingUtilities.invokeAndWait(() -> pinned[0].select(0));
        assertThat(selected).containsExactly("42");
        assertThat(pinned[0].selectedIndex()).isZero();
        assertThat(opened).isEmpty();
        SwingUtilities.invokeAndWait(pinned[0]::clear);
        assertThat(pinned[0].isVisible()).isFalse();
    }

    @Test
    void pinnedHitsCarryStarAndOpenButton() throws Exception {
        List<String> opened = new ArrayList<>();
        List<String> toggled = new ArrayList<>();
        boolean[] favorite = {false};
        PinnedHits[] pinned = new PinnedHits[1];
        SwingUtilities.invokeAndWait(() -> {
            pinned[0] = new PinnedHits();
            pinned[0].onOpen(hit -> opened.add(hit.pageId()));
            pinned[0].star(hit -> GroupMenu.star(favorite[0], null), hit -> toggled.add(hit.pageId()), hit -> null);
            pinned[0].show(PinnedHits.ADDRESS, List.of(new SearchView.Hit("s", "42", "Seite 42", "DEV", "", null)));
        });
        assertThat(pinned[0].starAt(0).getIcon()).isSameAs(Glyph.STAR);
        assertThat(pinned[0].starAt(0).getToolTipText()).isEqualTo(GroupMenu.STAR_TIP);
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JLabel star = pinned[0].starAt(0);
            star.dispatchEvent(new java.awt.event.MouseEvent(star, java.awt.event.MouseEvent.MOUSE_PRESSED,
                    System.currentTimeMillis(), java.awt.event.InputEvent.BUTTON1_DOWN_MASK, 2, 2, 1, false,
                    java.awt.event.MouseEvent.BUTTON1));
        });
        assertThat(toggled).as("Klick auf den Stern wie in der Trefferliste").containsExactly("42");
        favorite[0] = true;
        SwingUtilities.invokeAndWait(pinned[0]::refreshStars);
        assertThat(pinned[0].starAt(0).getIcon()).isSameAs(Glyph.STAR_FILLED);
        assertThat(opened).isEmpty();
        SwingUtilities.invokeAndWait(() -> pinned[0].openerAt(0).doClick());
        assertThat(opened).as("ein Klick öffnet wie der Doppelklick").containsExactly("42");
        assertThat(pinned[0].selectedIndex()).isZero();
    }

    @Test
    void titleHitsStandBoldAtTheStartOfTheList() {
        SearchView.HitsModel model = new SearchView.HitsModel();
        SearchView.Hit a = new SearchView.Hit("s", "1", "A", "DEV", "Auszug A", null);
        SearchView.Hit b = new SearchView.Hit("s", "2", "B", "DEV", "Auszug B", null);
        SearchView.Hit title = new SearchView.Hit("s", "9", "VoVw", "DEV", "", null);
        SearchView.Hit titleOfB = new SearchView.Hit("s", "2", "B", "DEV", "", null);
        model.set(List.of(a, b));
        model.titles(List.of(title, titleOfB));
        assertThat(model.rows).as("Titeltreffer vorn, die Zeile der Suche mit Auszug bleibt")
                .containsExactly(title, b, a);
        assertThat(model.isTitle(0)).isTrue();
        assertThat(model.isTitle(1)).isTrue();
        assertThat(model.isTitle(2)).isFalse();
        SearchView.Hit c = new SearchView.Hit("s", "3", "C", "DEV", "Auszug C", null);
        model.set(List.of(c, a, b));
        assertThat(model.rows).as("auch nach neuen Stapeln immer ganz vorn").containsExactly(title, b, c, a);
        model.titles(List.of());
        assertThat(model.rows).as("ohne Titeltreffer gehen nur die reinen Titelzeilen").containsExactly(b, c, a);
        int shift = model.titleShift();
        model.titles(List.of(title));
        assertThat(model.titleShift() - shift).as("eine Zeile vorn eingefügt").isEqualTo(1);
    }
}
