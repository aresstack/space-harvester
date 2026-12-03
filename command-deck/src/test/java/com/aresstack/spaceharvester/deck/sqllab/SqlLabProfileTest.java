package com.aresstack.spaceharvester.deck.sqllab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import org.junit.jupiter.api.Test;

class SqlLabProfileTest {

    @Test
    void readsAnAddressWithoutSchemeAsHttps() {
        SqlLabProfile profile = SqlLabProfile.fromAddress("  superset.example.org  ");

        assertThat(profile.server()).isEqualTo(URI.create("https://superset.example.org"));
        assertThat(profile.label()).isEqualTo("superset.example.org");
        assertThat(profile.login()).isEmpty();
    }

    @Test
    void keepsPortAndPathAndDropsTrailingSlashes() {
        SqlLabProfile profile = SqlLabProfile.fromAddress("http://localhost:8088/superset//");

        assertThat(profile.server()).isEqualTo(URI.create("http://localhost:8088/superset"));
        assertThat(profile.label()).isEqualTo("localhost");
    }

    @Test
    void namesTheLoginWithoutChangingTheTarget() {
        SqlLabProfile profile = SqlLabProfile.fromAddress("superset.example.org").withLogin("sso");

        assertThat(profile.login()).isEqualTo("sso");
        assertThat(profile.server()).isEqualTo(URI.create("https://superset.example.org"));
    }

    @Test
    void refusesWhatIsNoServerAddress() {
        assertThatThrownBy(() -> SqlLabProfile.fromAddress(" ")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fehlt");
        assertThatThrownBy(() -> SqlLabProfile.fromAddress("ftp://superset.example.org"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("http");
        assertThatThrownBy(() -> SqlLabProfile.fromAddress("https://superset.example.org/sqllab?x=1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Nur Rechner");
        assertThatThrownBy(() -> SqlLabProfile.fromAddress("https://ada:geheim@superset.example.org"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Nur Rechner");
        assertThatThrownBy(() -> SqlLabProfile.fromAddress("https://"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
