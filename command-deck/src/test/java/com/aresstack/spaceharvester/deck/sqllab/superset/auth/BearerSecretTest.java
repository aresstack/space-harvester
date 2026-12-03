package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Ein Token steht nur im Arbeitsspeicher, in keiner Meldung, und kann keine Kopfzeile einschleusen. */
class BearerSecretTest {

    private static final String VALUE = "erfundener-schluessel_123.ABC~+/=";

    @Test
    void theHeaderValueIsBearerAndTheTokenWithoutSurroundingWhitespace() {
        try (BearerSecret secret = BearerSecret.of((" \t" + VALUE + "\r\n").toCharArray())) {
            assertThat(secret.authorization()).isEqualTo("Bearer " + VALUE);
        }
    }

    @Test
    void theCallersArrayIsCopiedSoClearingItDoesNotChangeTheSecret() {
        char[] typed = VALUE.toCharArray();
        try (BearerSecret secret = BearerSecret.of(typed)) {
            java.util.Arrays.fill(typed, 'x');

            assertThat(secret.authorization()).isEqualTo("Bearer " + VALUE);
        }
    }

    @Test
    void anEmptyTokenIsRefused() {
        assertThatThrownBy(() -> BearerSecret.of(new char[0])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BearerSecret.of("  \n ".toCharArray())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BearerSecret.of(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aTokenThatCouldSmuggleASecondHeaderIsRefusedWithoutNamingIt() {
        for (String smuggling : new String[] {"geheim\r\nX-Fremd: 1", "geheim wert", "geheim\twert", "gehäim",
                "geheim\u0000"}) {
            assertThatThrownBy(() -> BearerSecret.of(smuggling.toCharArray()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(refused -> assertThat(refused.getMessage()).doesNotContain("geheim", "X-Fremd"));
        }
    }

    @Test
    void theValueNeverShowsInToString() {
        try (BearerSecret secret = BearerSecret.of(VALUE.toCharArray())) {
            assertThat(secret.toString()).doesNotContain(VALUE).contains("verborgen");
        }
    }

    @Test
    void closingOverwritesTheValue() {
        BearerSecret secret = BearerSecret.of(VALUE.toCharArray());

        secret.close();

        assertThat(secret.authorization()).doesNotContain(VALUE);
    }

    @Test
    void twoSecretsAreTheSameOnlyWithTheSameValue() {
        try (BearerSecret one = BearerSecret.of(VALUE.toCharArray());
             BearerSecret same = BearerSecret.of(VALUE.toCharArray());
             BearerSecret other = BearerSecret.of((VALUE + "x").toCharArray())) {
            assertThat(one.sameAs(same)).isTrue();
            assertThat(one.sameAs(other)).isFalse();
        }
    }
}
