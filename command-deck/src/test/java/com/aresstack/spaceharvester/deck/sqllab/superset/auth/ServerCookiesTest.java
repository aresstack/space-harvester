package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Cookies gehören der Verbindung zu einem Server und verlassen sie nie. Alle Rechnernamen sind erfunden. */
class ServerCookiesTest {

    private static final URI SERVER = URI.create("https://superset.example.test");
    private static final URI API = URI.create("https://superset.example.test/api/v1/sqllab/execute/");

    @Test
    void beforeTheServerIsKnownNothingIsStoredOrSent() {
        ServerCookies cookies = new ServerCookies();

        cookies.put(API, setCookie("session=abc; Path=/"));

        assertThat(cookies.get(API, Map.of())).isEmpty();
        cookies.bind(SERVER);
        assertThat(cookies.get(API, Map.of())).isEmpty();
    }

    @Test
    void severalCookiesTravelInOneLine() {
        ServerCookies cookies = bound();

        cookies.put(API, setCookie("session=abc; Path=/; HttpOnly; Secure", "lang=de; Path=/"));

        List<String> lines = cookies.get(API, Map.of()).get("Cookie");
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).split("; ")).containsExactlyInAnyOrder("session=abc", "lang=de");
    }

    @Test
    void theHeaderNameIsMatchedWithoutCase() {
        ServerCookies cookies = bound();

        cookies.put(API, Map.of("SET-COOKIE", List.of("session=abc; Path=/")));

        assertThat(cookies.holdsAnyFor(API)).isTrue();
    }

    @Test
    void aCookieOfAnotherHostIsNeitherStoredNorSentThere() {
        ServerCookies cookies = bound();
        URI identityProvider = URI.create("https://anmeldung.example.test/realms/irgendeins");
        URI sibling = URI.create("https://anderes.example.test/api/v1/database/");

        cookies.put(identityProvider, setCookie("KEYCLOAK_SESSION=fremd; Path=/"));
        cookies.put(API, setCookie("session=abc; Path=/; Domain=example.test"));

        assertThat(cookies.get(identityProvider, Map.of())).isEmpty();
        assertThat(cookies.get(sibling, Map.of())).as("auch nicht mit Domain-Cookie an den Nachbarrechner").isEmpty();
        assertThat(cookies.get(API, Map.of()).get("Cookie")).containsExactly("session=abc");
    }

    @Test
    void anotherPortOrSchemeIsAnotherServer() {
        ServerCookies cookies = bound();
        cookies.put(API, setCookie("session=abc; Path=/"));

        assertThat(cookies.get(URI.create("https://superset.example.test:8443/api/v1/database/"), Map.of())).isEmpty();
        assertThat(cookies.get(URI.create("http://superset.example.test/api/v1/database/"), Map.of())).isEmpty();
        assertThat(cookies.get(URI.create("https://superset.example.test:443/api/v1/database/"), Map.of()))
                .as("der Standardport ist derselbe Server").isNotEmpty();
    }

    @Test
    void aCookieOnlyGoesToItsPath() {
        ServerCookies cookies = bound();

        cookies.put(API, setCookie("nur_sqllab=1; Path=/api/v1/sqllab"));

        assertThat(cookies.holdsAnyFor(API)).isTrue();
        assertThat(cookies.holdsAnyFor(URI.create("https://superset.example.test/api/v1/database/"))).isFalse();
    }

    @Test
    void theServerReplacesAndExpiresItsCookies() {
        ServerCookies cookies = bound();
        cookies.put(API, setCookie("session=alt; Path=/"));

        cookies.put(API, setCookie("session=neu; Path=/"));
        assertThat(cookies.get(API, Map.of()).get("Cookie")).containsExactly("session=neu");

        cookies.put(API, setCookie("session=; Path=/; Max-Age=0"));
        assertThat(cookies.get(API, Map.of())).isEmpty();
    }

    @Test
    void clearingForgetsEverything() {
        ServerCookies cookies = bound();
        cookies.put(API, setCookie("session=abc; Path=/"));

        cookies.clear();

        assertThat(cookies.holdsAnyFor(API)).isFalse();
    }

    @Test
    void twoConnectionsDoNotShareCookies() {
        ServerCookies one = bound();
        ServerCookies two = bound();

        one.put(API, setCookie("session=eins; Path=/"));

        assertThat(two.holdsAnyFor(API)).isFalse();
    }

    private static ServerCookies bound() {
        ServerCookies cookies = new ServerCookies();
        cookies.bind(SERVER);
        return cookies;
    }

    private static Map<String, List<String>> setCookie(String... lines) {
        return Map.of("Set-Cookie", List.of(lines));
    }
}
