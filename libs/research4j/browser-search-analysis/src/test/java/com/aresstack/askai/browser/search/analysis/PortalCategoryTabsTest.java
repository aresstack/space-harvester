package com.aresstack.askai.browser.search.analysis;

import com.aresstack.askai.browser.domain.DomainClassification;
import com.aresstack.askai.browser.render.LinkRedirectResolution;
import com.aresstack.askai.browser.render.RenderedBox;
import com.aresstack.askai.browser.render.RenderedContainerDescriptor;
import com.aresstack.askai.browser.render.RenderedLinkDescriptor;
import com.aresstack.askai.browser.render.RenderedPageDocument;
import com.aresstack.askai.browser.render.RenderedPageFingerprint;
import com.aresstack.askai.browser.render.RenderedPageViewport;
import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.SearchResultSiteLink;
import com.aresstack.askai.browser.search.UrlResolutionStatus;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/** Angelo 29.11.2026: a portal may show each category's hits under a tab of its own, like Google. */
public class PortalCategoryTabsTest {

    private static final String PAGE = "https://portal.example/suche?text=Reisekosten&cat=alle";

    private static RenderedLinkDescriptor link(String id, String containerId, String url, String text) {
        return new RenderedLinkDescriptor(id, containerId, url, url, LinkRedirectResolution.NOT_A_REDIRECT, text, "",
                "", "", DomainClassification.SAME_HOST, true, new RenderedBox(0, 0, 10, 10), false);
    }

    private static RenderedPageDocument page(RenderedLinkDescriptor... links) {
        List<RenderedContainerDescriptor> containers = new ArrayList<RenderedContainerDescriptor>();
        containers.add(RenderedContainerDescriptor.builder("container-0001").build());
        containers.add(RenderedContainerDescriptor.builder("container-0002")
                .hierarchy("container-0001", Collections.<String>emptyList(), 0, 1)
                .semantics("div", "", Collections.<String>emptyList(), "tablist", "",
                        Collections.<String>emptyList())
                .build());
        return new RenderedPageDocument("snap-1", 1L, PAGE, "Suche", new RenderedPageViewport(1280, 800, 1280, 2000),
                new RenderedPageFingerprint("f"), Arrays.asList("container-0001"), containers, Arrays.asList(links),
                false, Collections.<String>emptyList());
    }

    @Test
    public void tabsAreLinksToTheSameSearchInAnotherCategoryButNotThePager() {
        RenderedPageDocument document = page(
                link("l1", "container-0001", PAGE, "Alle"),
                link("l2", "container-0001", "https://portal.example/suche?text=Reisekosten&cat=formulare",
                        "Formulare"),
                link("l3", "container-0001", "https://portal.example/suche?text=Reisekosten&cat=alle&seite=2",
                        "2"),
                link("l4", "container-0001", "https://portal.example/suche?mode=erweitert", "Erweiterte Suche"),
                link("l5", "container-0001", "https://portal.example/dokumente/merkblatt", "Merkblatt"),
                link("l6", "container-0002", "https://portal.example/suche?text=Reisekosten&cat=7", "Richtlinien"),
                link("l7", "container-0001", "https://portal.example/suche?text=Reisekosten&cat=dokumente",
                        "Dokumente"));

        Map<String, String> expected = new LinkedHashMap<String, String>();
        expected.put("Formulare", "https://portal.example/suche?text=Reisekosten&cat=formulare");
        expected.put("Richtlinien", "https://portal.example/suche?text=Reisekosten&cat=7");
        expected.put("Dokumente", "https://portal.example/suche?text=Reisekosten&cat=dokumente");
        assertEquals(expected, document.categoryTabs("Reisekosten"));
    }

    @Test
    public void aTabsHitsTakeItsNameUnlessThePageNamesTheirGroup() {
        RenderedLinkDescriptor grouped = new RenderedLinkDescriptor("l1", "container-0001",
                "https://portal.example/a", "https://portal.example/a", LinkRedirectResolution.NOT_A_REDIRECT, "A", "",
                "", "", DomainClassification.SAME_HOST, true, new RenderedBox(0, 0, 10, 10), false, "Merkblätter");
        RenderedPageDocument tab = page(grouped, link("l2", "container-0001", "https://portal.example/b", "B"))
                .withGroupLabel("Formulare");

        assertEquals("Merkblätter", tab.links.get(0).groupLabel);
        assertEquals("Formulare", tab.links.get(1).groupLabel);
    }

    private static SearchResultCandidate hit(String url, String category) {
        return new SearchResultCandidate(url, "s", url, url, url, "", "", 1, "", "", 1, 1,
                Collections.<SearchResultSiteLink>emptyList(), "", UrlResolutionStatus.DIRECT, "", category);
    }

    @Test
    public void aHitFromTheAllPageTakesTheCategoryOfItsTab() {
        List<SearchResultCandidate> merged = new ArrayList<SearchResultCandidate>(Arrays.asList(
                hit("https://portal.example/a", ""), hit("https://portal.example/b", "Dokumente")));

        WebSearchLayoutRepairService.fileUnderCategory(merged, hit("https://portal.example/a", "Formulare"));
        WebSearchLayoutRepairService.fileUnderCategory(merged, hit("https://portal.example/b", "Formulare"));

        assertEquals("Formulare", merged.get(0).category);
        assertEquals("Dokumente", merged.get(1).category);
    }

    private static RenderedLinkDescriptor hitUnder(String id, String url, String group) {
        return new RenderedLinkDescriptor(id, "container-0001", url, url, LinkRedirectResolution.NOT_A_REDIRECT, id, "",
                "", "", DomainClassification.SAME_HOST, true, new RenderedBox(0, 0, 10, 10), false, group);
    }

    /** A heading over all hits ("Suchergebnisse") is no category and does not hide the name of the tab. */
    @Test
    public void aHeadingOverAllHitsIsNoCategory() {
        RenderedPageDocument tab = page(hitUnder("a", "https://portal.example/a", "Suchergebnisse"),
                hitUnder("b", "https://portal.example/b", "Suchergebnisse")).withOwnSiteAsResults()
                .withGroupLabel("Formulare");

        assertEquals("Formulare", tab.links.get(0).groupLabel);
        assertEquals("Formulare", tab.links.get(1).groupLabel);
    }

    @Test
    public void groupsThatDivideTheHitsStayTheirCategories() {
        RenderedPageDocument grouped = page(hitUnder("a", "https://portal.example/a", "Dokumente"),
                hitUnder("b", "https://portal.example/b", "Formulare")).withOwnSiteAsResults();

        assertEquals("Dokumente", grouped.links.get(0).groupLabel);
        assertEquals("Formulare", grouped.links.get(1).groupLabel);
    }
}
