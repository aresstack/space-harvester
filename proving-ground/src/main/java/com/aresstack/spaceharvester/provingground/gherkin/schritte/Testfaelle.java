package com.aresstack.spaceharvester.provingground.gherkin.schritte;

import com.aresstack.spaceharvester.provingground.gherkin.Browser;
import io.cucumber.java.de.Angenommen;

/**
 * The step every project has (ADR 0050, section 3, point 5): a recorded test case of today plays as one step, so
 * nothing has to be recorded again. A precondition becomes such an „Angenommen“ line; the keyword does not matter to
 * Cucumber, the line also stands after „Wenn“ or „Und“.
 *
 * <pre>
 * Angenommen der Testfall "anmeldung/anmelden" wurde abgespielt
 * Wenn der Testfall "suche/apfel" wird abgespielt
 * </pre>
 */
public class Testfaelle {

    /** The text of the step, as Cucumber expression. */
    public static final String TEST_CASE = "der Testfall {string} wurde/wird abgespielt";

    @Angenommen(TEST_CASE)
    public void testCase(String reference) {
        Browser.testCase(reference);
    }
}
