package com.aresstack.spaceharvester.document;

import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.xmlbeans.XmlCursor;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHighlightColor;

import javax.xml.namespace.QName;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Der annotierte Export für Word-Dokumente gegen erzeugte Dokumente; alle Texte erfunden. */
class DocxAnnotatorTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final Pattern FUNDS = Pattern.compile("(?i)durchlaufende[n]?\\s+Geld(?:er|ern)");
    private static final String UNDERLINED = "Die Frist endet mit Ablauf des Haushaltsjahres.";
    private static final String OWN_COLOR = "7030A0";

    /** Schlagwortsuche des Tests: jede Stelle, verneint mit „keine“ direkt davor. */
    private static final PdfAnnotator.Keywords KEYWORDS = text -> {
        List<PdfAnnotator.Hit> hits = new ArrayList<>();
        Matcher found = FUNDS.matcher(text);
        while (found.find()) {
            boolean negated = text.substring(Math.max(0, found.start() - 7), found.start()).contains("keine");
            hits.add(new PdfAnnotator.Hit(found.start(), found.end(), "durchlaufende Gelder", negated));
        }
        return hits;
    };

    /**
     * Ein Vermerk: Überschrift, ein Absatz in einem Lauf, ein Schlagwort über zwei Läufe, ein Absatz, den das Original
     * selbst unterstrichen hat, und eine Tabelle mit einem verneinten Schlagwort.
     */
    private static byte[] sample() throws IOException {
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText("Hafenamt Nordkai, Vermerk zur Kasse");
            document.createParagraph().createRun().setText("Die Bewirtschafternummer lautet 4711 0815 seit dem Umzug.");
            XWPFParagraph split = document.createParagraph();
            XWPFRun first = split.createRun();
            first.setText("Es handelt sich um durchlaufende ");
            first.setBold(true);
            split.createRun().setText("Gelder der Werft.");
            XWPFRun own = document.createParagraph().createRun();
            own.setText(UNDERLINED);
            own.setUnderline(UnderlinePatterns.DOT_DASH);
            own.setUnderlineColor(OWN_COLOR);
            XWPFTable table = document.createTable(1, 1);
            table.getRow(0).getCell(0).getParagraphs().get(0).createRun()
                    .setText("Fuer das zweite Konto fallen keine durchlaufenden Gelder an.");
            return bytes(document);
        }
    }

    private static byte[] bytes(XWPFDocument document) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        document.write(out);
        return out.toByteArray();
    }

    private static PdfAnnotator.Request request() {
        return new PdfAnnotator.Request("Vermerk Nordkai.docx", List.of(
                new PdfAnnotator.Fact("Bewirtschafternummer", "47110815", "ausdrücklich", "4711 0815",
                        PdfAnnotator.Tone.EXPLICIT, ""),
                new PdfAnnotator.Fact("Fristende", "31.12.2026", "abgeleitet", "Ablauf des Haushaltsjahres",
                        PdfAnnotator.Tone.DERIVED, "aus dem Haushaltsjahr berechnet"),
                new PdfAnnotator.Fact("Objektkonto", "0099", "ausdrücklich", "", PdfAnnotator.Tone.EXPLICIT, "")),
                KEYWORDS, List.of("Kassenzeichen: nicht gefunden"), List.of("Nur die Mustersuche ist gelaufen."));
    }

    private static XWPFDocument open(byte[] docx) throws IOException {
        return new XWPFDocument(new ByteArrayInputStream(docx));
    }

    /** Der Text zwischen Anfang und Ende des Kommentarbereichs {@code id}. */
    private static String commented(XWPFDocument document, String id) {
        StringBuilder text = new StringBuilder();
        boolean inside = false;
        try (XmlCursor cursor = document.getDocument().getBody().newCursor()) {
            while (cursor.hasNextToken()) {
                if (cursor.toNextToken().isStart()) {
                    String name = cursor.getName().getLocalPart();
                    String own = cursor.getAttributeText(new QName(W, "id"));
                    if (name.equals("commentRangeStart") && id.equals(own)) {
                        inside = true;
                    } else if (name.equals("commentRangeEnd") && id.equals(own)) {
                        inside = false;
                    } else if (name.equals("t") && inside) {
                        text.append(cursor.getTextValue());
                    }
                }
            }
        }
        return text.toString();
    }

    private static XWPFRun runWith(XWPFDocument document, String text) {
        List<XWPFParagraph> paragraphs = new ArrayList<>(document.getParagraphs());
        document.getTables().forEach(table -> table.getRows().forEach(row -> row.getTableCells()
                .forEach(cell -> paragraphs.addAll(cell.getParagraphs()))));
        return paragraphs.stream().flatMap(paragraph -> paragraph.getRuns().stream())
                .filter(run -> text.equals(run.text())).findFirst().orElseThrow();
    }

    @Test
    void aFactGetsAWordCommentExactlyOverItsPlaceAndAColouredUnderline() throws IOException {
        PdfAnnotator.Result result = new DocxAnnotator().annotate(sample(), request());

        assertThat(result.outcome()).isEqualTo(PdfAnnotator.Outcome.ANNOTATED);
        assertThat(result.placed()).isEqualTo(2);
        assertThat(result.unplaced()).isEqualTo(1);
        try (XWPFDocument document = open(result.pdf())) {
            XWPFComment[] comments = document.getComments();
            assertThat(comments).hasSize(2);
            assertThat(comments[0].getText()).isEqualTo("Bewirtschafternummer: 47110815 (ausdrücklich)");
            assertThat(comments[0].getAuthor()).isEqualTo(PdfAnnotator.AUTHOR);
            assertThat(commented(document, comments[0].getId())).as("nur die Stelle, nicht der ganze Absatz")
                    .isEqualTo("4711 0815");
            assertThat(commented(document, comments[1].getId())).isEqualTo("Ablauf des Haushaltsjahres");
            // Der Lauf wurde geteilt, der Text des Absatzes ist derselbe.
            assertThat(document.getParagraphs().get(1).getText())
                    .isEqualTo("Die Bewirtschafternummer lautet 4711 0815 seit dem Umzug.");
            XWPFRun number = runWith(document, "4711 0815");
            assertThat(number.getUnderline()).isEqualTo(UnderlinePatterns.SINGLE);
            assertThat(number.getUnderlineColor()).isEqualToIgnoringCase("1E8E3E");
            assertThat(runWith(document, "Die Bewirtschafternummer lautet ").getUnderline())
                    .isEqualTo(UnderlinePatterns.NONE);
            assertThat(runWith(document, " seit dem Umzug.").getUnderline()).isEqualTo(UnderlinePatterns.NONE);
        }
    }

    @Test
    void formattingOfTheOriginalStaysAndTheCopyShowsNoTrackedChanges() throws IOException {
        PdfAnnotator.Result result = new DocxAnnotator().annotate(sample(), request());

        try (XWPFDocument document = open(result.pdf())) {
            XWPFRun own = runWith(document, "Ablauf des Haushaltsjahres");
            assertThat(own.getUnderline()).as("die Unterstreichung des Originals bleibt")
                    .isEqualTo(UnderlinePatterns.DOT_DASH);
            assertThat(own.getUnderlineColor()).isEqualToIgnoringCase(OWN_COLOR);
            assertThat(runWith(document, "durchlaufende ").isBold()).as("ein geteilter Lauf behält sein Format")
                    .isTrue();
            assertThat(runWith(document, "Es handelt sich um ").isBold()).isTrue();
            String xml = document.getDocument().xmlText();
            assertThat(xml).doesNotContain("<w:ins ").doesNotContain("<w:del ").doesNotContain("rPrChange");
            assertThat(document.isTrackRevisions()).isFalse();
        }
    }

    @Test
    void keywordsAreHighlightedAcrossRunsAndANegatedOneInGrey() throws IOException {
        PdfAnnotator.Result result = new DocxAnnotator().annotate(sample(), request());

        assertThat(result.keywords()).isEqualTo(1);
        assertThat(result.negated()).isEqualTo(1);
        try (XWPFDocument document = open(result.pdf())) {
            assertThat(runWith(document, "durchlaufende ").getTextHighlightColor())
                    .isEqualTo(STHighlightColor.YELLOW);
            assertThat(runWith(document, "Gelder").getTextHighlightColor()).isEqualTo(STHighlightColor.YELLOW);
            assertThat(runWith(document, " der Werft.").getTextHighlightColor()).isEqualTo(STHighlightColor.NONE);
            assertThat(runWith(document, "durchlaufenden Gelder").getTextHighlightColor())
                    .as("in der Tabelle, verneint").isEqualTo(STHighlightColor.LIGHT_GRAY);
            assertThat(document.getComments()).as("Schlagworte bekommen keinen Kommentar").hasSize(2);
        }
    }

    @Test
    void theAnalysisStandsAtTheEndOnANewPageAndJumpsToThePlaces() throws IOException {
        PdfAnnotator.Result result = new DocxAnnotator().annotate(sample(), request());

        try (XWPFDocument document = open(result.pdf())) {
            List<XWPFParagraph> paragraphs = document.getParagraphs();
            int title = -1;
            for (int index = 0; index < paragraphs.size(); index++) {
                if (paragraphs.get(index).getText().equals(PdfAnnotator.ANALYSIS_TITLE)) {
                    title = index;
                }
            }
            assertThat(title).as("hinter dem Text des Originals").isGreaterThanOrEqualTo(4);
            assertThat(paragraphs.get(title).isPageBreak()).isTrue();
            List<String> analysis = paragraphs.subList(title, paragraphs.size()).stream()
                    .map(XWPFParagraph::getText).toList();
            assertThat(analysis).containsSubsequence(PdfAnnotator.ANALYSIS_TITLE, "Vermerk Nordkai.docx",
                    PdfAnnotator.NOTICE, PdfAnnotator.FACTS_TITLE, PdfAnnotator.UNPLACED_TITLE,
                    "• Objektkonto: 0099 (ausdrücklich)", PdfAnnotator.OPEN_TITLE, "• Kassenzeichen: nicht gefunden",
                    PdfAnnotator.KEYWORDS_TITLE, PdfAnnotator.HINTS_TITLE, "• Nur die Mustersuche ist gelaufen.");
            String xml = document.getDocument().xmlText();
            assertThat(analysis).anySatisfy(line -> assertThat(line)
                    .startsWith("• Fristende: 31.12.2026 (abgeleitet), aus dem Haushaltsjahr berechnet"));
            assertThat(analysis).anySatisfy(line -> assertThat(line)
                    .startsWith("• durchlaufende Gelder (2 Stellen, davon 1 verneint)"));
            // Jeder Sprung der Analyse führt zu einer Textmarke, die es gibt.
            Matcher anchor = Pattern.compile("w:anchor=\"([^\"]+)\"").matcher(xml);
            int jumps = 0;
            while (anchor.find()) {
                jumps++;
                assertThat(xml).contains("w:name=\"" + anchor.group(1) + "\"");
            }
            assertThat(jumps).as("zwei Angaben und ein Schlagwort").isEqualTo(3);
        }
    }

    @Test
    void aRepeatedExcerptIsCommentedWhereTheAnalysisFoundItAndNeverGuessed() throws IOException {
        byte[] repeated;
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText("Eine Frist bis 31.12.2026 wurde nicht gewaehrt.");
            document.createParagraph().createRun().setText("Es gilt die Frist bis 31.12.2026 fuer das Konto.");
            repeated = bytes(document);
        }
        PdfAnnotator.Fact second = new PdfAnnotator.Fact("Fristende", "31.12.2026", "ausdrücklich",
                "Frist bis 31.12.2026", PdfAnnotator.Tone.EXPLICIT, "", new PdfAnnotator.Occurrence(2, 2));
        PdfAnnotator.Fact unknown = new PdfAnnotator.Fact("Stichtag", "31.12.2026", "ausdrücklich",
                "Frist bis 31.12.2026", PdfAnnotator.Tone.EXPLICIT, "");

        PdfAnnotator.Result result = new DocxAnnotator().annotate(repeated, new PdfAnnotator.Request("Vermerk",
                List.of(second, unknown), text -> List.of(), List.of(), List.of()));

        assertThat(result.placed()).isEqualTo(1);
        assertThat(result.unplaced()).isEqualTo(1);
        try (XWPFDocument document = open(result.pdf())) {
            assertThat(document.getParagraphs().get(0).getRuns()).as("die verneinte erste Stelle bleibt unberührt")
                    .hasSize(1);
            assertThat(document.getParagraphs().get(1).getRuns().stream().map(XWPFRun::text))
                    .contains("Frist bis 31.12.2026");
            assertThat(document.getParagraphs().stream().map(XWPFParagraph::getText))
                    .contains("• Stichtag: 31.12.2026 (ausdrücklich)", PdfAnnotator.AMBIGUOUS);
            // Wie im PDF steht unter einer Angabe ohne Textstelle ihr Auszug, kursiv.
            assertThat(runWith(document, "„Frist bis 31.12.2026“").isItalic()).isTrue();
        }
    }

    @Test
    void aRunWithTabsAndLineBreaksIsSplitSoThatOnlyThePlaceIsMarked() throws IOException {
        byte[] complex;
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFRun run = document.createParagraph().createRun();
            run.setItalic(true);
            run.setText("Nummer:");
            run.addTab();
            run.setText("4711 0815 gilt.");
            run.addBreak();
            run.setText("Es sind durchlaufende Gelder,");
            run.addBreak();
            run.setText("fuer das zweite Konto keine durchlaufenden Gelder.");
            complex = bytes(document);
        }
        String before;
        try (XWPFDocument document = open(complex)) {
            before = document.getParagraphs().get(0).getText();
        }

        PdfAnnotator.Result result = new DocxAnnotator().annotate(complex, new PdfAnnotator.Request("Vermerk",
                List.of(new PdfAnnotator.Fact("Bewirtschafternummer", "47110815", "ausdrücklich", "4711 0815",
                        PdfAnnotator.Tone.EXPLICIT, "")), KEYWORDS, List.of(), List.of()));

        assertThat(result.placed()).isEqualTo(1);
        assertThat(result.keywords()).isEqualTo(1);
        assertThat(result.negated()).isEqualTo(1);
        try (XWPFDocument document = open(result.pdf())) {
            XWPFParagraph paragraph = document.getParagraphs().get(0);
            assertThat(paragraph.getText()).as("Text, Tabulator und Umbrüche bleiben").isEqualTo(before);
            assertThat(commented(document, document.getComments()[0].getId())).isEqualTo("4711 0815");
            assertThat(runWith(document, "4711 0815").getUnderline()).isEqualTo(UnderlinePatterns.SINGLE);
            assertThat(paragraph.getRuns()).filteredOn(run -> !run.text().isEmpty()).hasSize(7)
                    .as("jedes Stück behält die Formatierung des Laufs")
                    .allSatisfy(run -> assertThat(run.isItalic()).isTrue());
            assertThat(paragraph.getRuns()).filteredOn(run -> run.getUnderline() == UnderlinePatterns.SINGLE)
                    .as("nur die Stelle ist unterstrichen").hasSize(1);
            assertThat(runWith(document, "durchlaufende Gelder").getTextHighlightColor())
                    .isEqualTo(STHighlightColor.YELLOW);
            assertThat(runWith(document, "durchlaufenden Gelder").getTextHighlightColor())
                    .as("die verneinte Stelle im selben Lauf bekommt ihre eigene Farbe")
                    .isEqualTo(STHighlightColor.LIGHT_GRAY);
            assertThat(paragraph.getRuns()).filteredOn(run -> run.getTextHighlightColor() != STHighlightColor.NONE)
                    .hasSize(2);
        }
    }

    @Test
    void textInsideAContentControlIsReadAndAnnotated() throws IOException {
        byte[] controlled;
        try (XWPFDocument document = new XWPFDocument()) {
            document.getDocument().getBody().addNewSdt().addNewSdtContent().addNewP().addNewR().addNewT()
                    .setStringValue("Die Bewirtschafternummer lautet 4711 0815 seit dem Umzug.");
            controlled = bytes(document);
        }

        assertThat(DocxAnnotator.refusal(controlled)).as("das Dokument hat Text").isEmpty();
        PdfAnnotator.Result result = new DocxAnnotator().annotate(controlled, request());

        assertThat(result.placed()).isEqualTo(1);
        try (XWPFDocument document = open(result.pdf())) {
            assertThat(document.getComments()).singleElement().satisfies(comment ->
                    assertThat(commented(document, comment.getId())).isEqualTo("4711 0815"));
        }
    }

    /** Ein OLE2-Behälter mit genau einem Eintrag: so sieht ein verschlüsseltes .docx aus, so ein altes .doc. */
    private static byte[] container(String entry) throws IOException {
        try (POIFSFileSystem container = new POIFSFileSystem()) {
            container.createDocument(new ByteArrayInputStream(new byte[64]), entry);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            container.writeFilesystem(out);
            return out.toByteArray();
        }
    }

    @Test
    void aDocumentWithoutTextAndAProtectedOneAreNotChangedAndSayWhy() throws IOException {
        byte[] empty;
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph();
            empty = bytes(document);
        }
        byte[] encrypted = container("EncryptedPackage");

        assertThat(DocxAnnotator.refusal(sample())).isEmpty();
        assertThat(DocxAnnotator.refusal(empty)).get().satisfies(refused -> {
            assertThat(refused.outcome()).isEqualTo(PdfAnnotator.Outcome.NO_TEXT);
            assertThat(refused.reason()).isEqualTo(DocxAnnotator.NO_TEXT);
        });
        assertThat(new DocxAnnotator().annotate(empty, request()).annotated()).isFalse();
        assertThat(DocxAnnotator.refusal(encrypted)).get().satisfies(refused -> {
            assertThat(refused.outcome()).isEqualTo(PdfAnnotator.Outcome.PROTECTED);
            assertThat(refused.reason()).isEqualTo(DocxAnnotator.PASSWORD);
        });
        assertThat(new DocxAnnotator().annotate(encrypted, request()).annotated()).isFalse();
    }

    @Test
    void theContentSaysWhatAFileIsNotItsName() throws IOException {
        assertThat(DocxAnnotator.kind(sample())).isEqualTo(DocxAnnotator.Kind.DOCX);
        assertThat(DocxAnnotator.kind(container("EncryptedPackage"))).isEqualTo(DocxAnnotator.Kind.PROTECTED);
        assertThat(DocxAnnotator.kind(container("WordDocument"))).isEqualTo(DocxAnnotator.Kind.OLD_WORD);
        assertThat(DocxAnnotator.kind(container("Workbook"))).isEqualTo(DocxAnnotator.Kind.OTHER);
        assertThat(DocxAnnotator.kind("%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(DocxAnnotator.Kind.OTHER);
        assertThat(DocxAnnotator.kind(new byte[0])).isEqualTo(DocxAnnotator.Kind.OTHER);
    }

    /** Für die Abnahme (nur mit {@code SCREENSHOTS_DIR}): das annotierte Beispiel als Datei. */
    @Test
    void writesTheSampleForReview() throws IOException {
        String shots = System.getenv("SCREENSHOTS_DIR");
        if (shots == null || shots.isBlank()) {
            return;
        }
        Files.write(Path.of(shots, "annotiert.docx"), new DocxAnnotator().annotate(sample(), request()).pdf());
    }
}
