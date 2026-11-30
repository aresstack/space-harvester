package com.aresstack.spaceharvester.provingground.gherkin;

import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import com.aresstack.spaceharvester.provingground.gherkin.schritte.Testfaelle;
import io.cucumber.cucumberexpressions.Expression;
import io.cucumber.cucumberexpressions.ExpressionFactory;
import io.cucumber.cucumberexpressions.ParameterTypeRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which step is behind which line of a feature (ADR 0050, section 4): the step definitions read from the Java source of
 * the project's steps (the annotation and its text, as cucumber-java reads them) and the built-in ones, matched with
 * Cucumber's own expressions. A line no step matches is „noch nicht umgesetzt“. Without compiling: the editor asks while
 * the tester types.
 */
public final class StepIndex {

    /** A step definition: its class, the line of its annotation in the source, keyword and expression. */
    public record Definition(String className, int line, String keyword, String expression) {

        /** Whether it is one of the steps every project has (no source in the project). */
        public boolean builtIn() {
            return className.equals(Testfaelle.class.getName());
        }
    }

    /** A step line of a feature: its line (from 1), keyword and text. */
    public record FeatureLine(int line, String keyword, String text) {
    }

    /** The keywords of the German Gherkin (Gherkin 43, {@code # language: de}) that start a step, and {@code *}. */
    public static final List<String> KEYWORDS = List.of("Angenommen", "Gegeben seien", "Gegeben sei", "Wenn", "Dann",
            "Und", "Aber", "*");

    private static final Pattern ANNOTATION = Pattern.compile(
            "@(?:io\\.cucumber\\.java\\.de\\.)?(Angenommen|Gegebenseien|Gegebensei|Wenn|Dann|Und|Aber)\\s*\\(\\s*"
                    + "(?:value\\s*=\\s*)?\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final List<Definition> definitions;
    private final List<Expression> expressions = new ArrayList<>();

    /** The steps of {@code sources} (Java source of each step class) and the built-in ones. */
    public StepIndex(List<String> sources) {
        List<Definition> found = new ArrayList<>();
        found.add(new Definition(Testfaelle.class.getName(), 0, "Angenommen", Testfaelle.TEST_CASE));
        for (String source : sources) {
            String className = JavaSource.className(source);
            Matcher annotation = ANNOTATION.matcher(source);
            while (annotation.find()) {
                found.add(new Definition(className, lineOf(source, annotation.start()), annotation.group(1),
                        unescape(annotation.group(2))));
            }
        }
        definitions = List.copyOf(found);
        ExpressionFactory factory = new ExpressionFactory(new ParameterTypeRegistry(Locale.GERMAN));
        for (Definition definition : definitions) {
            Expression expression;
            try {
                expression = factory.createExpression(definition.expression());
            } catch (RuntimeException broken) {
                expression = null; // a broken expression matches nothing; Cucumber names it when it runs
            }
            expressions.add(expression);
        }
    }

    public List<Definition> definitions() {
        return definitions;
    }

    /** The step behind {@code text} (a line's text without its keyword), or empty. */
    public Optional<Definition> match(String text) {
        for (int i = 0; i < definitions.size(); i++) {
            Expression expression = expressions.get(i);
            if (expression != null && expression.match(text).isPresent()) {
                return Optional.of(definitions.get(i));
            }
        }
        return Optional.empty();
    }

    /** The step lines of {@code feature} that no step matches. */
    public List<FeatureLine> undefined(String feature) {
        return lines(feature).stream().filter(line -> match(line.text()).isEmpty()).toList();
    }

    /** The step lines of {@code feature}, in order. */
    public static List<FeatureLine> lines(String feature) {
        List<FeatureLine> lines = new ArrayList<>();
        String[] all = feature.split("\n", -1);
        boolean docString = false;
        for (int i = 0; i < all.length; i++) {
            String line = all[i].strip();
            if (line.startsWith("\"\"\"") || line.startsWith("```")) {
                docString = !docString;
                continue;
            }
            if (docString) {
                continue;
            }
            FeatureLine step = step(i + 1, line);
            if (step != null) {
                lines.add(step);
            }
        }
        return lines;
    }

    /** The step line at {@code line} (from 1) of {@code feature}, or null when it is none. */
    public static FeatureLine lineAt(String feature, int line) {
        return lines(feature).stream().filter(each -> each.line() == line).findFirst().orElse(null);
    }

    private static FeatureLine step(int number, String line) {
        for (String keyword : KEYWORDS) {
            if (line.startsWith(keyword + " ") && line.length() > keyword.length() + 1) {
                return new FeatureLine(number, keyword, line.substring(keyword.length() + 1).strip());
            }
        }
        return null;
    }

    private static int lineOf(String source, int offset) {
        int line = 1;
        for (int i = 0; i < offset; i++) {
            if (source.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    /** A Java string literal's content as the string it stands for (the escapes a step text uses). */
    static String unescape(String literal) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c == '\\' && i + 1 < literal.length()) {
                char next = literal.charAt(++i);
                text.append(switch (next) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    default -> next;
                });
            } else {
                text.append(c);
            }
        }
        return text.toString();
    }
}
