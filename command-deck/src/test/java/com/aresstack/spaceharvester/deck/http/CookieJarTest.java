package com.aresstack.spaceharvester.deck.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Cookie-Regeln wie im Browser (RFC 6265); alle Hosts erfunden. */
class CookieJarTest {

    private static final URI LOGIN = URI.create("https://beta.example.com/betaview/login.action");

    @Test
    void parentDomainWithOrWithoutDotIsAcceptedButNeverSentElsewhere() {
        CookieJar jar = new CookieJar();
        jar.store(LOGIN, List.of("SID=geheim; Domain=example.com; Path=/", "ALT=1; Domain=.example.com; Path=/"));
        assertThat(jar.header(URI.create("https://beta.example.com/betaview/x"))).contains("SID=geheim")
                .contains("ALT=1");
        assertThat(jar.header(URI.create("https://andere.example.com/"))).contains("SID=geheim");
        assertThat(jar.header(URI.create("https://example.org/"))).isEmpty();
        assertThat(jar.header(URI.create("https://boese-example.com/"))).isEmpty();
    }

    @Test
    void foreignDomainsAndBareSuffixesAreRejected() {
        CookieJar jar = new CookieJar();
        jar.store(LOGIN, List.of("A=1; Domain=fremd.example.org", "B=2; Domain=com"));
        assertThat(jar.header(URI.create("https://fremd.example.org/"))).isEmpty();
        assertThat(jar.header(LOGIN)).isEmpty();
    }

    @Test
    void hostOnlyCookiesStayOnTheirHost() {
        CookieJar jar = new CookieJar();
        jar.store(LOGIN, List.of("SID=geheim"));
        assertThat(jar.header(URI.create("https://beta.example.com/betaview/seite.action"))).isEqualTo("SID=geheim");
        assertThat(jar.header(URI.create("https://andere.example.com/betaview/"))).isEmpty();
        assertThat(jar.header(URI.create("https://beta.example.com/admin/"))).as("Vorgabepfad /betaview").isEmpty();
    }

    @Test
    void moreSpecificPathsComeFirstAndMaxAgeZeroDeletes() {
        CookieJar jar = new CookieJar();
        jar.store(LOGIN, List.of("JSESSIONID=alt; Path=/"));
        jar.store(LOGIN, List.of("JSESSIONID=neu; Path=/betaview"));
        assertThat(jar.header(URI.create("https://beta.example.com/betaview/x")))
                .isEqualTo("JSESSIONID=neu; JSESSIONID=alt");
        jar.store(LOGIN, List.of("JSESSIONID=weg; Path=/betaview; Max-Age=0"));
        assertThat(jar.header(URI.create("https://beta.example.com/betaview/x"))).isEqualTo("JSESSIONID=alt");
    }

    @Test
    void theSessionOfAnApplicationBehindARouterIsKeptAndReplacedLikeInABrowser() {
        // Die Formen, in denen Superset (Flask) und ein vorgeschalteter Router ihre Cookies setzen; Werte erfunden.
        CookieJar jar = new CookieJar();
        URI login = URI.create("https://superset.example.test/login/keycloak");
        jar.store(login, List.of(
                "session=vorher; Expires=Fri, 01 Jan 2100 00:00:00 GMT; HttpOnly; Path=/; SameSite=Lax",
                "0123456789abcdef=fedcba9876543210; path=/; HttpOnly; Secure; SameSite=None"));
        URI back = URI.create("https://superset.example.test/oauth-authorized/keycloak?state=s&code=c");
        assertThat(jar.header(back)).isEqualTo("session=vorher; 0123456789abcdef=fedcba9876543210");

        jar.store(back, List.of(
                "session=angemeldet; Expires=Fri, 01 Jan 2100 00:00:00 GMT; HttpOnly; Path=/; SameSite=Lax"));

        URI api = URI.create("https://superset.example.test/api/v1/me/");
        assertThat(jar.header(api)).as("die neue Sitzung ersetzt die alte, das Cookie des Routers bleibt")
                .isEqualTo("0123456789abcdef=fedcba9876543210; session=angemeldet");
        assertThat(jar.describe(api)).containsExactly("0123456789abcdef (Pfad /)", "session (Pfad /)");
    }

    @Test
    void cookiesOfKeycloakWithVersionAndMaxAgeStayBelowTheirRealm() {
        CookieJar jar = new CookieJar();
        jar.store(URI.create("https://keycloak.example.test/auth/realms/werft/login-actions/authenticate"), List.of(
                "KEYCLOAK_IDENTITY=a.b.c; Version=1; Path=/auth/realms/werft/; Secure; HttpOnly; SameSite=None",
                "KEYCLOAK_SESSION=werft/u/s; Version=1; Path=/auth/realms/werft/; Max-Age=72000; Secure; SameSite=None"));
        assertThat(jar.header(URI.create("https://keycloak.example.test/auth/realms/werft/protocol/openid-connect/auth")))
                .isEqualTo("KEYCLOAK_IDENTITY=a.b.c; KEYCLOAK_SESSION=werft/u/s");
        assertThat(jar.header(URI.create("https://keycloak.example.test/auth/realms/andere/"))).isEmpty();
    }

    @Test
    void secureOnlyOverHttps() {
        CookieJar jar = new CookieJar();
        jar.store(LOGIN, List.of("T=1; Path=/; Secure"));
        assertThat(jar.header(URI.create("http://beta.example.com/"))).isEmpty();
        assertThat(jar.header(URI.create("https://beta.example.com/"))).isEqualTo("T=1");
    }
}
