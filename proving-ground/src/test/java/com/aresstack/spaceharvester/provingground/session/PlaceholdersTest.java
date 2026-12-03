package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.run.Totp;
import com.aresstack.spaceharvester.provingground.run.UserCredentials;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Task 3, point 5: the role's typed values become placeholders before anything is stored (all values invented). */
class PlaceholdersTest {

    private static final String LOGIN = "erika.probe";
    private static final String PASSWORD = "Wolke-Sieben-42";
    private static final String OTP_SECRET = "JBSWY3DPEHPK3PXP";
    private static final String PIN = "8642";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC);
    private static final UserCredentials ACCESS = new UserCredentials(LOGIN, () -> PASSWORD, () -> OTP_SECRET,
            Map.of("PIN", PIN)::get);

    private final Placeholders placeholders = new Placeholders(ACCESS, List.of("PIN"), CLOCK,
            Placeholders.DEFAULT_OTP_WINDOWS);

    private static TestStep fill(String selector, String text, String snapshot) {
        JsonObject action = new JsonObject();
        action.addProperty("name", "fill");
        action.addProperty("selector", selector);
        action.addProperty("text", text);
        if (snapshot != null) {
            action.addProperty("ariaSnapshot", snapshot);
        }
        return TestStep.action("page@1", action).withCode("page.getByLabel(\"Feld\").fill(" + TestStep.javaString(text)
                + ");");
    }

    private static TestStep click(String snapshot) {
        JsonObject action = new JsonObject();
        action.addProperty("name", "click");
        action.addProperty("selector", "internal:role=button[name=\"Weiter\"i]");
        action.addProperty("ariaSnapshot", snapshot);
        return TestStep.action("page@1", action);
    }

    private static String code(int periods) {
        return Totp.code(OTP_SECRET, CLOCK.instant().plusSeconds((long) periods * Totp.DEFAULT_PERIOD_SECONDS));
    }

    @Test
    void theTypedUserNameBecomesItsPlaceholder() {
        TestStep step = placeholders.apply(fill("internal:label=\"Benutzer\"i", LOGIN, "- textbox \"Benutzer\": e"));
        assertEquals(Placeholders.LOGIN, step.text());
        assertFalse(step.code().contains(LOGIN), step.code());
        assertNull(step.ariaSnapshot(), "taken while typing, a part of the value may show");
    }

    @Test
    void aOneTimeCodeOfTheWindowsAroundNowBecomesItsPlaceholder() {
        assertEquals(Placeholders.OTP, placeholders.apply(fill("#code", code(0), null)).text());
        assertEquals(Placeholders.OTP, placeholders.apply(fill("#code", code(-1), null)).text());
        assertEquals(Placeholders.OTP, placeholders.apply(fill("#code", code(1), null)).text());
        String old = code(-3);
        assertEquals(old, placeholders.apply(fill("#code", old, null)).text(), "outside the windows set");
        Placeholders wider = new Placeholders(ACCESS, List.of(), CLOCK, 3);
        assertEquals(Placeholders.OTP, wider.apply(fill("#code", old, null)).text(), "the windows can be set");
    }

    @Test
    void thePasswordAndASecretFieldBecomeTheirVariables() {
        assertEquals("{{secret.Passwort}}", placeholders.apply(fill("#feld", PASSWORD, null)).text());
        assertEquals("{{secret.PIN}}", placeholders.apply(fill("#feld", PIN, null)).text());
    }

    @Test
    void aTextThatOnlyHoldsAValueStays() {
        String text = "Rückruf an " + LOGIN + " morgen";
        assertEquals(text, placeholders.apply(fill("#notiz", text, null)).text());
    }

    @Test
    void noSecretValueStaysInALaterPageState() {
        String snapshot = String.join("\n", "- textbox \"Passwort\": " + PASSWORD, "- textbox \"Code\": " + code(0),
                "- textbox \"PIN\": " + PIN, "- text: Angemeldet als " + LOGIN);
        TestStep step = placeholders.apply(click(snapshot));
        String clean = step.ariaSnapshot();
        assertFalse(clean.contains(PASSWORD) || clean.contains(code(0)) || clean.contains(PIN), clean);
        assertFalse(clean.contains(LOGIN), clean);
        assertTrue(clean.contains("{{secret.Passwort}}") && clean.contains(Placeholders.OTP), clean);
        assertEquals("internal:role=button[name=\"Weiter\"i]", step.selector(), "the locator is never changed");
    }

    /** Review of #1845: the vault is read once at the start, not for every key typed. */
    @Test
    void theVaultIsReadOnceNotForEveryStep() {
        java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();
        UserCredentials counted = new UserCredentials(LOGIN, () -> {
            reads.incrementAndGet();
            return PASSWORD;
        }, () -> {
            reads.incrementAndGet();
            return OTP_SECRET;
        }, field -> {
            reads.incrementAndGet();
            return PIN;
        });
        Placeholders once = new Placeholders(counted, List.of("PIN"), CLOCK, Placeholders.DEFAULT_OTP_WINDOWS);
        int atStart = reads.get();
        for (int key = 1; key <= PASSWORD.length(); key++) {
            once.apply(fill("#feld", PASSWORD.substring(0, key), "- textbox: " + PASSWORD.substring(0, key)));
        }
        assertEquals("{{secret.Passwort}}", once.apply(fill("#feld", PASSWORD, null)).text());
        assertEquals(atStart, reads.get(), "no read after the start");
    }

    @Test
    void anUnreadableVaultFailsTheStartWithAClearMessage() {
        UserCredentials broken = new UserCredentials(LOGIN, () -> {
            throw new IllegalStateException("KeePass gesperrt");
        }, () -> null);
        IllegalStateException failed = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> new Placeholders(broken, List.of(), CLOCK, 0));
        assertTrue(failed.getMessage().contains("KeePass gesperrt"), failed.getMessage());
    }

    /** Review of #1845: a typed code still shown by the page after its periods is replaced there too. */
    @Test
    void aTypedCodeIsReplacedInLaterPageStatesAfterItsPeriod() {
        Clock now = Clock.fixed(CLOCK.instant(), ZoneOffset.UTC);
        java.util.concurrent.atomic.AtomicReference<Instant> time = new java.util.concurrent.atomic.AtomicReference<>(
                CLOCK.instant());
        Clock moving = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return time.get();
            }
        };
        Placeholders session = new Placeholders(ACCESS, List.of(), moving, Placeholders.DEFAULT_OTP_WINDOWS);
        String typed = code(0);
        assertEquals(Placeholders.OTP, session.apply(fill("#code", typed, null)).text());
        time.set(now.instant().plusSeconds(120));
        String later = session.apply(click("- text: Ihr Code " + typed + " wurde angenommen")).ariaSnapshot();
        assertFalse(later.contains(typed), later);
        session.forget();
        assertEquals(typed, session.apply(fill("#code", typed, null)).text(), "forgotten at the end of the session");
    }

    /** Review of #1845: a check of the state that still holds a secret keeps neither state nor code. */
    @Test
    void aCheckThatStillHoldsASecretKeepsNoCode() {
        JsonObject action = new JsonObject();
        action.addProperty("name", "assertSnapshot");
        action.addProperty("selector", "body");
        action.addProperty("ariaSnapshot", "- heading \"Konto\"");
        TestStep check = TestStep.action("page@1", action).withCode(
                "assertThat(page.locator(\"body\")).matchesAriaSnapshot(\"- text: " + PIN + "\");");
        TestStep step = placeholders.apply(check);
        assertFalse(step.toJson().toString().contains(PIN), step.toJson().toString());
    }

    @Test
    void withoutAnEntryNothingChanges() {
        TestStep step = fill("#feld", PASSWORD, "- textbox: " + PASSWORD);
        assertEquals(step.toJson(), Placeholders.none(CLOCK).apply(step).toJson());
    }
}
