package com.aresstack.spaceharvester.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Die Schriften einer PDF-Ausgabe: DejaVu Sans in vier Schnitten und DejaVu Sans Mono, eingebettet als Teilmenge
 * (Unicode, Identity-H). Die Standardschriften von PDF (Helvetica, Courier) kennen nur WinAnsi; Zeichen wie der
 * geschützte Bindestrich U+2011, schmale Leerzeichen oder Pfeile, die KI-Antworten oft enthalten, wurden darin zu
 * „?“.
 *
 * <p>Kennt die gewählte Schrift ein Zeichen nicht, schreibt {@link #show} es in der ersten Ersatzschrift, die es
 * kennt (Glyphen-Rückfall): die übrigen DejaVu-Schnitte, danach – nur bei Bedarf geladen – Symbol- und
 * Emoji-Schriften des Systems. Erst wenn keine Schrift das Zeichen kennt, wird es ersetzt.</p>
 *
 * <p>Die Schriftdateien kommen aus {@code net.sf.jasperreports:jasperreports-fonts} (Maven Central, DejaVu-Lizenz im
 * Archiv).</p>
 */
final class PdfFonts {

    private static final String DEJAVU = "/net/sf/jasperreports/fonts/dejavu/";
    static final String SANS = DEJAVU + "DejaVuSans.ttf";
    static final String SANS_BOLD = DEJAVU + "DejaVuSans-Bold.ttf";
    static final String SANS_OBLIQUE = DEJAVU + "DejaVuSans-Oblique.ttf";
    static final String SANS_BOLD_OBLIQUE = DEJAVU + "DejaVuSans-BoldOblique.ttf";
    static final String MONO = DEJAVU + "DejaVuSansMono.ttf";

    /** Symbol- und Emoji-Schriften des Systems, in dieser Reihenfolge, falls vorhanden (Windows, Linux). */
    private static final List<Path> SYSTEM_FALLBACKS = systemFallbacks();

    /** Ersatz, wenn keine Schrift ein Zeichen kennt. */
    static final String REPLACEMENT = "?";

    final PDFont regular;
    final PDFont bold;
    final PDFont italic;
    final PDFont boldItalic;
    final PDFont mono;

    private final PDDocument document;
    private final List<PDFont> fallbacks = new ArrayList<PDFont>();
    private boolean systemLoaded;
    private final Map<PDFont, Map<Integer, Boolean>> encodable = new HashMap<PDFont, Map<Integer, Boolean>>();

    private PdfFonts(PDDocument document, PDFont regular, PDFont bold, PDFont italic, PDFont boldItalic,
                     PDFont mono, List<PDFont> fallbacks) {
        this.document = document;
        this.regular = regular;
        this.bold = bold;
        this.italic = italic;
        this.boldItalic = boldItalic;
        this.mono = mono;
        this.fallbacks.addAll(fallbacks);
    }

    /** DejaVu Sans und DejaVu Sans Mono für {@code document}. */
    static PdfFonts dejaVu(PDDocument document) throws IOException {
        PDFont regular = load(document, SANS);
        PDFont bold = load(document, SANS_BOLD);
        PDFont italic = load(document, SANS_OBLIQUE);
        PDFont boldItalic = load(document, SANS_BOLD_OBLIQUE);
        PDFont mono = load(document, MONO);
        return new PdfFonts(document, regular, bold, italic, boldItalic, mono, List.of(regular, bold, italic, boldItalic, mono));
    }

    /** Eine eigene TrueType-Schrift für allen Text; DejaVu bleibt Ersatz für Zeichen, die ihr fehlen. */
    static PdfFonts embedded(PDDocument document, Path font) throws IOException {
        PDFont own = PDType0Font.load(document, font.toFile());
        PDFont sans = load(document, SANS);
        PDFont mono = load(document, MONO);
        return new PdfFonts(document, own, own, own, own, mono, List.of(own, sans, mono));
    }

    private static PDFont load(PDDocument document, String resource) throws IOException {
        try (InputStream in = PdfFonts.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("Schrift fehlt im Klassenpfad: " + resource);
            }
            return PDType0Font.load(document, in, true);
        }
    }

    /** Ob {@code font} das Zeichen zeigen kann. */
    boolean canShow(int codePoint, PDFont font) {
        Map<Integer, Boolean> known = encodable.computeIfAbsent(font, f -> new HashMap<Integer, Boolean>());
        Boolean shown = known.get(codePoint);
        if (shown == null) {
            String character = new String(Character.toChars(codePoint));
            try {
                font.encode(character);
                shown = font.getStringWidth(character) >= 0;
            } catch (IllegalArgumentException | IOException e) {
                shown = Boolean.FALSE;
            }
            known.put(codePoint, shown);
        }
        return shown;
    }

    /** Die Schrift, in der das Zeichen erscheint: {@code preferred} oder der erste Ersatz; {@code null} = keine. */
    PDFont fontFor(int codePoint, PDFont preferred) {
        if (canShow(codePoint, preferred)) {
            return preferred;
        }
        for (PDFont fallback : fallbacks) {
            if (fallback != preferred && canShow(codePoint, fallback)) {
                return fallback;
            }
        }
        if (!systemLoaded) {
            systemLoaded = true;
            for (Path path : SYSTEM_FALLBACKS) {
                try {
                    fallbacks.add(PDType0Font.load(document, path.toFile()));
                } catch (IOException | RuntimeException e) {
                    // Schrift unlesbar oder nicht einbettbar: die nächste versuchen
                }
            }
            return fontFor(codePoint, preferred);
        }
        return null;
    }

    /** Ob irgendeine Schrift das Zeichen zeigen kann. */
    boolean canShowAny(int codePoint, PDFont preferred) {
        return fontFor(codePoint, preferred) != null;
    }

    /** Breite von {@code text} in Punkt, jedes Zeichen in der Schrift, in der es erscheint. */
    float width(String text, PDFont font, float size) throws IOException {
        float width = 0f;
        for (Segment segment : segments(text, font)) {
            width += segment.font.getStringWidth(segment.text) / 1000f * size;
        }
        return width;
    }

    /** Schreibt {@code text} im laufenden Textobjekt ({@code beginText} ist schon gerufen). */
    void show(PDPageContentStream stream, String text, PDFont font, float size) throws IOException {
        for (Segment segment : segments(text, font)) {
            stream.setFont(segment.font, size);
            stream.showText(segment.text);
        }
    }

    /** Zerlegt {@code text} in Stücke gleicher Schrift; unbekannte Zeichen bleiben in {@code font} (vorher ersetzt). */
    private List<Segment> segments(String text, PDFont font) {
        List<Segment> segments = new ArrayList<Segment>();
        StringBuilder current = new StringBuilder();
        PDFont currentFont = font;
        for (int i = 0; i < text.length(); ) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (Character.isSurrogate((char) codePoint) && Character.charCount(codePoint) == 1) {
                continue;
            }
            PDFont target = fontFor(codePoint, font);
            if (target == null) {
                target = font;
            }
            if (target != currentFont && current.length() > 0) {
                segments.add(new Segment(current.toString(), currentFont));
                current.setLength(0);
            }
            currentFont = target;
            current.appendCodePoint(codePoint);
        }
        if (current.length() > 0) {
            segments.add(new Segment(current.toString(), currentFont));
        }
        return segments;
    }

    private record Segment(String text, PDFont font) {
    }

    private static List<Path> systemFallbacks() {
        List<Path> candidates = new ArrayList<Path>();
        String windows = System.getenv("WINDIR");
        if (windows != null && !windows.isBlank()) {
            Path fonts = Path.of(windows, "Fonts");
            candidates.add(fonts.resolve("seguisym.ttf"));
            candidates.add(fonts.resolve("seguiemj.ttf"));
        }
        candidates.add(Path.of("/usr/share/fonts/truetype/noto/NotoSansSymbols-Regular.ttf"));
        candidates.add(Path.of("/usr/share/fonts/truetype/noto/NotoSansSymbols2-Regular.ttf"));
        List<Path> existing = new ArrayList<Path>();
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                existing.add(candidate);
            }
        }
        return List.copyOf(existing);
    }
}
