package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Angelo 03.12.2026: Elemente aus den Bäumen des Command Deck sind virtuelle Dateianhänge. Es gibt keine Datei; das
 * Modell liest sie mit denselben Werkzeugen wie Dateianhänge, den Text liefert die Textansicht des Bereichs, erst wenn
 * er gebraucht wird.
 */
class VirtualAttachmentsTest {

    private static final ChatToolset BASE = new ChatToolset() {
        @Override
        public List<AiChat.Tool> definitions() {
            return List.of();
        }

        @Override
        public String run(AiChat.ToolCall call) {
            return "Basis";
        }

        @Override
        public String describe(AiChat.ToolCall call) {
            return "Basis";
        }
    };

    /** Angelo 04.12.2026: Was der Baum über das Element weiß (Mappen darüber, Angaben), steht vor dem Text. */
    @Test
    void whatTheTreeKnowsStandsBeforeTheTextAlsoWhenReadingFails() {
        VirtualAttachments.Item letter = new VirtualAttachments.Item("Bescheid.pdf", "E-Akte", "/akte/b/Bescheid.pdf",
                () -> "Text", null, "Pfad: Akte 0815 \u203A Bescheid.pdf\n");
        assertThat(VirtualAttachments.read(letter))
                .isEqualTo("Pfad: Akte 0815 \u203A Bescheid.pdf\n\nText des Dokuments:\nText");
        VirtualAttachments.Item broken = new VirtualAttachments.Item("Bescheid.pdf", "E-Akte", "/akte/b/Bescheid.pdf",
                () -> {
                    throw new java.io.IOException("Sitzung abgelaufen");
                }, null, "Pfad: Akte 0815");
        assertThat(VirtualAttachments.read(broken)).startsWith("Pfad: Akte 0815").endsWith("Sitzung abgelaufen)");
        assertThat(VirtualAttachments.read(new VirtualAttachments.Item("a.txt", "FTP", "a", () -> "nur Text")))
                .isEqualTo("nur Text");
    }

    @Test
    void aDeckItemIsReadLikeAnAttachmentWithTheTextOfItsTextView() {
        AtomicInteger reads = new AtomicInteger();
        VirtualAttachments.Item letter = new VirtualAttachments.Item("Bescheid.pdf", "E-Akte", "/akte/a/Bescheid.pdf",
                () -> {
                    reads.incrementAndGet();
                    return "Widerspruchsfrist: ein Monat ab Zustellung.";
                });
        Path file = VirtualAttachments.register(letter);
        assertThat(Files.exists(file)).isFalse();
        assertThat(file.getFileName().toString()).isEqualTo("Bescheid.pdf");
        assertThat(reads).hasValue(0); // gelesen wird erst auf Anforderung des Modells

        AttachmentChatTools attachments = new AttachmentChatTools(List.of(file), null);
        assertThat(attachments.rules()).contains("- Bescheid.pdf").doesNotContain("/akte/");
        ChatToolset tools = attachments.attach(BASE);
        String read = tools.run(new AiChat.ToolCall("1", AttachmentChatTools.READ, "{\"anhang\":\"Bescheid.pdf\"}"));
        String found = tools.run(new AiChat.ToolCall("2", AttachmentChatTools.SEARCH,
                "{\"suchbegriff\":\"Widerspruchsfrist\"}"));

        assertThat(read).contains("Widerspruchsfrist: ein Monat ab Zustellung.");
        assertThat(found).contains("Bescheid.pdf, Absatz 1");
        assertThat(reads).hasValue(1);
        assertThat(AttachmentChatTools.withMarks("Welche Frist?", List.of(file)))
                .endsWith(AttachmentChatTools.MARK + "Bescheid.pdf)");
    }

    @Test
    void theSameItemKeepsItsAddressAndNamesakesFromOtherFoldersDoNot() {
        Path first = VirtualAttachments.register(new VirtualAttachments.Item("Antrag.docx", "E-Akte", "/a/Antrag.docx",
                () -> ""));
        Path again = VirtualAttachments.register(new VirtualAttachments.Item("Antrag.docx", "E-Akte",
                "/a/Antrag.docx", () -> ""));
        Path other = VirtualAttachments.register(new VirtualAttachments.Item("Antrag.docx", "E-Akte",
                "/b/Antrag.docx", () -> ""));
        assertThat(again).isEqualTo(first);
        assertThat(other).isNotEqualTo(first);
        assertThat(AttachmentChatTools.labels(List.of(first, other)).values())
                .containsExactly("Antrag.docx", "Antrag.docx (2)");
        assertThat(VirtualAttachments.isVirtual(first)).isTrue();
        assertThat(VirtualAttachments.isVirtual(first.resolveSibling("fremd.txt"))).isFalse();
    }

    /** Zwei FTP-Verbindungen mit demselben Member: getrennte Anhänge, keiner liest den Text des anderen. */
    @Test
    void theSameAddressOnTwoConnectionsStaysTwoAttachments() {
        Object north = new Object();
        Object south = new Object();
        Path first = VirtualAttachments.register(new VirtualAttachments.Item("PGM01.cbl", "FTP", "'HLQ.SRC(PGM01)'",
                () -> "Nord", north));
        Path second = VirtualAttachments.register(new VirtualAttachments.Item("PGM01.cbl", "FTP", "'HLQ.SRC(PGM01)'",
                () -> "Süd", south));
        assertThat(second).isNotEqualTo(first);
        assertThat(VirtualAttachments.read(VirtualAttachments.item(first).orElseThrow())).isEqualTo("Nord");
        assertThat(VirtualAttachments.read(VirtualAttachments.item(second).orElseThrow())).isEqualTo("Süd");
    }

    @Test
    void aFailedReadTellsTheModelWhyInsteadOfFailingTheTurn() {
        Path file = VirtualAttachments.register(new VirtualAttachments.Item("PGM01.cbl", "FTP", "'HLQ.SRC(PGM01)'",
                () -> {
                    throw new java.io.IOException("Keine Verbindung");
                }));
        String read = new AttachmentChatTools(List.of(file), null).attach(BASE)
                .run(new AiChat.ToolCall("1", AttachmentChatTools.READ, "{\"anhang\":\"PGM01.cbl\"}"));
        assertThat(read).contains("nicht lesbar aus FTP: Keine Verbindung");
    }

    @Test
    void namesBecomeUsableFileNames() {
        assertThat(VirtualAttachments.fileName("A/B:C?.txt")).isEqualTo("A_B_C_.txt");
        assertThat(VirtualAttachments.fileName("  ")).isEqualTo("_");
    }
}
