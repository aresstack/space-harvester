package com.aresstack.spaceharvester.provingground.recorder;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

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
                "- textbox \"Name\": Bea\n- textbox \"Passwort\" [ref=e8]: Zebra-7319\n- button \"Speichern\"",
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
        assertEquals("- textbox \"Name\": Bea\n- textbox \"Passwort\" [ref=e8]: \"{{secret.Passwort}}\"\n"
                + "- button \"Speichern\"", test.step(1).ariaSnapshot());
        assertEquals("- text: Passwort\n- textbox \"Passwort\": /.+/", test.step(2).ariaSnapshot());
        assertEquals("assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- text: Passwort\\n- textbox"
                + " \\\"Passwort\\\": /.+/\");", test.step(2).code());
        assertEquals("- textbox \"Passwort\": /.+/", test.step(3).ariaSnapshot());
        assertTrue(test.step(3).code().contains("/.+/"), test.step(3).code());
    }

    /** The collector after a password fill of „Zebra-7319“, with what it tells into {@code notices}. */
    private static RecordingCollector afterPassword(TestCase test, List<String> notices) {
        RecordingCollector collector = new RecordingCollector(test, true, notices::add);
        collector.apply(recorded("actionAdded", "fill", PASSWORD_FIELD, "Zebra-7319", null,
                "page.getByLabel(\"Passwort\").fill(\"Zebra-7319\");"), step -> true);
        return collector;
    }

    /** Review of #1836, point 1: the password in a name (heading, cell with ": " in it, button), also as pattern. */
    @Test
    void aPasswordInANameIsReplacedToo() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices);
        collector.apply(recorded("actionAdded", "click", "internal:role=button", null, String.join("\n",
                "- heading \"Zebra-7319\" [level=1] [ref=e2]",
                "- 'cell \"Code: Zebra-7319\" [ref=e3]'",
                "- button \"Zebra-7319\" [ref=e4]",
                "- 'link \"Hilfe: mehr\" [ref=e5]':",
                "  - /url: /hilfe"), "page.getByRole(AriaRole.BUTTON).click();"), step -> false);
        collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null, String.join("\n",
                "- heading /Zebra-\\d+/ [level=1]",
                "- 'cell /Code: Zebra-\\d+/'",
                "- button \"Zebra-7319\""), "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"x\");"),
                step -> false);
        assertEquals(List.of(), notices);
        // a key with "{" is quoted, as Playwright quotes it (yamlEscapeKeyIfNeeded)
        assertEquals(String.join("\n",
                "- 'heading \"{{secret.Passwort}}\" [level=1] [ref=e2]'",
                "- 'cell \"Code: {{secret.Passwort}}\" [ref=e3]'",
                "- 'button \"{{secret.Passwort}}\" [ref=e4]'",
                "- 'link \"Hilfe: mehr\" [ref=e5]':",
                "  - /url: /hilfe"), test.step(1).ariaSnapshot());
        assertEquals(String.join("\n",
                "- heading /.+/ [level=1]",
                "- 'cell /Code: .+/'",
                "- button /.+/"), test.step(2).ariaSnapshot());
        test.steps().forEach(step -> assertFalse(step.toJson().toString().contains("Zebra"), step.toJson().toString()));
    }

    /** Review of #1836, point 2: the same password typed again into a normal field gets the variable as well. */
    @Test
    void thePasswordTypedAgainIntoANormalFieldBecomesTheVariable() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices);
        collector.apply(recorded("actionAdded", "fill", "internal:role=textbox[name=\"Wiederholung\"i]", "Zebra-7319",
                null, "page.getByLabel(\"Wiederholung\").fill(\"Zebra-7319\");"), step -> false);
        assertEquals("{{secret.Passwort}}", test.step(1).text());
        assertEquals("page.getByLabel(\"Wiederholung\").fill(\"{{secret.Passwort}}\");", test.step(1).code());
        assertEquals(List.of(RecordingCollector.replaced(2)), notices, "the replacement changes the test: named");
    }

    /**
     * 29.11., rule 3 by chance: PIN „1234“, later the quantity „1234“ typed (and typed on, merged by Playwright) and
     * expected. Each replaced step is named once, without the value.
     */
    @Test
    void aTextReplacedByChanceIsNamed() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices, "1234");
        JsonObject quantity = recorded("actionAdded", "fill", "internal:role=textbox[name=\"Menge\"i]", "1234", null,
                "page.getByLabel(\"Menge\").fill(\"1234\");");
        collector.apply(quantity, step -> false);
        JsonObject again = quantity.deepCopy();
        again.addProperty("event", "actionUpdated");
        collector.apply(again, step -> false);
        JsonObject expected = recorded("actionAdded", "assertValue", "#menge", null, null,
                "assertThat(page.locator(\"#menge\")).hasValue(\"1234\");");
        expected.getAsJsonObject("data").getAsJsonObject("action").addProperty("value", "1234");
        collector.apply(expected, step -> false);
        assertEquals("{{secret.Passwort}}", test.step(1).text());
        assertEquals("{{secret.Passwort}}", test.step(2).value());
        assertEquals(List.of(RecordingCollector.replaced(2), RecordingCollector.replaced(3)), notices);
        notices.forEach(notice -> assertFalse(notice.contains("1234"), notice));
    }

    /**
     * Review of #1836, point 3, the safeguard while recording: a form the replacement deliberately does not know (a
     * line outside Playwright's „- key: value“, as YAML would continue a text) stays after replacing. The check is not
     * taken over and the notice says so without the value; a page state that is only shown goes, the step stays.
     */
    @Test
    void whatTheReplacementMissesIsNeverStoredSilently() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices);
        String unknown = "- paragraph: Anfang\n    Zebra-7319";
        collector.apply(recorded("actionAdded", "click", "internal:role=button", null, unknown,
                "page.getByRole(AriaRole.BUTTON).click();"), step -> false);
        assertEquals(2, test.size());
        assertNull(test.step(1).ariaSnapshot(), "the shown page state goes");
        assertEquals(List.of(), notices);

        TestStep dropped = collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null, unknown,
                "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"x\");"), step -> false);
        assertNull(dropped);
        assertEquals(2, test.size(), "the check is not taken over");
        assertEquals(List.of(RecordingCollector.CHECK_NOT_TAKEN), notices);
        assertFalse(notices.get(0).contains("Zebra"));
        test.steps().forEach(step -> assertFalse(step.toJson().toString().contains("Zebra"), step.toJson().toString()));
    }

    /** The collector after a password fill of {@code password}, with what it tells into {@code notices}. */
    private static RecordingCollector afterPassword(TestCase test, List<String> notices, String password) {
        RecordingCollector collector = new RecordingCollector(test, true, notices::add);
        collector.apply(recorded("actionAdded", "fill", PASSWORD_FIELD, password, null,
                "page.getByLabel(\"Passwort\").fill(" + TestStep.javaString(password) + ");"), step -> true);
        return collector;
    }

    private static JsonObject navigate(String url) {
        JsonObject event = recorded("actionAdded", "navigate", null, null, null,
                "page.navigate(" + TestStep.javaString(url) + ");");
        event.getAsJsonObject("data").getAsJsonObject("action").remove("selector");
        event.getAsJsonObject("data").getAsJsonObject("action").addProperty("url", url);
        return event;
    }

    /**
     * 29.11., rule 4: a short password (PIN „1234“) in a later address and locator („12345“). Both steps stay exactly
     * as recorded, code included; a notice names each step once (also when Playwright merges into it), never the
     * value.
     */
    @Test
    void aShortPasswordInAnAddressOrLocatorChangesNothingAndIsNamed() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices, "1234");
        JsonObject navigate = navigate("http://127.0.0.1:8080/kunde/12345");
        JsonObject click = recorded("actionAdded", "click", "internal:role=link[name=\"Kunde 12345\"i]", null,
                "- link \"Kunde 12345\"", "page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions()"
                        + ".setName(\"Kunde 12345\")).click();");
        collector.apply(navigate, step -> false);
        collector.apply(click, step -> false);
        JsonObject again = click.deepCopy();
        again.addProperty("event", "actionUpdated");
        collector.apply(again, step -> false);

        assertEquals(3, test.size(), "no step goes");
        assertEquals("http://127.0.0.1:8080/kunde/12345", test.step(1).url());
        assertEquals("page.navigate(\"http://127.0.0.1:8080/kunde/12345\");", test.step(1).code());
        assertEquals("internal:role=link[name=\"Kunde 12345\"i]", test.step(2).selector());
        assertEquals("page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName(\"Kunde 12345\")).click();",
                test.step(2).code());
        assertEquals(List.of(RecordingCollector.resembling(2), RecordingCollector.resembling(3)), notices);
        notices.forEach(notice -> assertFalse(notice.contains("1234"), notice));
        // rule 1: the page state is only shown, the value becomes the variable there (no effect on the test)
        assertEquals("- 'link \"Kunde {{secret.Passwort}}5\"'", test.step(2).ariaSnapshot());
    }

    /** 29.11., rule 2: password „app“, a check over {@code #app}: taken over with its locator; the step is named. */
    @Test
    void aCheckWhoseLocatorHoldsAShortPasswordIsTakenOver() {
        TestCase test = new TestCase("t");
        List<String> notices = new java.util.ArrayList<>();
        RecordingCollector collector = afterPassword(test, notices, "app");
        String code = "assertThat(page.locator(\"#app\")).matchesAriaSnapshot(\"- heading \\\"Willkommen\\\"\");";
        TestStep check = collector.apply(recorded("actionAdded", "assertSnapshot", "#app", null,
                "- heading \"Willkommen\"", code), step -> false);
        assertNotNull(check, "the check is taken over");
        assertEquals(2, test.size());
        assertEquals("#app", test.step(1).selector());
        assertEquals(code, test.step(1).code());
        assertEquals("- heading \"Willkommen\"", test.step(1).ariaSnapshot());
        assertEquals(List.of(RecordingCollector.resembling(2)), notices);
    }

    /** 29.11., rule 3: password „test“, the text „Jetzt testen“ typed later stays text; only the whole text counts. */
    @Test
    void aTextHoldingAShortPasswordStaysText() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = afterPassword(test, new java.util.ArrayList<>(), "test");
        collector.apply(recorded("actionAdded", "fill", "internal:role=textbox[name=\"Betreff\"i]", "Jetzt testen",
                null, "page.getByLabel(\"Betreff\").fill(\"Jetzt testen\");"), step -> false);
        collector.apply(recorded("actionAdded", "assertText", "#hinweis", "Jetzt testen", null,
                "assertThat(page.locator(\"#hinweis\")).containsText(\"Jetzt testen\");"), step -> false);
        assertEquals("Jetzt testen", test.step(1).text());
        assertEquals("page.getByLabel(\"Betreff\").fill(\"Jetzt testen\");", test.step(1).code());
        assertEquals("Jetzt testen", test.step(2).text());
        assertEquals("assertThat(page.locator(\"#hinweis\")).containsText(\"Jetzt testen\");", test.step(2).code());
    }

    /** 29.11., rule 3: the whole expected value of a check is the password: the variable, in its code as well. */
    @Test
    void anExpectedValueThatIsThePasswordBecomesTheVariable() {
        TestCase test = new TestCase("t");
        RecordingCollector collector = afterPassword(test, new java.util.ArrayList<>(), "Zebra-7319");
        JsonObject event = recorded("actionAdded", "assertValue", "#wiederholung", null, null,
                "assertThat(page.locator(\"#wiederholung\")).hasValue(\"Zebra-7319\");");
        event.getAsJsonObject("data").getAsJsonObject("action").addProperty("value", "Zebra-7319");
        collector.apply(event, step -> false);
        assertEquals("{{secret.Passwort}}", test.step(1).value());
        assertEquals("assertThat(page.locator(\"#wiederholung\")).hasValue(\"{{secret.Passwort}}\");",
                test.step(1).code());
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
