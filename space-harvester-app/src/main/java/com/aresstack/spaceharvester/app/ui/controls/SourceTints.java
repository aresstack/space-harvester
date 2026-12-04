package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.spaceharvester.app.settings.AppSettings;
import java.awt.Color;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Die Farbe einer Wissensquelle in der Trefferliste (Angelo, 30.11.2026): jede Quelle bekommt eine dezente
 * Hintergrundfarbe ihrer Trefferzeilen, damit man Treffer verschiedener Quellen auf einen Blick auseinanderhält.
 *
 * <p>Jede Quelle hat eine <em>Kennfarbe</em>. Ohne eigene Wahl ({@code color} der Quelle in der Datei) ergibt sie sich
 * aus der Art: Jira bläulich, Confluence lila, SharePoint türkis (Angelo), weitere Arten eigene Farbfamilien. Mehrere
 * Quellen derselben Art liegen in derselben Familie, nur im Farbton leicht verschoben. Die Zeile selbst zeigt die
 * Kennfarbe nie voll, sondern nur zu einem kleinen Anteil über dem Grund der Tabelle ({@link #row}); so bleibt sie auf
 * hellem Grund pastellig, auf dunklem Grund (Schwarz-Rot) ein dunkler Farbschimmer, und die Schrift des Themes bleibt
 * lesbar. Die Auswahlfarbe der Tabelle bleibt unverändert, damit die markierte Zeile erkennbar bleibt.
 */
public final class SourceTints {

    /** So wird eine Farbe in der Datei geschrieben: {@code #RRGGBB}. */
    private static final Pattern HEX = Pattern.compile("#[0-9A-Fa-f]{6}");
    private static final int HEX_RADIX = 16;
    private static final int RGB_MASK = 0xFFFFFF;

    /** Sättigung und Helligkeit der automatischen Kennfarben (HSB); kräftig genug, um im Farbmenü erkennbar zu sein. */
    private static final float SATURATION = 0.55f;
    private static final float BRIGHTNESS = 0.85f;
    private static final float FULL_CIRCLE = 360f;

    /**
     * Verschiebung des Farbtons in Grad für die n-te Quelle derselben Art: erst die Grundfarbe, dann abwechselnd
     * etwas wärmer und kälter, damit benachbarte Quellen sich unterscheiden und doch in der Familie bleiben.
     */
    private static final int[] HUE_STEPS = {0, -14, 14, -28, 28, -7, 7, -21, 21};

    /** Anteil der Kennfarbe an der Zeile auf hellem Grund: pastellig, nicht dominant. */
    static final double LIGHT_SHARE = 0.16;
    /** Anteil auf dunklem Grund: etwas mehr, sonst ist der Schimmer auf Schwarz nicht zu sehen. */
    static final double DARK_SHARE = 0.22;
    /** Ab dieser Helligkeit (0..1) gilt ein Grund als hell. */
    private static final double LIGHT_GROUND = 0.5;
    private static final double RED_WEIGHT = 0.299;
    private static final double GREEN_WEIGHT = 0.587;
    private static final double BLUE_WEIGHT = 0.114;
    private static final double FULL_CHANNEL = 255.0;

    /**
     * Die Farbfamilien bekannter Arten, als Farbton in Grad. Kein reines Rot: Rot steht in der App nur für Fehler
     * (UX-Strang, 27.11.2026).
     */
    enum Family {
        JIRA("jira", 272),
        CONFLUENCE("confluence", 212),
        SHAREPOINT("sharepoint", 178),
        FILES("files", 125),
        FTP("ftp", 32),
        NDV("ndv", 50),
        BSCW("bscw", 325),
        BETAVIEW("betaview", 90);

        final String type;
        final int hue;

        Family(String type, int hue) {
            this.type = type;
            this.hue = hue;
        }

        static Family of(String type) {
            String wanted = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
            for (Family family : values()) {
                if (family.type.equals(wanted)) {
                    return family;
                }
            }
            return null;
        }
    }

    /** Farbtöne für Arten ohne eigene Familie, reihum nach dem Namen der Art; meiden die Töne der Familien oben. */
    private static final int[] OTHER_HUES = {245, 155, 300, 70, 195, 15};

    private SourceTints() {
    }

    /** Die Farbe aus der Datei oder {@code null}, wenn der Text keine {@code #RRGGBB}-Farbe ist. */
    public static Color parse(String text) {
        if (text == null || !HEX.matcher(text.strip()).matches()) {
            return null;
        }
        return new Color(Integer.parseInt(text.strip().substring(1), HEX_RADIX));
    }

    /** Die Schreibweise in der Datei, {@code #RRGGBB} in Großbuchstaben. */
    public static String format(Color color) {
        Objects.requireNonNull(color, "color");
        return String.format(Locale.ROOT, "#%06X", color.getRGB() & RGB_MASK);
    }

    /** Ob der Text eine gültige Farbe der Datei ist. */
    public static boolean valid(String text) {
        return parse(text) != null;
    }

    /**
     * Die Kennfarbe der Quelle: die eigene Wahl, sonst die automatische ihrer Art und Stellung unter den Quellen
     * derselben Art. Eine unbekannte Quelle bekommt {@code null} (keine Färbung).
     */
    public static Color of(List<AppSettings.SourceEntry> sources, String sourceId) {
        if (sources == null || sourceId == null) {
            return null;
        }
        for (AppSettings.SourceEntry entry : sources) {
            if (entry.id().equals(sourceId)) {
                Color own = parse(entry.color());
                return own != null ? own : automatic(sources, sourceId, entry.config().type());
            }
        }
        return null;
    }

    /**
     * Die automatische Kennfarbe einer Quelle der Art {@code type}: die Familie der Art, im Farbton verschoben nach
     * der Stellung der Quelle unter den Quellen derselben Art in der Datei. Eine neue Quelle, die noch nicht in
     * {@code sources} steht, zählt als nächste ihrer Art.
     */
    public static Color automatic(List<AppSettings.SourceEntry> sources, String sourceId, String type) {
        int index = 0;
        for (AppSettings.SourceEntry entry : sources == null ? List.<AppSettings.SourceEntry>of() : sources) {
            if (entry.id().equals(sourceId)) {
                break;
            }
            if (Objects.equals(normalized(entry.config().type()), normalized(type))) {
                index++;
            }
        }
        return automatic(type, index);
    }

    /** Die automatische Kennfarbe der {@code index}-ten Quelle (ab 0) der Art {@code type}. */
    public static Color automatic(String type, int index) {
        float hue = baseHue(type) + HUE_STEPS[Math.floorMod(index, HUE_STEPS.length)];
        return Color.getHSBColor(Math.floorMod(Math.round(hue), (int) FULL_CIRCLE) / FULL_CIRCLE, SATURATION,
                BRIGHTNESS);
    }

    private static int baseHue(String type) {
        Family family = Family.of(type);
        if (family != null) {
            return family.hue;
        }
        return OTHER_HUES[Math.floorMod(normalized(type).hashCode(), OTHER_HUES.length)];
    }

    private static String normalized(String type) {
        return type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Der Hintergrund einer Trefferzeile: die Kennfarbe zu einem kleinen Anteil über dem Grund der Tabelle. Ohne
     * Kennfarbe oder Grund bleibt der Grund.
     */
    public static Color row(Color identity, Color ground) {
        if (identity == null || ground == null) {
            return ground;
        }
        double share = light(ground) ? LIGHT_SHARE : DARK_SHARE;
        return mix(ground, identity, share);
    }

    /** Ob der Grund hell ist (wahrgenommene Helligkeit). */
    static boolean light(Color color) {
        return luminance(color) >= LIGHT_GROUND;
    }

    private static double luminance(Color color) {
        return (RED_WEIGHT * color.getRed() + GREEN_WEIGHT * color.getGreen() + BLUE_WEIGHT * color.getBlue())
                / FULL_CHANNEL;
    }

    private static Color mix(Color base, Color over, double share) {
        return new Color(channel(base.getRed(), over.getRed(), share), channel(base.getGreen(), over.getGreen(), share),
                channel(base.getBlue(), over.getBlue(), share));
    }

    private static int channel(int base, int over, double share) {
        return (int) Math.round(base + (over - base) * share);
    }
}
