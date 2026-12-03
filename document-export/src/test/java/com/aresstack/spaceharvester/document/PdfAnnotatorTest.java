package com.aresstack.spaceharvester.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationHighlight;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnderline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Der annotierte Export gegen erzeugte PDFs; alle Texte erfunden. */
class PdfAnnotatorTest {

    private static final float LEFT = 72f;
    private static final float TOP = 760f;
    private static final float LINE = 18f;
    private static final float SIZE = 12f;
    private static final Pattern FUNDS = Pattern.compile("(?i)durchlaufende[n]?\\s+Geld(?:er|ern)");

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

    private static byte[] pdf(List<List<String>> pages) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (List<String> lines : pages) {
                PDPage page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    float y = TOP;
                    for (String line : lines) {
                        stream.beginText();
                        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), SIZE);
                        stream.newLineAtOffset(LEFT, y);
                        stream.showText(line);
                        stream.endText();
                        y -= LINE;
                    }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] sample() throws IOException {
        return pdf(List.of(
                List.of("Hafenamt Nordkai, Vermerk zur Kasse",
                        "Die Bewirtschafternummer lautet 4711 0815.",
                        "Es handelt sich um durchlaufende Gelder der Werft."),
                List.of("Die Frist endet mit Ablauf des Haushaltsjahres",
                        "und wurde einmal verlaengert.",
                        "Fuer das zweite Konto fallen keine durchlaufenden Gelder an.")));
    }

    private static PdfAnnotator.Request request() {
        return new PdfAnnotator.Request("Vermerk Nordkai.pdf", List.of(
                new PdfAnnotator.Fact("Bewirtschafternummer", "47110815", "ausdrücklich",
                        "Die Bewirtschafternummer lautet 4711 0815.", PdfAnnotator.Tone.EXPLICIT, ""),
                new PdfAnnotator.Fact("Fristende", "31.12.2026", "abgeleitet",
                        "Die Frist endet mit Ablauf des Haushaltsjahres und wurde einmal verlaengert.",
                        PdfAnnotator.Tone.DERIVED, "aus dem Haushaltsjahr berechnet"),
                new PdfAnnotator.Fact("Verlängerung", "einmal", "ausdrücklich",
                        "Die Frist endet mit Ablauf des Haushaltsjahres und wurde einmal verlaengert.",
                        PdfAnnotator.Tone.EXPLICIT, ""),
                new PdfAnnotator.Fact("Objektkonto", "0099", "ausdrücklich", "Objektkonto 0099 der Reederei",
                        PdfAnnotator.Tone.EXPLICIT, "")),
                KEYWORDS, List.of("Kassenzeichen: nicht gefunden"),
                List.of("Nur die Mustersuche ist gelaufen."));
    }

    private static List<PDAnnotation> annotations(PDDocument document, int page) throws IOException {
        return document.getPage(page).getAnnotations();
    }

    @Test
    void underlinesFactsAtTheirPlaceWithTheValueAsComment() throws IOException {
        PdfAnnotator.Result result = new PdfAnnotator().annotate(sample(), request());

        assertThat(result.outcome()).isEqualTo(PdfAnnotator.Outcome.ANNOTATED);
        assertThat(result.placed()).isEqualTo(3);
        assertThat(result.unplaced()).isEqualTo(1);
        try (PDDocument document = Loader.loadPDF(result.pdf())) {
            List<PDAnnotationUnderline> first = annotations(document, 0).stream()
                    .filter(PDAnnotationUnderline.class::isInstance).map(PDAnnotationUnderline.class::cast).toList();
            assertThat(first).hasSize(1);
            PDAnnotationUnderline number = first.get(0);
            assertThat(number.getContents()).isEqualTo("Bewirtschafternummer: 47110815 (ausdrücklich)");
            assertThat(number.getTitlePopup()).isEqualTo(PdfAnnotator.AUTHOR);
            assertThat(number.getAppearance()).as("gezeichnet, nicht nur beschrieben").isNotNull();
            // Die Unterstreichung liegt auf der zweiten Zeile der ersten Seite, nicht auf der ersten oder dritten.
            PDRectangle box = number.getRectangle();
            float baseline = TOP - LINE;
            assertThat(box.getLowerLeftY()).isLessThan(baseline).isGreaterThan(baseline - LINE);
            assertThat(box.getUpperRightY()).isGreaterThan(baseline).isLessThan(baseline + LINE);
            assertThat(box.getLowerLeftX()).isBetween(LEFT - 1f, LEFT + 1f);
        }
    }

    @Test
    void factsOfTheSamePlaceShareOneCommentAndAPlaceOverTwoLinesGetsTwoQuads() throws IOException {
        PdfAnnotator.Result result = new PdfAnnotator().annotate(sample(), request());

        try (PDDocument document = Loader.loadPDF(result.pdf())) {
            List<PDAnnotationUnderline> second = annotations(document, 1).stream()
                    .filter(PDAnnotationUnderline.class::isInstance).map(PDAnnotationUnderline.class::cast).toList();
            assertThat(second).hasSize(1);
            PDAnnotationUnderline deadline = second.get(0);
            assertThat(deadline.getContents()).isEqualTo("Fristende: 31.12.2026 (abgeleitet), aus dem Haushaltsjahr "
                    + "berechnet\nVerlängerung: einmal (ausdrücklich)");
            assertThat(deadline.getQuadPoints()).as("je Zeile ein Viereck").hasSize(16);
            assertThat(deadline.getColor().getComponents())
                    .containsExactly(PdfAnnotator.Tone.DERIVED.color().getRGBColorComponents(null));
        }
    }

    @Test
    void aRepeatedExcerptIsUnderlinedWhereTheAnalysisFoundItAndNeverGuessed() throws IOException {
        byte[] repeated = pdf(List.of(
                List.of("Eine Frist bis 31.12.2026 wurde nicht gewaehrt.",
                        "Antrag der Werft vom Fruehjahr",
                        "Es gilt die Frist bis 31.12.2026 fuer das Konto.")));
        PdfAnnotator.Fact second = new PdfAnnotator.Fact("Fristende", "31.12.2026", "ausdrücklich",
                "Frist bis 31.12.2026", PdfAnnotator.Tone.EXPLICIT, "", new PdfAnnotator.Occurrence(2, 2));
        PdfAnnotator.Fact unknown = new PdfAnnotator.Fact("Verlängerung", "bis 31.12.2026", "ausdrücklich",
                "Frist bis 31.12.2026", PdfAnnotator.Tone.EXPLICIT, "");
        PdfAnnotator.Fact otherCount = new PdfAnnotator.Fact("Stichtag", "31.12.2026", "ausdrücklich",
                "Frist bis 31.12.2026", PdfAnnotator.Tone.EXPLICIT, "", new PdfAnnotator.Occurrence(1, 3));

        PdfAnnotator.Result result = new PdfAnnotator().annotate(repeated,
                new PdfAnnotator.Request("Vermerk", List.of(second, unknown, otherCount), text -> List.of(),
                        List.of(), List.of()));

        assertThat(result.placed()).isEqualTo(1);
        assertThat(result.unplaced()).as("ohne sichere Stelle nur auf der Analyseseite").isEqualTo(2);
        try (PDDocument document = Loader.loadPDF(result.pdf())) {
            List<PDAnnotationUnderline> lines = annotations(document, 0).stream()
                    .filter(PDAnnotationUnderline.class::isInstance).map(PDAnnotationUnderline.class::cast).toList();
            assertThat(lines).singleElement().satisfies(line -> {
                assertThat(line.getContents()).isEqualTo("Fristende: 31.12.2026 (ausdrücklich)");
                // Dritte Zeile, nicht die verneinte erste.
                float baseline = TOP - 2 * LINE;
                assertThat(line.getRectangle().getLowerLeftY()).isLessThan(baseline).isGreaterThan(baseline - LINE);
            });
            String sheet = new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
            assertThat(sheet).contains(PdfAnnotator.UNPLACED_TITLE)
                    .contains("Verlängerung: bis 31.12.2026 (ausdrücklich) „Frist bis 31.12.2026“ "
                            + PdfAnnotator.AMBIGUOUS)
                    .contains("Stichtag: 31.12.2026 (ausdrücklich) „Frist bis 31.12.2026“ "
                            + PdfAnnotator.AMBIGUOUS);
        }
    }

    @Test
    void marksEveryKeywordAndANegatedOneInAnotherColour() throws IOException {
        PdfAnnotator.Result result = new PdfAnnotator().annotate(sample(), request());

        assertThat(result.keywords()).isEqualTo(1);
        assertThat(result.negated()).isEqualTo(1);
        try (PDDocument document = Loader.loadPDF(result.pdf())) {
            PDAnnotationTextMarkup plain = annotations(document, 0).stream()
                    .filter(PDAnnotationHighlight.class::isInstance).map(PDAnnotationTextMarkup.class::cast)
                    .findFirst().orElseThrow();
            assertThat(plain.getContents()).isEqualTo("Schlagwort: durchlaufende Gelder");
            assertThat(plain.getColor().getComponents())
                    .containsExactly(PdfAnnotator.Tone.KEYWORD.color().getRGBColorComponents(null));
            PDAnnotationTextMarkup negated = annotations(document, 1).stream()
                    .filter(PDAnnotationHighlight.class::isInstance).map(PDAnnotationTextMarkup.class::cast)
                    .findFirst().orElseThrow();
            assertThat(negated.getContents()).isEqualTo("Schlagwort: durchlaufende Gelder (hier verneint)");
            assertThat(negated.getColor().getComponents())
                    .containsExactly(PdfAnnotator.Tone.NEGATED.color().getRGBColorComponents(null));
            // Der Textmarker deckt nur das Schlagwort, nicht die ganze Zeile.
            assertThat(plain.getRectangle().getLowerLeftX()).isGreaterThan(LEFT + 100f);
        }
    }

    @Test
    void appendsTheAnalysisPageAtTheEndWithJumpsAndOpenPoints() throws IOException {
        PdfAnnotator.Result result = new PdfAnnotator().annotate(sample(), request());
        // Muster für die Abnahme (nur mit SCREENSHOTS_DIR): das annotierte PDF mit der Analyseseite.
        String shots = System.getenv("SCREENSHOTS_DIR");
        if (shots != null && !shots.isBlank()) {
            java.nio.file.Files.createDirectories(java.nio.file.Path.of(shots));
            java.nio.file.Files.write(java.nio.file.Path.of(shots, "annotiert.pdf"), result.pdf());
        }

        try (PDDocument document = Loader.loadPDF(result.pdf())) {
            assertThat(document.getNumberOfPages()).as("zwei Seiten des Originals, dann die Analyse").isEqualTo(3);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setStartPage(3);
            stripper.setEndPage(3);
            String page = stripper.getText(document).replaceAll("\\s+", " ");
            assertThat(page).contains(PdfAnnotator.ANALYSIS_TITLE).contains("Vermerk Nordkai.pdf")
                    .contains("Experimentell, nicht fachlich geprüft")
                    .contains(PdfAnnotator.LEGEND_EXPLICIT, PdfAnnotator.LEGEND_DERIVED, PdfAnnotator.LEGEND_CONFLICT)
                    .contains(PdfAnnotator.FACTS_TITLE)
                    .contains("Bewirtschafternummer: 47110815 (ausdrücklich)").contains("Seite 1")
                    .contains("Fristende: 31.12.2026 (abgeleitet)").contains("Seite 2")
                    .contains(PdfAnnotator.UNPLACED_TITLE).contains("Objektkonto: 0099 (ausdrücklich)")
                    .contains("„Objektkonto 0099 der Reederei“")
                    .contains(PdfAnnotator.OPEN_TITLE).contains("Kassenzeichen: nicht gefunden")
                    .contains(PdfAnnotator.KEYWORDS_TITLE)
                    .contains("durchlaufende Gelder, verneint auf Seite 2")
                    .contains(PdfAnnotator.HINTS_TITLE).contains("Nur die Mustersuche ist gelaufen.");
            assertThat(page.indexOf(PdfAnnotator.FACTS_TITLE)).isLessThan(page.indexOf(PdfAnnotator.UNPLACED_TITLE));
            List<PDAnnotationLink> links = annotations(document, 2).stream()
                    .filter(PDAnnotationLink.class::isInstance).map(PDAnnotationLink.class::cast).toList();
            assertThat(links).as("je festgestellter Angabe ein Sprung, dazu einer je Schlagwort").hasSize(4);
            PDPageXYZDestination keyword =
                    (PDPageXYZDestination) ((PDActionGoTo) links.get(3).getAction()).getDestination();
            assertThat(document.getPages().indexOf(keyword.getPage())).as("zur ersten, nicht verneinten Stelle")
                    .isZero();
            PDPageXYZDestination target =
                    (PDPageXYZDestination) ((PDActionGoTo) links.get(1).getAction()).getDestination();
            assertThat(document.getPages().indexOf(target.getPage())).isEqualTo(1);
        }
    }

    @Test
    void keepsTheOriginalPagesUntouched() throws IOException {
        byte[] original = sample();
        PdfAnnotator.Result result = new PdfAnnotator().annotate(original, request());

        try (PDDocument before = Loader.loadPDF(original); PDDocument after = Loader.loadPDF(result.pdf())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(2);
            assertThat(stripper.getText(after)).isEqualTo(stripper.getText(before));
            assertThat(annotations(before, 0)).isEmpty();
        }
    }

    @Test
    void aPdfWithoutTextIsNotChangedAndSaysWhy() throws IOException {
        byte[] scan;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.addRect(100, 100, 200, 300);
                stream.fill();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            scan = out.toByteArray();
        }

        PdfAnnotator.Result result = new PdfAnnotator().annotate(scan, request());

        assertThat(result.outcome()).isEqualTo(PdfAnnotator.Outcome.NO_TEXT);
        assertThat(result.pdf()).isEmpty();
        assertThat(result.reason()).as("Angelo, 03.12.2026: nur die Meldung, zuerst die Texterkennung")
                .isEqualTo(PdfAnnotator.NO_TEXT).contains("keinen Text").contains("Texterkennung (OCR)");
        assertThat(PdfAnnotator.refusal(scan)).map(PdfAnnotator.Result::outcome)
                .contains(PdfAnnotator.Outcome.NO_TEXT);
        assertThat(PdfAnnotator.refusal(sample())).isEmpty();
    }

    @Test
    void aProtectedPdfIsNotChanged() throws IOException {
        byte[] locked;
        try (PDDocument document = Loader.loadPDF(sample())) {
            document.protect(new StandardProtectionPolicy("eigner", "", new AccessPermission()));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            locked = out.toByteArray();
        }

        PdfAnnotator.Result result = new PdfAnnotator().annotate(locked, request());

        assertThat(result.outcome()).isEqualTo(PdfAnnotator.Outcome.PROTECTED);
        assertThat(result.pdf()).isEmpty();
        assertThat(result.reason()).contains("geschützt");
        assertThat(PdfAnnotator.refusal(locked)).map(PdfAnnotator.Result::outcome)
                .contains(PdfAnnotator.Outcome.PROTECTED);
    }

    @Test
    void locatesEveryOccurrenceTolerantOfLineBreaksAndCase() {
        String text = "Durchlaufende\nGelder hier, dann durchlaufende   gelder dort.";

        List<int[]> all = PassageLocator.locateAll(text, "durchlaufende Gelder");

        assertThat(all).hasSize(2);
        assertThat(text.substring(all.get(0)[0], all.get(0)[1])).isEqualTo("Durchlaufende\nGelder");
        assertThat(PassageLocator.locate(text, "gibt es nicht", -1, -1)).isNull();
        assertThat(PassageLocator.locate(text, "", 3, 9)).containsExactly(3, 9);
    }
}
