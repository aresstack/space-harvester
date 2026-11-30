package com.aresstack.enterpriseai.ui.comic.theme;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * No tofu: string literals of the comic controls use only characters that every standard Windows font (Segoe UI,
 * Tahoma, Arial; character set WGL4) carries. Other symbols (check marks, small triangles, emoji ...) show up as boxes;
 * draw them or use a safe character (► ▲ ▼ ...).
 */
public class ComicSymbolGuardTest {

    private static final Pattern STRING = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern ESCAPE = Pattern.compile("\\\\u([0-9A-Fa-f]{4})");

    static boolean safe(int c) {
        return c <= 0xFF
                || c >= 0x0370 && c <= 0x03FF
                || c == 0x2013 || c == 0x2014 || c == 0x2018 || c == 0x2019 || c == 0x201A || c == 0x201C
                || c == 0x201D || c == 0x201E || c == 0x2022 || c == 0x2026 || c == 0x2030 || c == 0x2039
                || c == 0x203A || c == 0x20AC || c == 0x2122
                || c >= 0x2190 && c <= 0x2195
                || c == 0x2212 || c == 0x2248 || c == 0x2260 || c == 0x2264 || c == 0x2265
                || c == 0x25A0 || c == 0x25A1 || c == 0x25AA || c == 0x25AB || c == 0x25B2 || c == 0x25BA
                || c == 0x25BC || c == 0x25C4 || c == 0x25CB || c == 0x25CF
                || c == 0xFFFF || c == 0xFFFD || c == 0x200B;
    }

    @Test
    public void stringsUseOnlyCharactersEveryWindowsFontCarries() throws IOException {
        List<String> hits = new ArrayList<String>();
        Path root = java.nio.file.Paths.get("src/main/java");
        if (!Files.isDirectory(root)) {
            root = java.nio.file.Paths.get("comic-controls/src/main/java");
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                        continue;
                    }
                    Matcher string = STRING.matcher(lines.get(i));
                    while (string.find()) {
                        String text = string.group(1);
                        for (int c : text.codePoints().toArray()) {
                            if (!safe(c)) {
                                hits.add(file.getFileName() + ":" + (i + 1) + " U+" + Integer.toHexString(c));
                            }
                        }
                        Matcher escape = ESCAPE.matcher(text);
                        while (escape.find()) {
                            if (!safe(Integer.parseInt(escape.group(1), 16))) {
                                hits.add(file.getFileName() + ":" + (i + 1) + " \\u" + escape.group(1));
                            }
                        }
                    }
                }
            }
        }
        assertTrue("characters that can show up as boxes: " + hits, hits.isEmpty());
    }
}
