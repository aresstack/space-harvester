package com.aresstack.spaceharvester.app.ui.theme;

import com.aresstack.enterpriseai.ui.comic.theme.AskAiTheme;
import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Die zusätzlichen Farbschemata als reine Farbtabellen auf der askai-Mechanik: Token der comic-controls
 * ({@link AskAiTheme#registerTheme}) und Token der App-Flächen ({@link AskAiTheme#registerTokens}). Was eine Tabelle
 * nicht nennt, gilt wie im Vorgabe-Theme {@code classic}.
 *
 * <ul>
 *   <li>{@link #BLACK_RED}: schwarzer Grund, helle Schrift, rote Akzente statt Blau.</li>
 *   <li>{@link #WINDOWS_95}: nur der Grund wird das Windows-95-Blaugrün (#008080); alles andere bleibt wie im
 *       Vorgabe-Theme.</li>
 * </ul>
 *
 * Die Papierflächen (Bildbetrachter, Export, Präsentationsseiten, QR-Code) bleiben in jedem Theme weiß: sie zeigen
 * Inhalt, kein Fenster. Schrift und Zeichen auf gefüllten Akzentplatten stehen auf {@code comic.onAccent} und bleiben
 * hell, auch wenn die Platten dunkel werden.
 */
public final class AppThemes {

    /** Name des schwarz-roten Themes (Schlüssel im Application State). */
    public static final String BLACK_RED = "schwarz-rot";

    /** Name des Windows-95-Themes. */
    public static final String WINDOWS_95 = "windows-95";

    private static final String BLACK_RED_LABEL = "Schwarz-Rot";
    private static final String WINDOWS_95_LABEL = "Windows 95";

    private AppThemes() {
    }

    /** Meldet beide Themes bei den comic-controls an; mehrfacher Aufruf ersetzt dieselben Tabellen. */
    public static void register() {
        AskAiTheme.registerTheme(BLACK_RED, blackRedComic());
        AskAiTheme.registerTokens(BLACK_RED, blackRedApp());
        AskAiTheme.registerTheme(WINDOWS_95, windows95Comic());
    }

    /** Die Bezeichnung eines Themes in der Auswahl oder {@code null} für ein hier nicht bekanntes. */
    public static String label(String name) {
        if (BLACK_RED.equals(name)) {
            return BLACK_RED_LABEL;
        }
        if (WINDOWS_95.equals(name)) {
            return WINDOWS_95_LABEL;
        }
        return null;
    }

    /** Das Windows-95-Blaugrün des Grunds. */
    private static final int TEAL = 0x008080;

    static Map<String, Color> windows95Comic() {
        Map<String, Color> t = new LinkedHashMap<String, Color>();
        rgb(t, "comic.surface", TEAL);
        rgb(t, "bubble.transcriptBackground", TEAL);
        return t;
    }

    static Map<String, Color> blackRedComic() {
        Map<String, Color> t = new LinkedHashMap<String, Color>();
        rgb(t, "comic.surface", 0x121212);
        rgb(t, "comic.ink", 0xE6E6E6);
        rgb(t, "comic.navigationBlue", 0xB71C1C);
        rgb(t, "comic.agentPetrol", 0x8B1A1A);
        rgb(t, "comic.accentRed", 0xFF5252);
        rgb(t, "comic.buttonPlate", 0x1E1E1E);
        rgb(t, "comic.warmFocus", 0x3A2E12);
        rgb(t, "comic.fieldBg", 0x1A1A1A);
        rgb(t, "comic.fieldBgQuiet", 0x151515);
        rgb(t, "comic.fieldBorder", 0x4A4A4A);
        rgb(t, "comic.hintText", 0x9A9A9A);
        rgb(t, "comic.hintTextSoft", 0x777777);
        rgb(t, "comic.placeholderText", 0x8A8A8A);
        rgb(t, "comic.searchBarBorder", 0x4A4A4A);
        rgb(t, "chat.composerButtonDisabledFill", 0x3A3A3A);
        rgb(t, "chat.composerButtonDisabledText", 0x6A6A6A);
        rgb(t, "chat.composerButtonHoverShade", 0xFFFFFF);
        rgb(t, "comic.checkBorderShade", 0xFFFFFF);
        rgb(t, "comic.folderPaper", 0x4A3E1A);
        rgb(t, "bubble.transcriptBackground", 0x121212);
        rgb(t, "bubble.userBackground", 0xB71C1C);
        rgb(t, "bubble.assistantBackground", 0x8B1A1A);
        rgb(t, "bubble.infoForeground", 0xA0A0A0);
        rgb(t, "research.ACCENT_BLUE", 0xE53935);
        rgb(t, "research.SCROLL_PAPER", 0x1A1A1A);
        rgb(t, "research.LIGHT_CONTROL_BG", 0x1E1E1E);
        rgb(t, "research.LIGHT_CONTROL_BORDER", 0x4A4A4A);
        rgb(t, "research.LIGHT_CONTROL_TEXT", 0xDDDDDD);
        rgb(t, "research.LIGHT_TEXT_MUTED", 0x9A9A9A);
        rgb(t, "research.CLOUD_SURFACE", 0x1E1E1E);
        rgb(t, "research.CLOUD_HOVER_SURFACE", 0x2A2A2A);
        rgb(t, "research.CLOUD_BORDER", 0x5A3030);
        rgb(t, "research.CLOUD_HOVER_BORDER", 0x8B3A3A);
        rgb(t, "research.CLOUD_TEXT", 0xE0C8C8);
        rgb(t, "research.CLOUD_CLOSE", 0x9A7A7A);
        rgb(t, "research.SKY_TOP", 0x1A1214);
        rgb(t, "research.SKY_BAR_SURFACE", 0x3A1A1A);
        rgb(t, "research.SKY_CAPTION", 0xA07A7A);
        rgb(t, "research.RECORDING_SURFACE", 0x3A2E12);
        return t;
    }

    static Map<String, Color> blackRedApp() {
        Map<String, Color> t = new LinkedHashMap<String, Color>();
        rgb(t, "app.Comic.notice", 0x3A3320);
        rgb(t, "app.Comic.changeAdded", 0x1F3A24);
        rgb(t, "app.Comic.changeChanged", 0x1F3347);
        rgb(t, "app.Comic.changeRemoved", 0x4A2220);
        rgb(t, "app.Comic.podcastGap", 0x2A2A2A);
        rgb(t, "app.Comic.tableGrid", 0x2E2E2E);
        rgb(t, "app.FunctionKeyBar.barBackground", 0x1E1E1E);
        rgb(t, "app.FunctionKeyBar.neutralKey", 0x3A3A3A);
        rgb(t, "app.BackButton.bottom", 0x2A2A2A);
        rgb(t, "app.BackButton.disabledFill", 0x242424);
        rgb(t, "app.CenterOffer.rest", 0x242424);
        rgb(t, "app.CenterOffer.hover", 0x303030);
        rgb(t, "app.TermDirectory.rejectedBackground", 0x2A2A2A);
        rgb(t, "app.MarkedTextRenderer.fill", 0x2A2A2A);
        rgb(t, "app.ReadingPane.placeholderFill", 0x242424);
        rgb(t, "app.ReadingPane.placeholderBorder", 0x3A3A3A);
        rgb(t, "app.StatementsTab.modelBanner", 0x352E1E);
        rgb(t, "app.MermaidDiagramPanel.detailBackground", 0x2A2A22);
        rgb(t, "app.MermaidDiagramPanel.editBackground", 0x22302A);
        rgb(t, "app.MermaidDiagramPanel.tilePlaceholder", 0x222222);
        rgb(t, "app.MermaidDiagramPanel.tileGrid", 0x3A3A3A);
        rgb(t, "app.MermaidDiagramPanel.overviewPaper", 0x1E1E1E);
        rgb(t, "app.MermaidDiagramPanel.overviewBorder", 0x444444);
        rgb(t, "app.ReaderFind.hit", 0x5C5220);
        rgb(t, "app.SummaryReport.podcastMark", 0x5C5220);
        rgb(t, "app.PagePodcastPictures.mark", 0x5C5220);
        rgb(t, "app.DocumentEditor.findMark", 0x7A6A1A);
        rgb(t, "app.ArtifactView.changed", 0x5E4F18);
        rgb(t, "app.MarkdownTheme.fallbackText", 0xCCCCCC);
        rgb(t, "app.MarkdownTheme.fallbackInk", 0xEEEEEE);
        rgb(t, "app.InputFrame.icon", 0xAAAAAA);
        rgb(t, "app.SearchModeIcon.icon", 0xAAAAAA);
        rgb(t, "app.SearchModeIcon.letter", 0xBBBBBB);
        return t;
    }

    private static void rgb(Map<String, Color> table, String key, int rgb) {
        table.put(key, new Color(rgb));
    }
}
