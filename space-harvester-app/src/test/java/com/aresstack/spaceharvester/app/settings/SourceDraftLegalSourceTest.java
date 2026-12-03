package com.aresstack.spaceharvester.app.settings;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Markierung „Rechtsquelle“ an der Wissensquelle (ADR 0035 §5, Paket 4b1): Standard aus, bleibt beim Bearbeiten. */
final class SourceDraftLegalSourceTest {

    private static final Map<String, Object> FOLDER = Map.of("id", "erlasse", "type", "confluence",
            "base-url", "https://wiki.example.org", "auth", Map.of("type", "pat", "token", "${ERLASSE_TOKEN}"));

    @Test
    void isOffByDefaultAndThenWritesNoLine() {
        SourceDraft source = SourceDraft.from(FOLDER).draft();
        assertThat(source.legalSource()).isFalse();
        assertThat(source.yaml("  ")).doesNotContain(SourceDraft.LEGAL_SOURCE);
    }

    @Test
    void isWrittenReadAndKeptWhenOtherFieldsChange() {
        SourceDraft marked = SourceDraft.from(FOLDER).draft().withLegalSource(true);
        assertThat(marked.yaml("  ")).contains("legal-source: true");
        Map<String, Object> raw = new java.util.HashMap<>(FOLDER);
        raw.put(SourceDraft.LEGAL_SOURCE, "true");
        SourceDraft read = SourceDraft.from(raw).draft();
        assertThat(read.legalSource()).isTrue();
        assertThat(read.withTitle("Erlasse").withUsage(true, false).withColor("#123456").legalSource()).isTrue();
    }
}
