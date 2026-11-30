package com.aresstack.spaceharvester.app.ui.theme;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Kein Tofu: Texte in Anführungszeichen nutzen nur Zeichen, die jede Windows-Standardschrift (Segoe UI, Tahoma, Arial;
 * Zeichensatz WGL4) trägt. Andere Symbole (✕ ✓ ▶ ▾ ⚠ Emoji …) erscheinen dort als Kästchen: sie werden gezeichnet
 * ({@code Glyph}) oder durch ein sicheres Zeichen ersetzt (× ► ▼ …). Die Schlüssel der {@code NavigationTreeIcons}
 * (Emoji aus Quellen, die zu gezeichneten Symbolen werden) sind ausgenommen.
 */
class SafeSymbolGuardTest {

    private static final Pattern STRING = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern ESCAPE = Pattern.compile("\\\\u([0-9A-Fa-f]{4})");

    /** Das Zeichen gehört zum sicheren Satz. */
    static boolean safe(int c) {
        return c <= 0xFF
                || c >= 0x0370 && c <= 0x03FF // Griechisch (Sternnamen)
                || c == 0x2013 || c == 0x2014 || c == 0x2018 || c == 0x2019 || c == 0x201A || c == 0x201C
                || c == 0x201D || c == 0x201E || c == 0x2022 || c == 0x2026 || c == 0x2030 || c == 0x2039
                || c == 0x203A || c == 0x20AC
                || c >= 0x2190 && c <= 0x2195 // Pfeile
                || c == 0x2212 || c == 0x2248 || c == 0x2260 || c == 0x2264 || c == 0x2265
                || c == 0x25A0 || c == 0x25A1 || c == 0x25AA || c == 0x25AB || c == 0x25B2 || c == 0x25BA
                || c == 0x25BC || c == 0x25C4 || c == 0x25CB || c == 0x25CF
                || c == 0xFFFF || c == 0xFFFD || c == 0x200B; // Marken, keine Anzeige
    }

    @Test
    void stringsUseOnlyCharactersEveryWindowsFontCarries() throws IOException {
        List<String> hits = new ArrayList<>();
        Path root = AppColorTokensTest.sources();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (file.getFileName().toString().equals("NavigationTreeIcons.java")) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                        continue;
                    }
                    int number = i + 1;
                    Matcher string = STRING.matcher(lines.get(i));
                    while (string.find()) {
                        String text = string.group(1);
                        text.codePoints().filter(c -> !safe(c)).forEach(c ->
                                hits.add(root.relativize(file) + ":" + number + " " + new String(Character.toChars(c))
                                        + " (U+" + Integer.toHexString(c).toUpperCase() + ")"));
                        Matcher escape = ESCAPE.matcher(text);
                        while (escape.find()) {
                            int c = Integer.parseInt(escape.group(1), 16);
                            if (!safe(c)) {
                                hits.add(root.relativize(file) + ":" + number + " \\u" + escape.group(1));
                            }
                        }
                    }
                }
            }
        }
        assertThat(hits).as("Zeichen, die in Windows-Standardschriften als Kästchen erscheinen können").isEmpty();
    }
}
