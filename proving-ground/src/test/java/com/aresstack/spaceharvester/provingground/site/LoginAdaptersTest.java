package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginAdaptersTest {

    @Test
    void theTemplateCompilesToAnAdapterAndAnErrorReportsItsLine() {
        assertTrue(LoginAdapters.check(LoginAdapters.template("MeineAnmeldung")).isEmpty());
        assertInstanceOf(LoginStrategy.class, LoginAdapters.compile(LoginAdapters.template("MeineAnmeldung")));

        String broken = LoginAdapters.template("Kaputt").replace("page.click(", "page.klick(");
        List<InMemoryCompiler.Error> errors = LoginAdapters.check(broken);
        assertFalse(errors.isEmpty());
        long line = broken.lines().takeWhile(text -> !text.contains("page.klick(")).count() + 1;
        assertEquals(line, errors.get(0).line(), errors.toString());
        JavaSource.CompileFailure failure = assertThrows(JavaSource.CompileFailure.class,
                () -> LoginAdapters.compile(broken));
        assertTrue(failure.getMessage().startsWith("Anmelde-Adapter nicht übersetzbar: Zeile " + line),
                failure.getMessage());
    }

    @Test
    void aClassThatIsNoLoginStrategyIsRefusedWithAReason() {
        JavaSource.CompileFailure failure = assertThrows(JavaSource.CompileFailure.class,
                () -> LoginAdapters.compile("public class Fremd { }"));
        assertTrue(failure.getMessage().contains("implementiert LoginStrategy nicht"), failure.getMessage());
    }

    @Test
    void theLoginPageIsAPathOnTheHostOfTheKeePassEntry() {
        LoginDetection detection = LoginDetection.DEFAULTS;
        assertTrue(detection.isLoginPage("https://app.example.test/login?next=/x", "app.example.test"));
        assertTrue(detection.isLoginPage("https://app.example.test/signin", null));
        assertFalse(detection.isLoginPage("https://andere.example.test/login", "app.example.test"));
        assertFalse(detection.isLoginPage("https://app.example.test/konto", "app.example.test"));
        assertEquals("app.example.test", LoginDetection.hostOf("https://app.example.test/start"));
        // 2b B: another server only when allowed, and only when the chain began on the application
        String app = "https://app.example.test/konto";
        String central = "https://anmeldung.example.test/login?next=x";
        assertFalse(detection.isLoginPage(central, "app.example.test", app));
        LoginDetection elsewhere = detection.withOtherServer(true);
        assertTrue(elsewhere.isLoginPage(central, "app.example.test", app));
        assertFalse(elsewhere.isLoginPage(central, "app.example.test", "https://anmeldung.example.test/weiter"));
        assertFalse(elsewhere.isLoginPage(central, "app.example.test", null));
        assertFalse(elsewhere.isLoginPage("https://anmeldung.example.test/konto", "app.example.test", app));
        assertTrue(elsewhere.isLoginPage("https://app.example.test/login", "app.example.test", null));
        assertNull(LoginDetection.hostOf(""));
        assertEquals("https://app.example.test/login?next=/konto",
                LoginSentry.target("https://app.example.test/konto", "/login?next=/konto"));
        assertEquals(Set.of(302, 303), LoginDetection.statusCodes("302 303"));
        assertEquals("301 302 303 307 308", detection.statusText());
        assertThrows(IllegalArgumentException.class, () -> LoginDetection.statusCodes("302 weiter"));
    }
}
