package com.aresstack.spaceharvester.deck.eakte;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;

/** Das Präfix {@code eakte:} im Link-Konzept; Adressen erfunden. */
class EakteLinkTest {

    private static final EakteProfile PROFILE =
            new EakteProfile(URI.create("https://akte.example/fsc/webdav"), null, "nutzer");

    @Test
    void prefixesTheFullWebDavAddressOfTheEntry() {
        EakteLink link = EakteLink.of(PROFILE, "/fsc/webdav/Arbeitsvorrat/Vorgang%204711/Anfrage.msg");
        assertThat(link.value())
                .isEqualTo("eakte:https://akte.example/fsc/webdav/Arbeitsvorrat/Vorgang%204711/Anfrage.msg");
        assertThat(link.url()).isEqualTo("https://akte.example/fsc/webdav/Arbeitsvorrat/Vorgang%204711/Anfrage.msg");
        assertThat(link.href()).isEqualTo("/fsc/webdav/Arbeitsvorrat/Vorgang%204711/Anfrage.msg");
        assertThat(EakteLink.parse(link.value())).contains(link);
        assertThat(link.on(PROFILE)).isTrue();
        assertThat(link.on(new EakteProfile(URI.create("https://andere.example/fsc/webdav"), null, "n"))).isFalse();
    }

    @Test
    void acceptsAFullAddressAsHrefAndIgnoresTheMailPart() {
        assertThat(EakteLink.of(PROFILE, "https://akte.example/fsc/webdav/Ablage/").href())
                .isEqualTo("/fsc/webdav/Ablage/");
        assertThat(EakteLink.of(PROFILE, "/fsc/webdav/a.msg#anlage/0").href()).isEqualTo("/fsc/webdav/a.msg");
    }

    @Test
    void onlyThePrefixMakesALink() {
        assertThat(EakteLink.parse("https://akte.example/fsc/webdav/x")).isEmpty();
        assertThat(EakteLink.parse("confluence:ABC/1")).isEmpty();
        assertThat(EakteLink.parse("eakte:keine adresse")).isEmpty();
        assertThat(EakteLink.parse(null)).isEmpty();
    }

    @Test
    void comparesFoldersWithoutTrailingSlash() {
        assertThat(EakteLink.same("/fsc/webdav/Ablage/", "/fsc/webdav/Ablage")).isTrue();
        assertThat(EakteLink.within("/fsc/webdav/Ablage/Brief.txt", "/fsc/webdav/Ablage/")).isTrue();
        assertThat(EakteLink.within("/fsc/webdav/Ablage2/Brief.txt", "/fsc/webdav/Ablage/")).isFalse();
        assertThat(EakteLink.within("/fsc/webdav/", "/fsc/webdav/")).isTrue();
    }
}
