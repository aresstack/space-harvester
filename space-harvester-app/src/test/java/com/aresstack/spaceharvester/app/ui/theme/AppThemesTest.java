package com.aresstack.spaceharvester.app.ui.theme;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.enterpriseai.ui.comic.theme.AskAiTheme;
import java.awt.Color;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Die beiden zusätzlichen Themes sind reine Tabellen: bekannte Schlüssel, Standard unverändert, Schrift auf Platten hell. */
class AppThemesTest {

    private static final Color WHITE = new Color(0xFFFFFF);
    private static final Color TEAL = new Color(0x008080);

    @org.junit.jupiter.api.BeforeAll
    static void startTheShell() {
        ThemeSwitcher.names();
    }

    @Test
    void bothThemesAreOfferedAfterTheDefaultByLabel() {
        assertThat(ThemeSwitcher.names()).containsSubsequence(AskAiTheme.CLASSIC, AppThemes.BLACK_RED,
                AppThemes.WINDOWS_95);
        assertThat(ThemeSwitcher.names().get(0)).isEqualTo(AskAiTheme.CLASSIC);
        assertThat(ThemeSwitcher.label(AppThemes.BLACK_RED)).isEqualTo("Schwarz-Rot");
        assertThat(ThemeSwitcher.label(AppThemes.WINDOWS_95)).isEqualTo("Windows 95");
    }

    @Test
    void everyAppKeyOfTheDarkThemeIsAKnownAppToken() {
        Map<String, Color> known = AppColorTokens.classic();
        for (String key : AppThemes.blackRedApp().keySet()) {
            assertThat(known).as(key).containsKey(key);
        }
    }

    @Test
    void windows95ChangesOnlyTheBackgroundToTeal() {
        Map<String, Color> table = AppThemes.windows95Comic();
        assertThat(table.keySet()).containsExactlyInAnyOrder("comic.surface", "bubble.transcriptBackground");
        assertThat(table.values()).containsOnly(TEAL);
        AskAiTheme theme = AskAiTheme.resolve(AppThemes.WINDOWS_95);
        AskAiTheme classic = AskAiTheme.classic();
        assertThat(theme.color("comic.surface")).isEqualTo(TEAL);
        assertThat(theme.color("comic.ink")).isEqualTo(classic.color("comic.ink"));
        assertThat(theme.color("comic.buttonPlate")).isEqualTo(classic.color("comic.buttonPlate"));
    }

    @Test
    void theDarkThemeHasADarkGroundLightTextAndKeepsTextOnAccentPlatesLight() {
        AskAiTheme dark = AskAiTheme.resolve(AppThemes.BLACK_RED);
        assertThat(dark.name()).isEqualTo(AppThemes.BLACK_RED);
        assertThat(dark.color("comic.surface").getRed()).isLessThan(0x30);
        assertThat(dark.color("comic.ink").getRed()).isGreaterThan(0xB0);
        assertThat(dark.color("comic.buttonPlate").getRed()).isLessThan(0x40);
        assertThat(dark.color("bubble.userForeground")).isEqualTo(WHITE);
    }
}
