package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Task 3, point 2: one line per entry, written at once, readable after a crash. */
class SessionLogTest {

    @TempDir
    Path folder;

    private static TestStep click(String name) {
        JsonObject action = new JsonObject();
        action.addProperty("name", "click");
        action.addProperty("selector", "internal:role=button[name=\"" + name + "\"i]");
        return TestStep.action("page@1", action);
    }

    @Test
    void everyEntryIsOnDiskAtOnceAndComesBackInOrder() throws IOException {
        Path file = folder.resolve("a" + SessionLog.EXTENSION);
        try (SessionLog log = SessionLog.open(file, 0, null)) {
            log.append(new SessionEntry.Started(1, "Testseite", "Kundin"));
            log.append(new SessionEntry.Action(2, click("Weiter")));
            assertEquals(2, Files.readAllLines(file).size(), "flushed with every entry, before closing");
            log.append(new SessionEntry.Feedback(3, false, "Die Summe 12,00 €"));
            log.append(new SessionEntry.Remark(4, 6, "Knopf reagiert langsam", true));
            log.append(new SessionEntry.Ended(7));
        }
        List<SessionEntry> entries = SessionLog.read(file);
        assertEquals(5, entries.size());
        assertInstanceOf(SessionEntry.Started.class, entries.get(0));
        assertEquals("Weiter", ((SessionEntry.Action) entries.get(1)).step().selector().replaceAll(".*name=\"|\"i]", ""));
        assertEquals(new SessionEntry.Feedback(3, false, "Die Summe 12,00 €"), entries.get(2));
        assertEquals(new SessionEntry.Remark(4, 6, "Knopf reagiert langsam", true), entries.get(3));
    }

    @Test
    void aSpokenRemarkWrittenLateStandsWhereItWasSaid() throws IOException {
        Path file = folder.resolve("spaet" + SessionLog.EXTENSION);
        SessionEntry.Remark spoken = new SessionEntry.Remark(3, 5, "Das dauert", true);
        try (SessionLog log = SessionLog.open(file, 0, null)) {
            log.append(new SessionEntry.Started(1, "Testseite", null));
            log.append(new SessionEntry.Action(2, click("Weiter")));
            log.append(new SessionEntry.Action(4, click("Senden")));
            log.append(new SessionEntry.Feedback(4, true, null)); // same time: stays after the action
            log.append(spoken); // recognized only now
            log.append(new SessionEntry.Ended(6));
        }
        List<SessionEntry> entries = SessionLog.read(file);
        assertEquals(List.of(1L, 2L, 3L, 4L, 4L, 6L), entries.stream().map(SessionEntry::at).toList());
        assertEquals(spoken, entries.get(2));
        assertInstanceOf(SessionEntry.Action.class, entries.get(3));
        assertInstanceOf(SessionEntry.Feedback.class, entries.get(4));
    }

    @Test
    void aLineCutOffByACrashIsLeftOutTheRestStaysReadable() throws IOException {
        Path file = folder.resolve("b" + SessionLog.EXTENSION);
        try (SessionLog log = SessionLog.open(file, 0, null)) {
            log.append(new SessionEntry.Started(1, "Testseite", null));
            log.append(new SessionEntry.Action(2, click("Weiter")));
        }
        Files.writeString(file, "{\"type\":\"action\",\"at\":3,\"st", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        assertEquals(2, SessionLog.read(file).size());
    }

    /** Review of #1845: cut off in the middle of an umlaut. */
    @Test
    void aLineCutOffInTheMiddleOfACharacterIsLeftOutToo() throws IOException {
        Path file = folder.resolve("e" + SessionLog.EXTENSION);
        try (SessionLog log = SessionLog.open(file, 0, null)) {
            log.append(new SessionEntry.Started(1, "Testseite", null));
        }
        byte[] cut = "{\"type\":\"remark\",\"at\":2,\"text\":\"Gr\u00fc".getBytes(StandardCharsets.UTF_8);
        Files.write(file, java.util.Arrays.copyOf(cut, cut.length - 1), StandardOpenOption.APPEND);
        assertEquals(1, SessionLog.read(file).size());
    }

    @Test
    void aBrokenLineInTheMiddleIsAnError() throws IOException {
        Path file = folder.resolve("c" + SessionLog.EXTENSION);
        Files.writeString(file, "{\"type\":\"start\",\"at\":1}\nkaputt\n{\"type\":\"end\",\"at\":2}\n");
        assertThrows(IOException.class, () -> SessionLog.read(file));
    }

    @Test
    void theNoticeOfALargeLogComesOnceFromTheSizeSet() throws IOException {
        Path file = folder.resolve("d" + SessionLog.EXTENSION);
        List<Long> heard = new ArrayList<>();
        try (SessionLog log = SessionLog.open(file, 200, heard::add)) {
            for (int i = 0; i < 10; i++) {
                log.append(new SessionEntry.Remark(i, i, "Bemerkung Nummer " + i, false));
            }
        }
        assertEquals(1, heard.size());
        assertEquals(Files.size(file) >= heard.get(0), true);
    }
}
