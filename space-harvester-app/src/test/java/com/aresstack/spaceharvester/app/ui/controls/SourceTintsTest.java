package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;
import java.awt.Color;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Die Farben der Quellen in der Trefferliste (Angelo, 30.11.2026). */
class SourceTintsTest {

    private static final Color WHITE = Color.WHITE;
    /** Grund und Schrift der Tabelle im Theme Schwarz-Rot ({@code AppThemes}). */
    private static final Color DARK_GROUND = new Color(0x1A1A1A);
    private static final Color DARK_INK = new Color(0xE6E6E6);
    private static final double READABLE = 4.5;

    @Test
    void confluenceIsBluishJiraLilacAndSharePointTurquoise() {
        assertThat(hue(SourceTints.automatic("confluence", 0))).isBetween(195f, 230f);
        assertThat(hue(SourceTints.automatic("jira", 0))).isBetween(255f, 290f);
        assertThat(hue(SourceTints.automatic("sharepoint", 0))).isBetween(165f, 195f);
    }

    @Test
    void sourcesOfTheSameKindShareTheFamilyButDiffer() {
        List<AppSettings.SourceEntry> sources = List.of(entry("wiki", "confluence"), entry("jira", "jira"),
                entry("wiki2", "confluence"), entry("wiki3", "confluence"));

        Color first = SourceTints.of(sources, "wiki");
        Color second = SourceTints.of(sources, "wiki2");
        Color third = SourceTints.of(sources, "wiki3");

        assertThat(List.of(first, second, third)).doesNotHaveDuplicates();
        for (Color color : List.of(second, third)) {
            assertThat(Math.abs(hue(color) - hue(first))).isLessThanOrEqualTo(30f);
        }
        assertThat(Math.abs(hue(SourceTints.of(sources, "jira")) - hue(first))).isGreaterThan(40f);
    }

    @Test
    void theOwnColorWinsAndUnknownSourcesStayUncolored() {
        List<AppSettings.SourceEntry> sources = List.of(new AppSettings.SourceEntry(config("wiki", "confluence"),
                false, null, Map.of(), "#A1B2C3"));

        assertThat(SourceTints.of(sources, "wiki")).isEqualTo(new Color(0xA1B2C3));
        assertThat(SourceTints.of(sources, "fremd")).isNull();
        assertThat(SourceTints.row(null, WHITE)).isEqualTo(WHITE);
    }

    @Test
    void rowsArePastelOnLightGroundAndKeepTextReadableInEveryTheme() {
        for (String type : List.of("jira", "confluence", "sharepoint", "files", "ftp", "ndv", "bscw", "unbekannt")) {
            for (int index = 0; index < 5; index++) {
                Color identity = SourceTints.automatic(type, index);
                Color light = SourceTints.row(identity, WHITE);
                assertThat(Math.min(light.getRed(), Math.min(light.getGreen(), light.getBlue())))
                        .as("pastell auf hellem Grund: %s %d", type, index).isGreaterThanOrEqualTo(0xD0);
                assertThat(light).isNotEqualTo(WHITE);
                assertThat(contrast(Color.BLACK, light)).isGreaterThanOrEqualTo(READABLE);
                Color dark = SourceTints.row(identity, DARK_GROUND);
                assertThat(dark).isNotEqualTo(DARK_GROUND);
                assertThat(contrast(DARK_INK, dark)).as("lesbar auf dunklem Grund").isGreaterThanOrEqualTo(READABLE);
            }
        }
    }

    @Test
    void writesAndReadsTheFileForm() {
        assertThat(SourceTints.format(new Color(0x0a1b2c))).isEqualTo("#0A1B2C");
        assertThat(SourceTints.parse("#0a1b2c")).isEqualTo(new Color(0x0A1B2C));
        assertThat(SourceTints.parse("blau")).isNull();
        assertThat(SourceTints.parse(null)).isNull();
    }

    private static float hue(Color color) {
        return Color.RGBtoHSB(color.getRed(), color.getGreen(), color.getBlue(), null)[0] * 360f;
    }

    private static double contrast(Color a, Color b) {
        double la = relative(a);
        double lb = relative(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double relative(Color color) {
        return 0.2126 * linear(color.getRed()) + 0.7152 * linear(color.getGreen()) + 0.0722 * linear(color.getBlue());
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static AppSettings.SourceEntry entry(String id, String type) {
        return new AppSettings.SourceEntry(config(id, type), false, null);
    }

    private static SourceSettingsConfig config(String id, String type) {
        return new SourceSettingsConfig(id, type, null, null, SourceSettingsConfig.Auth.anonymous(), Map.of(),
                SourceSettingsConfig.ClientCertificate.disabled(), null, true, true);
    }
}
