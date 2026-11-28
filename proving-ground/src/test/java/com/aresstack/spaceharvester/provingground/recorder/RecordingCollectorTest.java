package com.aresstack.spaceharvester.provingground.recorder;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** The recorder's events as Playwright 1.62 sends them (shape taken from a live recording). */
class RecordingCollectorTest {

    private static JsonObject event(String kind, String data) {
        return JsonParser.parseString("{\"event\":\"" + kind + "\",\"data\":" + data + ",\"code\":\"\"}")
                .getAsJsonObject();
    }

    private static String fill(String field, String text) {
        return "{\"pageGuid\":\"page@1\",\"action\":{\"name\":\"fill\",\"selector\":\"internal:role=textbox[name=\\\""
                + field + "\\\"i]\",\"signals\":[],\"text\":\"" + text + "\"},\"startTime\":1}";
    }

    @Test
    void typingIntoTwoFieldsInARowKeepsBoth() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(event("actionAdded", fill("Name", "A")), step -> false);
        collector.apply(event("actionUpdated", fill("Name", "Angelo")), step -> false);
        collector.apply(event("actionAdded", fill("Ort", "B")), step -> false);
        collector.apply(event("actionUpdated", fill("Ort", "Bonn")), step -> false);
        assertEquals(2, test.size());
        assertEquals("Angelo", test.step(0).text());
        assertEquals("Bonn", test.step(1).text());
    }

    @Test
    void aPasswordNeverReachesTheTestCase() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(event("actionAdded", fill("Passwort", "g")), step -> true);
        collector.apply(event("actionUpdated", fill("Passwort", "geheim")), step -> {
            throw new AssertionError("asked only for a new fill");
        });
        assertEquals(1, test.size());
        assertEquals("{{secret.Passwort}}", test.step(0).text());
    }

    @Test
    void withoutMaskingTheTextStays() {
        TestCase test = new TestCase("t");
        new RecordingCollector(test, false).apply(event("actionAdded", fill("Passwort", "geheim")), step -> true);
        assertEquals("geheim", test.step(0).text());
    }

    @Test
    void aSignalGoesToTheLastStepOfItsPage() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(event("actionAdded", "{\"pageGuid\":\"page@1\",\"action\":{\"name\":\"click\","
                + "\"selector\":\"internal:role=link[name=\\\"Hilfe\\\"i]\",\"signals\":[]}}"), step -> false);
        collector.apply(event("signalAdded", "{\"pageGuid\":\"page@1\",\"signal\":{\"name\":\"popup\","
                + "\"popupPageGuid\":\"page@2\"},\"timestamp\":5}"), step -> false);
        assertNotNull(test.step(0).signal("popup"));
        assertEquals("page@2", test.step(0).signal("popup").get("popupPageGuid").getAsString());
    }

    @Test
    void fieldNamesComeFromTheLocator() {
        assertEquals("Passwort", RecordingCollector.fieldName("internal:role=textbox[name=\"Passwort\"i]"));
        assertEquals("Kennwort_neu", RecordingCollector.fieldName("internal:label=\"Kennwort (neu)\"i"));
        assertEquals("password", RecordingCollector.fieldName("#pw"));
        assertEquals("password", RecordingCollector.fieldName(null));
    }

    @Test
    void typingBegunDuringAPauseNeverOverwritesAnEarlierStep() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(event("actionAdded", fill("Name", "Angelo")), true, step -> false);
        collector.apply(event("actionAdded", fill("Ort", "B")), false, step -> false);
        collector.apply(event("actionUpdated", fill("Ort", "Bonn")), true, step -> false);
        assertEquals(2, test.size());
        assertEquals("Angelo", test.step(0).text());
        assertEquals("Bonn", test.step(1).text());
    }

    /** Playwright's own Java code comes with each event and stays with the step; a password never reaches it. */
    @Test
    void playwrightsCodeIsKeptAndPasswordsAreMaskedInIt() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(withCode("actionAdded", fill("Name", "Angelo"),
                "page.getByLabel(\\\"Name\\\").fill(\\\"Angelo\\\");"), step -> false);
        collector.apply(withCode("actionAdded", fill("Passwort", "geheim"),
                "page.getByLabel(\\\"Passwort\\\").fill(\\\"geheim\\\");"), step -> true);
        assertEquals("page.getByLabel(\"Name\").fill(\"Angelo\");", test.step(0).code());
        assertEquals("page.getByLabel(\"Passwort\").fill(\"{{secret.Passwort}}\");", test.step(1).code());
        assertFalse(test.step(1).toJson().toString().contains("geheim"));
    }

    /** An event built field by field: the page state and Playwright's code as they come, no escaping by hand. */
    private static JsonObject recorded(String kind, String name, String selector, String text, String snapshot,
                                       String code) {
        JsonObject action = new JsonObject();
        action.addProperty("name", name);
        action.addProperty("selector", selector);
        action.add("signals", new com.google.gson.JsonArray());
        if (text != null) {
            action.addProperty("text", text);
        }
        if (snapshot != null) {
            action.addProperty("ariaSnapshot", snapshot);
        }
        JsonObject data = new JsonObject();
        data.addProperty("pageGuid", "page@1");
        data.add("action", action);
        JsonObject event = new JsonObject();
        event.addProperty("event", kind);
        event.add("data", data);
        event.addProperty("code", code);
        return event;
    }

    private static final String PASSWORD_FIELD = "internal:role=textbox[name=\"Passwort\"i]";

    /**
     * Versuch 0b: the page state of the actions after a password fill shows the field's value, a check of that state
     * (assertSnapshot) too, with digits as a pattern. Neither the state nor the check's code keeps any of it; the
     * check compares against the variable, a field without a password keeps its value.
     */
    @Test
    void aPasswordNeverStaysInThePageStateNorInASnapshotCheck() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(recorded("actionAdded", "fill", PASSWORD_FIELD, "Z", "- textbox \"Passwort\": Z",
                "page.getByLabel(\"Passwort\").fill(\"Z\");"), step -> true);
        collector.apply(recorded("actionUpdated", "fill", PASSWORD_FIELD, "Zebra-7319",
                "- textbox \"Passwort\" [active] [ref=e8]: Zebra-7319",
                "page.getByLabel(\"Passwort\").fill(\"Zebra-7319\");"), step -> false);
        collector.apply(recorded("actionAdded", "click", "internal:role=button", null,
                "- textbox \"Name\": Angelo\n- textbox \"Passwort\" [ref=e8]: Zebra-7319\n- button \"Speichern\"",
                "page.getByRole(AriaRole.BUTTON).click();"), step -> false);
        collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null,
                "- text: Passwort\n- textbox \"Passwort\": /Zebra-\\d+/",
                "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- text: Passwort\\n- textbox \\\"Passwort\\\":"
                        + " /Zebra-\\\\d+/\");"), step -> false);
        collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null,
                "- textbox \"Passwort\": \"Zebra-7319\"",
                "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- textbox \\\"Passwort\\\": \\\"Zebra-7319\\\"\");"),
                step -> false);

        assertEquals(4, test.size());
        test.steps().forEach(step -> assertFalse(step.toJson().toString().contains("Zebra"), step.toJson().toString()));
        assertNull(test.step(0).ariaSnapshot(), "taken while typing: not kept");
        assertEquals("- textbox \"Name\": Angelo\n- textbox \"Passwort\" [ref=e8]: \"{{secret.Passwort}}\"\n"
                + "- button \"Speichern\"", test.step(1).ariaSnapshot());
        assertEquals("- text: Passwort\n- textbox \"Passwort\": /.+/", test.step(2).ariaSnapshot());
        assertEquals("assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- text: Passwort\\n- textbox"
                + " \\\"Passwort\\\": /.+/\");", test.step(2).code());
        assertEquals("- textbox \"Passwort\": /.+/", test.step(3).ariaSnapshot());
        assertTrue(test.step(3).code().contains("/.+/"), test.step(3).code());
    }

    @Test
    void withoutAPasswordThePageStateStaysAsRecorded() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = new RecordingCollector(test, true);
        collector.apply(recorded("actionAdded", "fill", "internal:role=textbox[name=\"Name\"i]", "Zebra-7319",
                "- textbox \"Name\": Zebra-7319", "page.getByLabel(\"Name\").fill(\"Zebra-7319\");"), step -> false);
        collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null, "- textbox \"Name\": /Zebra-\\d+/",
                "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- textbox \\\"Name\\\": /Zebra-\\\\d+/\");"),
                step -> false);
        assertEquals("- textbox \"Name\": Zebra-7319", test.step(0).ariaSnapshot());
        assertEquals("- textbox \"Name\": /Zebra-\\d+/", test.step(1).ariaSnapshot());
        assertTrue(test.step(1).code().contains("/Zebra-\\\\d+/"), test.step(1).code());
    }

    private static JsonObject withCode(String kind, String data, String code) {
        return JsonParser.parseString("{\"event\":\"" + kind + "\",\"data\":" + data + ",\"code\":\"" + code
                + "\"}").getAsJsonObject();
    }
}
