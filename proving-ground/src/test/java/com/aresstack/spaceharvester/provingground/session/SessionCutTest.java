package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Task 3, point 6: a section of the log becomes a test case; its feedback and remarks are shown next to it. */
class SessionCutTest {

    private static TestStep fill(String text) {
        JsonObject action = new JsonObject();
        action.addProperty("name", "fill");
        action.addProperty("selector", "#suche");
        action.addProperty("text", text);
        return TestStep.action("page@1", action);
    }

    @Test
    void theLastReportOfAStepCountsAtItsFirstPlace() {
        TestStep first = fill("Ap");
        TestStep other = fill("x");
        List<SessionEntry> entries = List.of(new SessionEntry.Started(1, "Testseite", null),
                new SessionEntry.Action(2, first), new SessionEntry.Action(3, other),
                new SessionEntry.Feedback(4, true, null), new SessionEntry.Action(5, first.withText("Apfel")),
                new SessionEntry.Remark(6, 7, "gut", false), new SessionEntry.Ended(8));
        TestCase cut = SessionCut.testCase("Abschnitt", entries, 1, 5);
        assertEquals(2, cut.size());
        assertEquals("Apfel", cut.step(0).text());
        assertEquals("x", cut.step(1).text());
        assertEquals(List.of(entries.get(3), entries.get(5)), SessionCut.notes(entries, 1, 5));
        assertEquals(1, SessionCut.testCase("Teil", entries, 3, 4).size());
    }

    @Test
    void aSectionInTheMiddleOpensTheAddressItsPageShowedBefore() {
        TestStep search = fill("Apfel");
        TestStep next = fill("Birne");
        List<SessionEntry> entries = List.of(
                new SessionEntry.Action(1, TestStep.navigate("page@1", "http://127.0.0.1/start"), "http://127.0.0.1/start"),
                new SessionEntry.Action(2, search, "http://127.0.0.1/suche"),
                new SessionEntry.Action(3, next, "http://127.0.0.1/ergebnis"));
        TestCase cut = SessionCut.testCase("Mitte", entries, 2, 2);
        assertEquals(2, cut.size());
        assertEquals("navigate", cut.step(0).name());
        assertEquals("http://127.0.0.1/suche", cut.step(0).url());
        assertEquals("page@1", cut.step(0).pageGuid());
        assertEquals("Birne", cut.step(1).text());
        assertEquals(1, SessionCut.testCase("Anfang", entries, 0, 1).steps().stream()
                .filter(step -> "navigate".equals(step.name())).count(), "begins with its own navigate");
    }

    @Test
    void notesBelongToASectionByTheirTime() {
        List<SessionEntry> entries = List.of(new SessionEntry.Started(1, "Testseite", null),
                new SessionEntry.Remark(5, 12, "über den Anfang hinweg gesprochen", true),
                new SessionEntry.Action(10, fill("A")),
                new SessionEntry.Feedback(15, false, "mehr Treffer"),
                new SessionEntry.Action(20, fill("B")),
                new SessionEntry.Remark(21, 22, "danach", false),
                new SessionEntry.Feedback(25, true, null),
                new SessionEntry.Remark(3, 4, "davor", false));
        assertEquals(List.of(entries.get(1), entries.get(3)), SessionCut.notes(entries, 2, 4),
                "a remark whose span meets the section counts, one before or after does not");
    }
}
