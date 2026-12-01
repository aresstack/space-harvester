package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Angelo 30.11.2026: Dateianhänge gehen als Referenz; das Modell liest sie per Werkzeug vollständig, auch Excel, und
 * braucht dafür nie den Schalter „Schreiben“.
 */
class AttachmentChatToolsTest {

    @TempDir
    Path home;

    private static final AiChat.Tool NONE = new AiChat.Tool("nichts", "", null);
    private static final ChatToolset BASE = new ChatToolset() {
        @Override
        public List<AiChat.Tool> definitions() {
            return List.of(NONE);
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

    @Test
    void anExcelAttachmentIsReadCompletelyPieceByPiece() throws Exception {
        Path xlsx = home.resolve("bestand.xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(xlsx)) {
            Sheet sheet = book.createSheet("Bestand");
            for (int i = 1; i <= 3000; i++) {
                Row row = sheet.createRow(i - 1);
                row.createCell(0).setCellValue("Artikel " + i);
                row.createCell(1).setCellValue(i * 2);
            }
            book.write(out);
        }
        ChatToolset tools = new AttachmentChatTools(List.of(xlsx), null).attach(BASE);

        StringBuilder all = new StringBuilder();
        int from = 0;
        int calls = 0;
        while (calls < 50) {
            int start = from;
            String piece = ChatRoom.within(20_000, () -> tools.run(call(AttachmentChatTools.READ,
                    "{\"anhang\":\"bestand.xlsx\",\"ab\":" + start + "}")));
            assertThat(piece).startsWith("bestand.xlsx (Zeichen " + start + "–");
            all.append(piece);
            calls++;
            int at = piece.indexOf("… weiter mit ab=");
            if (at < 0) {
                break;
            }
            from = Integer.parseInt(piece.substring(at + "… weiter mit ab=".length()).strip());
        }
        assertThat(calls).isGreaterThan(1).isLessThan(50);
        assertThat(all.toString()).contains("Artikel 1\t").contains("Artikel 3000").contains("6000");
        assertThat(tools.run(call(AttachmentChatTools.SEARCH, "{\"suchbegriff\":\"Artikel 2999\"}")))
                .contains("bestand.xlsx").contains("Artikel 2999");
    }

    @Test
    void textFilesAreReadAndUnknownNamesListTheAttachments() throws Exception {
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag");
        ChatToolset tools = new AttachmentChatTools(List.of(notes), null).attach(BASE);

        assertThat(tools.run(call(AttachmentChatTools.READ, "{\"anhang\":\"notiz.txt\"}"))).contains("Termin Freitag");
        assertThat(tools.run(call(AttachmentChatTools.READ, "{\"anhang\":\"fehlt.pdf\"}")))
                .isEqualTo("Unbekannter Anhang \"fehlt.pdf\"; vorhanden: notiz.txt");
        assertThat(tools.run(call("nichts", "{}"))).isEqualTo("Basis");
        assertThat(tools.definitions()).extracting(AiChat.Tool::name)
                .containsExactly("nichts", AttachmentChatTools.READ, AttachmentChatTools.SEARCH);
    }

    @Test
    void imagesAreReadThroughTheVisionReader() throws Exception {
        Path png = Files.write(home.resolve("tafel.png"), new byte[] {1, 2, 3});
        List<Path> asked = new ArrayList<>();
        ChatToolset tools = new AttachmentChatTools(List.of(png), file -> {
            asked.add(file);
            return "Sprint-Ziele";
        }).attach(BASE);

        assertThat(tools.run(call(AttachmentChatTools.READ, "{\"anhang\":\"tafel.png\"}"))).contains("Sprint-Ziele");
        assertThat(asked).containsExactly(png);
    }

    @Test
    void theRulesNameTheFilesAndNeverAskForWriting() throws Exception {
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag");
        String rules = new AttachmentChatTools(List.of(notes), null).rules();

        assertThat(rules).contains("- notiz.txt").contains(AttachmentChatTools.READ)
                .contains("braucht weder den Schalter").doesNotContain("Termin Freitag");
    }

    /** Gleichnamige Dateien aus verschiedenen Ordnern bleiben beide lesbar, unter „Name“ und „Name (2)“. */
    @Test
    void sameNamedFilesGetDistinctLabels() throws Exception {
        Path old = Files.writeString(Files.createDirectories(home.resolve("alt")).resolve("bestand.txt"), "alt");
        Path fresh = Files.writeString(Files.createDirectories(home.resolve("neu")).resolve("bestand.txt"), "neu");
        ChatToolset tools = new AttachmentChatTools(List.of(old, fresh), null).attach(BASE);

        assertThat(AttachmentChatTools.withMarks("?", List.of(fresh), List.of(old)))
                .isEqualTo("?\n\n(Anhang: bestand.txt (2))");
        assertThat(tools.run(call(AttachmentChatTools.READ, "{\"anhang\":\"bestand.txt\"}"))).endsWith("alt");
        assertThat(tools.run(call(AttachmentChatTools.READ, "{\"anhang\":\"bestand.txt (2)\"}"))).endsWith("neu");
    }

    /** Ohne Platz in der Anfrage liefert die Suche die feste Meldung statt der Treffer. */
    @Test
    void searchHonoursTheRoomOfTheRequest() throws Exception {
        Path notes = Files.writeString(home.resolve("notiz.txt"), "Termin Freitag\nTermin Montag");
        ChatToolset tools = new AttachmentChatTools(List.of(notes), null).attach(BASE);

        assertThat(ChatRoom.within(0, () -> tools.run(call(AttachmentChatTools.SEARCH,
                "{\"suchbegriff\":\"Termin\"}")))).isEqualTo(ChatRoom.FULL);
    }

    @Test
    void withoutAttachmentsTheToolsetStaysAsItIs() {
        assertThat(new AttachmentChatTools(List.of(), null).attach(BASE)).isSameAs(BASE);
    }

    private static AiChat.ToolCall call(String name, String arguments) {
        return new AiChat.ToolCall("c1", name, arguments);
    }
}
