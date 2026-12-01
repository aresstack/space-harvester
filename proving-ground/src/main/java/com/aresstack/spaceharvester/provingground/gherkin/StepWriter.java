package com.aresstack.spaceharvester.provingground.gherkin;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes the step behind a line of a feature into the project's Java steps (ADR 0050, section 3): an ordinary step
 * definition of cucumber-java whose text is the line's text as a Cucumber expression. Without recorded code it throws
 * Cucumber's {@code PendingException}, so the line counts as not done; recording into the line puts the recorded code in
 * (as {@link com.aresstack.spaceharvester.provingground.player.JUnitExport#snippet} writes it for a Java test case), on
 * the page of the test case's user ({@link Browser#page()}).
 */
public final class StepWriter {

    /** The package of the project's steps. */
    public static final String PACKAGE = "schritte";
    /** The class new steps go into when the project has none. */
    public static final String FIRST_CLASS = "Schritte";
    /** What a step method starts with: the page of the test case's user, logged in, and its context. */
    public static final String PREAMBLE = "Page page = Browser.page();\nBrowserContext context = page.context();\n";
    /** The body of a step that has no code yet. */
    /** A number written as Java writes an {@code int} (no leading zero, fits): only such becomes {@code {int}}. */
    private static final Pattern INT = Pattern.compile("0|[1-9]\\d{0,8}");
    static final String PENDING = "throw new PendingException(\"Noch nicht umgesetzt\");\n";

    private static final Pattern METHOD = Pattern.compile("\\bvoid\\s+(\\w+)\\s*\\(");

    /** The source and where the new step's method starts (line from 1). */
    public record Written(String source, int line) {
    }

    private StepWriter() {
    }

    /** An empty step class {@code simpleName} in the package of the project's steps. */
    public static String emptyClass(String simpleName) {
        return """
                package %s;

                import com.aresstack.spaceharvester.provingground.gherkin.Browser;
                import com.microsoft.playwright.BrowserContext;
                import com.microsoft.playwright.Page;
                import com.microsoft.playwright.options.*;
                import io.cucumber.java.PendingException;
                import io.cucumber.java.de.Angenommen;
                import io.cucumber.java.de.Dann;
                import io.cucumber.java.de.Wenn;

                import static com.aresstack.spaceharvester.provingground.gherkin.Browser.v;
                import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

                /** Schritte der Gherkin-Testfälle dieses Projekts (cucumber-java). */
                public class %s {
                }
                """.formatted(PACKAGE, simpleName);
    }

    /**
     * Adds the step of the line {@code text} (keyword {@code keyword}) to {@code source}, before the class's closing
     * brace, with {@code code} as its body after {@link #PREAMBLE} (null = not done yet).
     */
    public static Written add(String source, String keyword, String text, String code) {
        return insert(source, keyword, expression(text), text, List.of(), code);
    }

    /** A quoted value or a whole number in a line's text: what the tester named, a candidate for a parameter. */
    private static final Pattern VALUE = Pattern.compile("\"([^\"]*)\"|(?<![\\w.,])(\\d+)(?![\\w.,])");

    /**
     * As {@link #add}, but a value the line names that the recorded {@code code} uses as a literal becomes a parameter
     * (Angelo 01.12.2026, „Gegeben sei ein Kunde 42“): a quoted value {@code {string}}, a whole number {@code {int}};
     * in the code the literal is replaced by the parameter, so the step serves every line that says the same with
     * other values. A value the code does not use stays text of the expression.
     */
    public static Written addWithValues(String source, String keyword, String text, String code) {
        if (code == null || code.isBlank()) {
            return add(source, keyword, text, null);
        }
        Matcher value = VALUE.matcher(text);
        StringBuilder expression = new StringBuilder();
        List<String> parameters = new java.util.ArrayList<>();
        String body = code;
        int last = 0;
        while (value.find()) {
            String quoted = value.group(1);
            String literal = com.aresstack.spaceharvester.provingground.model.TestStep.javaString(
                    quoted != null ? quoted : value.group(2));
            // nur, was der Code wörtlich nutzt; eine Zahl nur, wenn sie als Zahl gleich geschrieben wird (0042 bleibt Text)
            if (!body.contains(literal) || quoted == null && !INT.matcher(value.group(2)).matches()) {
                continue;
            }
            expression.append(expression(text.substring(last, value.start())));
            int number = parameters.size() + 1;
            if (quoted != null) {
                expression.append("{string}");
                parameters.add("String text" + number);
                body = body.replace(literal, "text" + number);
            } else {
                expression.append("{int}");
                parameters.add("int zahl" + number);
                body = body.replace(literal, "String.valueOf(zahl" + number + ")");
            }
            last = value.end();
        }
        if (parameters.isEmpty()) {
            return add(source, keyword, text, code);
        }
        expression.append(expression(text.substring(last)));
        return insert(source, keyword, expression.toString(), text, parameters, body);
    }

    private static Written insert(String source, String keyword, String expression, String text,
                                  List<String> parameters, String code) {
        int end = source.lastIndexOf('}');
        if (end < 0) {
            throw new IllegalArgumentException("Schritt-Klasse ohne schließende Klammer");
        }
        String body = code == null || code.isBlank() ? PENDING : PREAMBLE + code.strip() + "\n";
        StringBuilder method = new StringBuilder("\n    @").append(annotation(keyword)).append("(\"")
                .append(literal(expression)).append("\")\n    public void ")
                .append(name(text, methods(source))).append('(').append(String.join(", ", parameters))
                .append(") {\n");
        body.lines().forEach(line -> method.append(line.isEmpty() ? "" : "        " + line).append('\n'));
        method.append("    }\n");
        String before = source.substring(0, end).stripTrailing() + "\n";
        int line = (int) before.lines().count() + 2;
        String written = before + method + source.substring(end);
        return new Written(withImports(written), line);
    }

    /**
     * Puts {@code code} (recorded) into the step whose annotation stands at {@code line} (from 1) of {@code source}: in
     * place of its {@link #PENDING} line, else at the end of its body; {@link #PREAMBLE} comes first when the method does
     * not take its page yet.
     */
    public static Written fill(String source, int line, String code) {
        int annotation = offsetOfLine(source, line);
        int open = annotation < 0 ? -1 : opening(source, annotation);
        if (open < 0) {
            throw new IllegalArgumentException("Kein Schritt in Zeile " + line);
        }
        int close = closing(source, open);
        String body = source.substring(open + 1, close);
        String pending = PENDING.strip();
        String added = (body.contains("Browser.page()") ? "" : PREAMBLE) + code.strip() + "\n";
        String indented = added.lines().map(each -> each.isEmpty() ? "" : "        " + each)
                .reduce("", (all, each) -> all + each + "\n");
        String newBody;
        if (body.contains(pending)) {
            int at = body.indexOf(pending);
            int start = body.lastIndexOf('\n', at) + 1;
            int end = body.indexOf('\n', at);
            newBody = body.substring(0, start) + indented + (end < 0 ? "" : body.substring(end + 1));
        } else {
            String kept = body.stripTrailing();
            newBody = kept + "\n" + indented + "    ";
        }
        if (!newBody.endsWith("    ")) {
            newBody = newBody + "    ";
        }
        return new Written(withImports(source.substring(0, open + 1) + newBody + source.substring(close)), line);
    }

    private static int offsetOfLine(String source, int line) {
        int offset = 0;
        for (int i = 1; i < line; i++) {
            offset = source.indexOf('\n', offset);
            if (offset < 0) {
                return -1;
            }
            offset++;
        }
        return offset;
    }

    /** The first brace opening a block from {@code from} on: not one inside the annotation's text, e.g. {@code {int}}. */
    private static int opening(String source, int from) {
        for (int i = from; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '"' || c == '\'') {
                i = endOfLiteral(source, i);
            } else if (c == '{') {
                return i;
            }
        }
        return -1;
    }

    /** The closing brace of the block opened at {@code open} (strings and characters skipped). */
    private static int closing(String source, int open) {
        int depth = 0;
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '"' || c == '\'') {
                i = endOfLiteral(source, i);
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        throw new IllegalArgumentException("Schritt ohne schließende Klammer");
    }

    /** Where the string or character literal starting at {@code start} ends (its closing quote). */
    private static int endOfLiteral(String source, int start) {
        char quote = source.charAt(start);
        int i = start + 1;
        while (i < source.length() && source.charAt(i) != quote) {
            i += source.charAt(i) == '\\' ? 2 : 1;
        }
        return i;
    }

    /** {@code text} as a Cucumber expression that matches exactly it: its special characters escaped. */
    public static String expression(String text) {
        StringBuilder escaped = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '\\' || c == '(' || c == ')' || c == '{' || c == '}' || c == '/') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    /** The annotation of a step line's keyword; „Und“, „Aber“ and „*“ count as „Wenn“ to Cucumber's matching. */
    static String annotation(String keyword) {
        return switch (keyword) {
            case "Angenommen", "Gegeben sei", "Gegeben seien" -> "Angenommen";
            case "Dann" -> "Dann";
            default -> "Wenn";
        };
    }

    private static String literal(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static Set<String> methods(String source) {
        Set<String> names = new java.util.HashSet<>();
        Matcher method = METHOD.matcher(source);
        while (method.find()) {
            names.add(method.group(1));
        }
        return names;
    }

    /** A method name from the line's text: its words in camel case, umlauts written out, unique in the class. */
    static String name(String text, Set<String> taken) {
        String plain = Normalizer.normalize(text.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
                .replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss"), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        StringBuilder name = new StringBuilder();
        for (String word : plain.split("[^A-Za-z0-9]+")) {
            if (word.isEmpty()) {
                continue;
            }
            String lower = word.toLowerCase(Locale.ROOT);
            name.append(name.length() == 0 ? lower : Character.toUpperCase(lower.charAt(0)) + lower.substring(1));
        }
        String base = name.length() == 0 || !Character.isJavaIdentifierStart(name.charAt(0)) ? "schritt" + name
                : name.toString();
        String unique = base;
        for (int i = 2; taken.contains(unique); i++) {
            unique = base + i;
        }
        return unique;
    }

    /** The imports a written step uses, added when the class (written by hand) lacks them. */
    private static String withImports(String source) {
        String[] needed = {"com.aresstack.spaceharvester.provingground.gherkin.Browser",
                "com.microsoft.playwright.BrowserContext", "com.microsoft.playwright.Page",
                "com.microsoft.playwright.options.*",
                "io.cucumber.java.PendingException", "io.cucumber.java.de.Angenommen", "io.cucumber.java.de.Dann",
                "io.cucumber.java.de.Wenn", "static com.aresstack.spaceharvester.provingground.gherkin.Browser.v",
                "static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat"};
        StringBuilder missing = new StringBuilder();
        for (String each : needed) {
            if (!source.contains("import " + each + ";")) {
                missing.append("import ").append(each).append(";\n");
            }
        }
        if (missing.length() == 0) {
            return source;
        }
        Matcher pack = Pattern.compile("^\\s*package\\s+[\\w.]+\\s*;\\s*\\n", Pattern.MULTILINE).matcher(source);
        int at = pack.find() ? pack.end() : 0;
        return source.substring(0, at) + "\n" + missing + source.substring(at);
    }
}
