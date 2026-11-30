package com.aresstack.spaceharvester.output.convert;

import static com.aresstack.spaceharvester.application.query.InMemoryPageCache.page;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.aresstack.spaceharvester.application.convert.ConversionInput;
import com.aresstack.spaceharvester.application.convert.ConversionLimitExceededException;
import com.aresstack.spaceharvester.application.convert.ConvertiblePage;
import com.aresstack.spaceharvester.application.snapshot.PageHeader;
import com.aresstack.spaceharvester.application.snapshot.PageSnapshot;
import com.aresstack.spaceharvester.application.tree.PageTree;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PdfConverterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Input(List<ConvertiblePage> pages) implements ConversionInput {

        @Override
        public String sourceId() {
            return "wiki";
        }

        @Override
        public String spaceKey() {
            return "DEV";
        }

        @Override
        public PageTree tree() {
            return new PageTree(List.of(), List.of(), pages.size(), 0);
        }

        @Override
        public List<PageHeader> headers() {
            return pages.stream().map(ConvertiblePage::header).toList();
        }

        @Override
        public void forEachPage(Consumer<ConvertiblePage> action) {
            pages.forEach(action);
        }
    }

    private static ConvertiblePage storagePage(String pageId, String parentId, int depth, String storage) {
        byte[] payload = JSON.writeValueAsBytes(JSON.createObjectNode().put("id", pageId).set("body",
                JSON.createObjectNode().set("storage", JSON.createObjectNode().put("value", storage))));
        PageSnapshot snapshot = page("wiki", "DEV", pageId, parentId, payload);
        return new ConvertiblePage(snapshot.header(), snapshot, depth);
    }

    private static final List<ConvertiblePage> PAGES = List.of(
            storagePage("100", null, 0, "<h1>Teil &amp; Ganzes</h1><p>Grüße, ein <strong>fetter</strong> Text, "
                    + "siehe <ac:link><ri:page ri:content-title=\"Seite 101\" /></ac:link> und "
                    + "<a href=\"https://example.org/x\">extern</a>. Chinesisch: 中文.</p>"
                    + "<ol><li>eins</li><li>zwei<ul><li>zwei-a</li></ul></li></ol>"
                    + "<table><tbody><tr><th>Name</th><th>Wert</th></tr><tr><td>a</td><td>"
                    + "sehr langer Zelleninhalt ".repeat(20) + "</td></tr></tbody></table>"
                    + "<ac:structured-macro ac:name=\"warning\"><ac:rich-text-body><p>Achtung</p>"
                    + "</ac:rich-text-body></ac:structured-macro>"
                    + "<ac:image><ri:attachment ri:filename=\"bild.png\" /></ac:image>"
                    + "<ac:structured-macro ac:name=\"drawio\"><ac:parameter ac:name=\"diagramName\">architektur"
                    + "</ac:parameter></ac:structured-macro>"
                    + "<p><ac:image ac:alt=\"logo\"><ri:url ri:value=\"https://example.org/logo.png\" />"
                    + "</ac:image></p>"
                    + "<table><tbody><tr><td>" + "https://example.org/".repeat(12) + "</td><td>b</td></tr>"
                    + "</tbody></table>"
                    + "<p>" + "Wortohneleerzeichen".repeat(30) + "</p>"),
            storagePage("101", "100", 1, "<ac:structured-macro ac:name=\"code\"><ac:plain-text-body>"
                    + "<![CDATA[line 1\n\tline <2> " + "x".repeat(300) + "]]></ac:plain-text-body>"
                    + "</ac:structured-macro>"),
            storagePage("200", null, 0, "<p>zweite Wurzel</p>"));

    private static byte[] convert(List<ConvertiblePage> pages) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new PdfConverter().convert(new Input(pages), out);
        return out.toByteArray();
    }

    @Test
    void writesPagesInOrderWithTextReferencesAndHints() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(PAGES))) {
            String text = new PDFTextStripper().getText(pdf);

            assertThat(text).containsSubsequence("Seite 100", "Teil & Ganzes", "Grüße, ein fetter Text",
                    "1.", "eins", "zwei-a", "Name", "Wert", "Warnung", "Achtung", "[Abbildung nicht verfügbar: bild.png]",
                    "draw.io) „architektur“", "Seite 101", "line 1", "Seite 200", "zweite Wurzel");
            // Standardschrift ohne chinesische Zeichen: sichtbar ersetzt, nicht verschluckt.
            assertThat(text).contains("Chinesisch: ??.");
            // Nur verlinkte Bilder gelten nicht als eingebettet.
            assertThat(text).doesNotContain("[Bild:");
            // Externe Bilder ebenso: Hinweis, die Adresse bleibt als Link
            assertThat(text).contains("[Abbildung nicht verfügbar: logo] (Adresse)");
            // Jedes Kapitel beginnt auf einer neuen PDF-Seite.
            assertThat(new PDFTextStripper() {
                {
                    setStartPage(pdf.getNumberOfPages());
                }
            }.getText(pdf)).contains("zweite Wurzel").doesNotContain("Teil & Ganzes");
        }
    }

    @Test
    void outlineFollowsThePageTreeAndLinksJump() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(PAGES))) {
            PDOutlineItem space = pdf.getDocumentCatalog().getDocumentOutline().getFirstChild();
            assertThat(space.getTitle()).isEqualTo("Space DEV (wiki)");
            assertThat(space.getNextSibling()).isNull();
            PDOutlineItem first = space.getFirstChild();
            assertThat(first.getTitle()).isEqualTo("Seite 100");
            assertThat(first.getFirstChild().getTitle()).isEqualTo("Seite 101");
            assertThat(first.getNextSibling().getTitle()).isEqualTo("Seite 200");

            List<PDAnnotationLink> links = new ArrayList<>();
            for (var page : pdf.getPages()) {
                for (PDAnnotation annotation : page.getAnnotations()) {
                    links.add((PDAnnotationLink) annotation);
                }
            }
            // Der Verweis von Seite 100 auf Seite 101 springt an den Anfang ihres Kapitels (PDF-Seite 4).
            assertThat(pdf.getPage(2).getAnnotations()).map(annotation -> ((PDAnnotationLink) annotation).getAction())
                    .filteredOn(PDActionGoTo.class::isInstance)
                    .extracting(action -> pdf.getPages().indexOf(((PDPageDestination) ((PDActionGoTo) action)
                            .getDestination()).getPage()))
                    .isNotEmpty().containsOnly(3);
            assertThat(links).map(PDAnnotationLink::getAction).filteredOn(PDActionURI.class::isInstance)
                    .extracting(action -> ((PDActionURI) action).getURI()).contains("https://example.org/x");
        }
    }

    @Test
    void visibleTableOfContentsWithHierarchyPageNumbersAndJumps() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(PAGES))) {
            PDFTextStripper first = new PDFTextStripper();
            first.setStartPage(1);
            first.setEndPage(1);
            String toc = first.getText(pdf);
            // Titel und Seitenzahl je Kapitel, in Baumreihenfolge; Raum, Wurzelseiten, Kinder
            assertThat(toc).containsSubsequence("Inhalt", "Space DEV (wiki) 2", "Seite 100 3", "Seite 101 4",
                    "Seite 200 5");
            // Einrückung nach Hierarchie: das Kind steht weiter rechts als sein Elternteil
            assertThat(x(pdf, 1, "Seite 101")).isGreaterThan(x(pdf, 1, "Seite 100"));
            assertThat(x(pdf, 1, "Seite 100")).isGreaterThan(x(pdf, 1, "Space DEV"));
            // Jeder Eintrag springt zu seinem Kapitel
            assertThat(pdf.getPage(0).getAnnotations())
                    .extracting(annotation -> pdf.getPages().indexOf(((PDPageDestination) ((PDAnnotationLink)
                            annotation).getDestination()).getPage()))
                    .containsExactly(1, 2, 3, 4);
        }
    }

    @Test
    void longTokensInTableCellsStayInsideTheirCell() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(PAGES))) {
            List<float[]> right = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String line, List<TextPosition> positions) {
                    if (line.contains("example.org/https")) {
                        TextPosition last = positions.get(positions.size() - 1);
                        right.add(new float[] {last.getXDirAdj() + last.getWidthDirAdj()});
                    }
                }
            };
            stripper.setStartPage(3);
            stripper.setEndPage(3);
            stripper.getText(pdf);
            // Jedes Stück der langen Zelle endet vor der Mitte der Seite (zweite Spalte beginnt dort)
            assertThat(right).hasSizeGreaterThan(1).allSatisfy(x -> assertThat(x[0])
                    .isLessThan(pdf.getPage(2).getMediaBox().getWidth() / 2f));
        }
    }

    @Test
    void footerNumbersEveryPage() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(PAGES))) {
            int total = pdf.getNumberOfPages();
            for (int i = 1; i <= total; i++) {
                PDFTextStripper page = new PDFTextStripper();
                page.setStartPage(i);
                page.setEndPage(i);
                assertThat(page.getText(pdf)).contains(i + " / " + total);
            }
        }
    }

    @Test
    void singleSpaceWithoutPagesHasNoTableOfContents() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(convert(List.of()))) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(pdf)).doesNotContain("Inhalt").contains("Space DEV (wiki)");
        }
    }

    /** Linke Kante der ersten Zeile auf {@code page}, die mit {@code text} beginnt. */
    private static float x(PDDocument pdf, int page, String text) throws Exception {
        float[] found = {Float.NaN};
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String line, List<TextPosition> positions) {
                if (Float.isNaN(found[0]) && line.startsWith(text)) {
                    found[0] = positions.get(0).getXDirAdj();
                }
            }
        };
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        stripper.getText(pdf);
        assertThat(found[0]).as("Zeile „%s“", text).isNotNaN();
        return found[0];
    }

    @Test
    void embeddedFontShowsCharactersOutsideTheStandardFonts() throws Exception {
        Path font = Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
        assumeTrue(Files.isRegularFile(font), "DejaVu Sans nicht installiert");
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        new PdfConverter(font).convert(new Input(List.of(storagePage("100", null, 0, "<p>Ωmega – Łódź</p>"))), out);

        try (PDDocument pdf = Loader.loadPDF(out.toByteArray())) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Ωmega – Łódź");
        }
    }

    @Test
    void sameInputGivesTheSameBytes() throws Exception {
        assertThat(convert(PAGES)).isEqualTo(convert(PAGES));
    }

    @Test
    void manyPagesFlowOverManyPdfPages() throws Exception {
        List<ConvertiblePage> pages = IntStream.range(0, 200)
                .mapToObj(i -> storagePage(String.valueOf(1000 + i), i == 0 ? null : "1000", i == 0 ? 0 : 1,
                        "<p>" + "Absatz mit Inhalt. ".repeat(40) + "</p>"))
                .toList();

        try (PDDocument pdf = Loader.loadPDF(convert(pages))) {
            assertThat(pdf.getNumberOfPages()).isGreaterThan(20);
            assertThat(new PDFTextStripper().getText(pdf)).contains("Seite 1199");
        }
    }

    @Test
    void longWordsDeepNestingAndWideTablesStayCheap() {
        String word = "x".repeat(200_000);
        String nested = "<ul><li>".repeat(60) + "tief" + "</li></ul>".repeat(60);
        String wide = "<table><tbody><tr>" + "<td>zelle</td>".repeat(300) + "</tr></tbody></table>";
        byte[] pdf = assertTimeoutPreemptively(Duration.ofSeconds(30),
                () -> convert(List.of(storagePage("100", null, 0, "<p>" + word + "</p>" + nested + wide))));
        assertThat(pdf).isNotEmpty();
    }

    @Test
    void maliciouslyDeepStorageBecomesTextInsteadOfStackOverflow() throws Exception {
        String lists = "<ul><li>".repeat(20_000) + "ganz unten" + "</li></ul>".repeat(20_000);
        String inline = "<p>" + "<strong><em>".repeat(20_000) + "innen" + "</em></strong>".repeat(20_000) + "</p>";
        String macros = "<ac:structured-macro ac:name=\"info\"><ac:rich-text-body>".repeat(5_000) + "Kasten"
                + "</ac:rich-text-body></ac:structured-macro>".repeat(5_000);

        byte[] pdf = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> convert(List.of(storagePage("100", null, 0, lists + inline + macros))));

        try (PDDocument document = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
            assertThat(text).contains("ganz unten", "innen", "Kasten");
            // Tief eingerückt ist die Spalte schmal (Mindestbreite): Wörter werden dort zeichenweise umbrochen,
            // wo sie umbrechen, hängt von der Laufweite der Schrift ab.
            assertThat(text.replace(" ", "")).contains("Verschachtelungtieferals64Ebenen");
        }
    }

    @Test
    void tooManyPdfPagesFailOnlyThisConversion() {
        List<ConvertiblePage> pages = IntStream.range(0, 50)
                .mapToObj(i -> storagePage(String.valueOf(1000 + i), null, 0,
                        "<p>" + "Absatz mit Inhalt. ".repeat(200) + "</p>"))
                .toList();

        assertThatThrownBy(() -> new PdfConverter(null, 5).convert(new Input(pages), new ByteArrayOutputStream()))
                .isInstanceOf(ConversionLimitExceededException.class)
                .hasMessage("Konvertierte Datei pages.pdf überschreitet 5 Seiten");
    }
}
