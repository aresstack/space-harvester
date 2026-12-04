package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.deck.DocumentTexts;
import com.aresstack.spaceharvester.application.recognition.TextRecognition;
import com.aresstack.spaceharvester.application.release.AiRelease;
import com.aresstack.spaceharvester.deck.editor.EditorSession;
import com.aresstack.spaceharvester.deck.editor.EditorSessions;
import com.aresstack.spaceharvester.deck.files.local.LocalDocumentStore;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Angelo 04.12.2026: Die Texterkennung startet von selbst, sobald der Text-Reiter zu sehen ist; das Öffnen der
 * Vorschau allein erkennt nichts. Der einzige Knopf ist der Kreispfeil zum Wiederholen.
 */
class TextRecognitionPaneTest {

    /** Erfundener Inhalt; echte Akten gehören nie ins Repository. */
    private static final String ANSWER = "<doctag><text><loc_50><loc_50><loc_450><loc_80>Bescheid über die "
            + "Verlängerung</text></doctag>";

    @TempDir
    Path root;

    private final AtomicInteger reads = new AtomicInteger();
    private Path scan;
    private EditorSession session;

    @BeforeEach
    void setUp() throws Exception {
        scan = root.resolve("scan.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            BufferedImage image = new BufferedImage(100, 140, BufferedImage.TYPE_INT_RGB);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.drawImage(LosslessFactory.createFromImage(document, image), 0, 0,
                        PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
            document.save(scan.toFile());
        }
        session = new EditorSessions(Runnable::run).open(new LocalDocumentStore(), scan.toString(), "scan.pdf");
    }

    @AfterEach
    void tearDown() throws Exception {
        DocumentTexts.recognition(null, null);
    }

    private void connect(boolean released) {
        TextRecognition.PageReader reader = new TextRecognition.PageReader() {
            @Override
            public String model() {
                return "ibm-granite/granite-docling-258M";
            }

            @Override
            public String read(byte[] png, BooleanSupplier cancelled) {
                reads.incrementAndGet();
                return ANSWER;
            }
        };
        DocumentTexts.recognition(new TextRecognition(root.resolve("erkannt"), () -> reader,
                Clock.fixed(Instant.parse("2026-12-04T10:00:00Z"), ZoneOffset.UTC)),
                AiRelease.ofSources(released ? "eakte"::equals : source -> false));
    }

    /** Ein Text-Reiter, dessen Sichtbarkeit der Test steuert (die Tests laufen ohne Bildschirm). */
    private static final class Pane extends TextRecognitionPane {

        private volatile boolean showing;

        Pane(Path file, EditorSession session) {
            super(new JTextArea(), file, "scan.pdf", "eakte", "/akte/scan.pdf", "E-Akte", session);
        }

        @Override
        public boolean isShowing() {
            return showing;
        }
    }

    private Pane pane() throws Exception {
        AtomicReference<Pane> created = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> created.set(new Pane(scan, session)));
        return created.get();
    }

    /** Wie das Umschalten auf den Text-Reiter: sichtbar geworden. */
    private static void show(Pane pane) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            pane.showing = true;
            pane.dispatchEvent(new HierarchyEvent(pane, HierarchyEvent.HIERARCHY_CHANGED, pane, null,
                    HierarchyEvent.SHOWING_CHANGED));
        });
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(50);
            SwingUtilities.invokeAndWait(() -> { });
        }
    }

    @Test
    void recognizesOnlyOnceTheTextTabIsShown() throws Exception {
        connect(true);
        Pane pane = pane();
        await(pane::barShown);

        assertThat(reads).as("nicht zu sehen: keine Erkennung").hasValue(0);
        assertThat(pane.actionText()).isEqualTo(TextRecognitionPane.START);

        show(pane);
        await(() -> pane.messageText().startsWith("Text aus der Texterkennung"));

        assertThat(reads).hasValue(1);
        assertThat(pane.messageText()).contains("granite-docling");
        assertThat(pane.actionText()).as("Kreispfeil wiederholt").isEqualTo(TextRecognitionPane.AGAIN);
    }

    @Test
    void withoutReleaseNothingStartsByItself() throws Exception {
        connect(false);
        Pane pane = pane();
        show(pane);
        await(pane::barShown);
        Thread.sleep(300);

        assertThat(reads).hasValue(0);
        assertThat(pane.running()).isFalse();
        assertThat(pane.messageText()).contains(TextRecognitionPane.NOT_RELEASED);
        assertThat(pane.actionText()).isEqualTo(TextRecognitionPane.RELEASE_AND_START);
    }

    @Test
    void releaseWithdrawnBeforeTheTabIsShownIsNotGrantedAgain() throws Exception {
        connect(true);
        Pane pane = pane();
        await(pane::barShown);
        connect(false);

        show(pane);
        Thread.sleep(300);

        assertThat(reads).as("von selbst nie freigeben").hasValue(0);
        assertThat(pane.running()).isFalse();
        assertThat(pane.messageText()).contains(TextRecognitionPane.NOT_RELEASED);
        assertThat(pane.actionText()).isEqualTo(TextRecognitionPane.RELEASE_AND_START);
    }
}
