package com.aresstack.spaceharvester.mainframe.reading;

import com.aresstack.spaceharvester.mainframe.model.JclElement;
import com.aresstack.spaceharvester.mainframe.model.JclElementType;
import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.DataObject;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.Rule;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.RuleKind;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.Word;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest einen Natural- oder COBOL-Programmtext als Darstellung seiner Fachlogik ({@link ProgramReading}). Die
 * Deklarationen kommen aus der Gliederung, die der Editor ohnehin berechnet ({@link Outline}: COBOL über die
 * ProLeap-Analyse, Natural über den gemeinsamen Natural-Parser); der Ablaufteil wird lexikalisch gelesen: Anweisung
 * für Anweisung, welche Datenobjekte gesetzt und welche gelesen werden, und welche Stellen entscheiden, verzweigen,
 * wiederholen oder rechnen. Eine Gliederung anderer Sprachen ergibt ein leeres Ergebnis.
 */
public final class ProgramReader {

    private static final Set<JclElementType> COBOL_DATA = EnumSet.of(JclElementType.LEVEL_01, JclElementType.LEVEL_77,
            JclElementType.LEVEL_88, JclElementType.DATA_ITEM);
    private static final Set<JclElementType> NATURAL_DATA = EnumSet.of(JclElementType.NAT_DATA_VAR,
            JclElementType.NAT_DATA_CONST, JclElementType.NAT_DATA_VIEW);
    private static final Set<JclElementType> PROCEDURES = EnumSet.of(JclElementType.PARAGRAPH, JclElementType.SECTION,
            JclElementType.NAT_INLINE_SUBROUTINE, JclElementType.NAT_SUBROUTINE);
    private static final String STATE_LEVEL = "88";
    private static final String FILLER = "FILLER";

    private static final Pattern PROCEDURE_DIVISION = Pattern.compile("\\bPROCEDURE\\s+DIVISION\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DEFINE_DATA = Pattern.compile("^\\s*DEFINE\\s+DATA\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern END_DEFINE = Pattern.compile("\\bEND-DEFINE\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEQUENCE_AREA = Pattern.compile("[0-9 ]{6}.*");
    private static final Pattern WORD_PART = Pattern.compile("[A-Z]+|[0-9]+");

    /** Bei COBOL steht der Code in den Spalten 8 bis 72 der Festformat-Zeile. */
    private static final int COBOL_INDICATOR_COLUMN = 6;
    private static final int COBOL_CODE_END = 72;

    private final Dialect dialect;
    private final SourceLanguage language;

    private ProgramReader(SourceLanguage language, Dialect dialect) {
        this.language = language;
        this.dialect = dialect;
    }

    /** Liest den Programmtext mit den Deklarationen aus seiner Gliederung. */
    public static ProgramReading read(Outline outline, String text) {
        Objects.requireNonNull(outline, "outline");
        SourceLanguage language = outline.language();
        Dialect dialect = switch (language) {
            case COBOL -> Dialect.COBOL;
            case NATURAL -> Dialect.NATURAL;
            default -> null;
        };
        if (dialect == null) {
            return ProgramReading.empty(language);
        }
        return new ProgramReader(language, dialect).read(outline.model().getElements(), text == null ? "" : text);
    }

    /** Ob es für diese Sprache eine Programmanalyse gibt. */
    public static boolean supports(SourceLanguage language) {
        return language == SourceLanguage.COBOL || language == SourceLanguage.NATURAL;
    }

    // ---- Lesen ---------------------------------------------------------------------------------------------------

    private ProgramReading read(List<JclElement> elements, String text) {
        Declarations declared = declarations(elements);
        List<Token> tokens = tokens(procedureLines(text));
        List<List<Token>> statements = statements(tokens);
        List<Rule> rules = new ArrayList<>();
        for (Declared state : declared.all) {
            if (STATE_LEVEL.equals(state.level)) {
                rules.add(new Rule(state.line, RuleKind.STATE, state.name, state.name + " (" + stateMeaning(state)
                        + ")", state.parent.isEmpty() ? List.of(state.name) : List.of(state.name, state.parent)));
            }
        }
        Map<String, Integer> uses = new LinkedHashMap<>();
        for (List<Token> statement : statements) {
            accesses(statement, declared, uses);
            rule(statement, declared).ifPresent(rules::add);
        }
        List<String> identifiers = new ArrayList<>();
        declared.all.stream().map(item -> item.name).distinct().forEach(identifiers::add);
        elements.stream().filter(element -> PROCEDURES.contains(element.getType()))
                .map(element -> procedureName(element.getName())).filter(name -> !name.isBlank())
                .forEach(identifiers::add);
        Map<String, Integer> procedureUses = new LinkedHashMap<>();
        for (Token token : tokens) {
            if (token.kind == TokenKind.IDENTIFIER) {
                procedureUses.merge(key(token.text), 1, Integer::sum);
            }
        }
        return new ProgramReading(language, declared.all.stream().map(Declared::toObject).toList(),
                words(identifiers, procedureUses), rules);
    }

    private static String procedureName(String name) {
        String trimmed = name == null ? "" : name.trim();
        return trimmed.toUpperCase(Locale.ROOT).endsWith(" SECTION")
                ? trimmed.substring(0, trimmed.length() - " SECTION".length()).trim() : trimmed;
    }

    /**
     * Alle Deklarationen in Reihenfolge, und je Name (groß geschrieben) die gleichnamigen: COBOL erlaubt denselben
     * Namen in verschiedenen Gruppen, angesprochen als {@code NAME OF GRUPPE}.
     */
    private record Declarations(List<Declared> all, Map<String, List<Declared>> byName) {

        /** Das Datenobjekt zu einem Namen; gleichnamige über die folgenden OF/IN-Angaben, sonst das erste. */
        Declared resolve(String name, List<String> qualifiers) {
            List<Declared> candidates = byName.get(key(name));
            if (candidates == null) {
                return null;
            }
            if (candidates.size() > 1 && !qualifiers.isEmpty()) {
                for (Declared candidate : candidates) {
                    if (candidate.groups.containsAll(qualifiers)) {
                        return candidate;
                    }
                }
            }
            return candidates.getFirst();
        }
    }

    /** Die Namen hinter einem Bezeichner, mit denen er qualifiziert ist ({@code A OF B IN C} → B, C). */
    private static List<String> qualifiers(List<Token> statement, int index) {
        List<String> qualifiers = new ArrayList<>();
        for (int at = index + 1; at + 1 < statement.size(); at += 2) {
            Token link = statement.get(at);
            Token group = statement.get(at + 1);
            if (link.kind != TokenKind.KEYWORD || !("OF".equals(link.upper()) || "IN".equals(link.upper()))
                    || group.kind != TokenKind.IDENTIFIER) {
                break;
            }
            qualifiers.add(key(group.text));
        }
        return qualifiers;
    }

    /** Ob der Bezeichner an dieser Stelle selbst nur eine OF/IN-Angabe eines vorigen ist. */
    private static boolean qualifier(List<Token> statement, int index) {
        if (index == 0) {
            return false;
        }
        Token link = statement.get(index - 1);
        return link.kind == TokenKind.KEYWORD && ("OF".equals(link.upper()) || "IN".equals(link.upper()));
    }

    private Declarations declarations(List<JclElement> elements) {
        Set<JclElementType> data = dialect == Dialect.COBOL ? COBOL_DATA : NATURAL_DATA;
        List<Declared> all = new ArrayList<>();
        Map<String, List<Declared>> byName = new LinkedHashMap<>();
        Map<JclElement, Declared> ofElement = new java.util.IdentityHashMap<>();
        for (JclElement element : elements) {
            if (!data.contains(element.getType()) || element.getName() == null || element.getName().isBlank()
                    || FILLER.equalsIgnoreCase(element.getName())) {
                continue;
            }
            String parent = "";
            String area = "";
            Set<String> groups = new LinkedHashSet<>();
            for (JclElement up = element.getParent(); up != null; up = up.getParent()) {
                if (data.contains(up.getType())) {
                    if (parent.isEmpty()) {
                        parent = up.getName();
                    }
                    if (up.getName() != null) {
                        groups.add(key(up.getName()));
                    }
                } else {
                    area = up.getName();
                    break;
                }
            }
            String level = Objects.toString(element.getParameter("LEVEL"), "");
            String format = element.getType() == JclElementType.NAT_DATA_VIEW
                    ? "VIEW OF " + Objects.toString(element.getParameter("OF"), "")
                    : first(element.getParameter("PIC"), element.getParameter("FORMAT"));
            String value = first(element.getParameter("VALUE"), element.getParameter("CONST"),
                    element.getParameter("INIT"));
            Declared item = new Declared(element.getName(), area, level, format, value, parent,
                    Math.max(0, element.getLineNumber()), groups, ofElement.get(element.getParent()));
            ofElement.put(element, item);
            all.add(item);
            byName.computeIfAbsent(key(element.getName()), ignored -> new ArrayList<>()).add(item);
        }
        return new Declarations(List.copyOf(all), byName);
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String stateMeaning(Declared state) {
        String field = state.parent.isEmpty() ? "?" : state.parent;
        return state.value.isEmpty() ? field : field + " = " + state.value;
    }

    // ---- Ablaufteil ----------------------------------------------------------------------------------------------

    private record Line(int number, String code) {
    }

    /** Nur die Zeilen des Ablaufteils, ohne Kommentare und ohne Folgenummern. */
    private List<Line> procedureLines(String text) {
        List<Line> result = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        boolean procedure = false;
        boolean inDefine = false;
        for (int index = 0; index < lines.length; index++) {
            String raw = lines[index];
            int number = index + 1;
            if (dialect == Dialect.COBOL) {
                String code = cobolCode(raw);
                if (code == null) {
                    continue;
                }
                if (!procedure) {
                    Matcher division = PROCEDURE_DIVISION.matcher(code);
                    if (division.find()) {
                        procedure = true;
                        // Die USING-Liste der PROCEDURE DIVISION nennt Parameter, sie liest sie nicht.
                        int period = code.indexOf('.', division.end());
                        if (period >= 0) {
                            result.add(new Line(number, code.substring(period + 1)));
                        }
                    }
                    continue;
                }
                result.add(new Line(number, code));
            } else {
                String code = naturalCode(raw);
                if (code == null) {
                    continue;
                }
                if (!inDefine && DEFINE_DATA.matcher(code).find()) {
                    inDefine = !END_DEFINE.matcher(code).find();
                    continue;
                }
                if (inDefine) {
                    if (END_DEFINE.matcher(code).find()) {
                        inDefine = false;
                    }
                    continue;
                }
                result.add(new Line(number, code));
            }
        }
        return result;
    }

    /** Der Code einer COBOL-Zeile; {@code null} für Kommentare. Festformat an der Folgenummer erkannt. */
    private static String cobolCode(String raw) {
        if (raw.length() > COBOL_INDICATOR_COLUMN && SEQUENCE_AREA.matcher(raw).matches()) {
            char indicator = raw.charAt(COBOL_INDICATOR_COLUMN);
            if (indicator == '*' || indicator == '/') {
                return null;
            }
            String code = raw.substring(COBOL_INDICATOR_COLUMN + 1, Math.min(raw.length(), COBOL_CODE_END));
            return stripFloatingComment(code);
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("*")) {
            return null;
        }
        return stripFloatingComment(raw);
    }

    private static String stripFloatingComment(String code) {
        int comment = outsideStrings(code, "*>");
        return comment < 0 ? code : code.substring(0, comment);
    }

    /** Der Code einer Natural-Zeile; {@code null} für Kommentarzeilen. */
    private static String naturalCode(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("*") || trimmed.startsWith("/*")) {
            return null;
        }
        int comment = outsideStrings(raw, "/*");
        return comment < 0 ? raw : raw.substring(0, comment);
    }

    private static int outsideStrings(String code, String marker) {
        char quote = 0;
        for (int index = 0; index < code.length(); index++) {
            char c = code.charAt(index);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (code.startsWith(marker, index)) {
                return index;
            }
        }
        return -1;
    }

    private enum TokenKind { IDENTIFIER, KEYWORD, LITERAL, SYMBOL, PERIOD, LINE }

    private record Token(TokenKind kind, String text, int line) {
        String upper() {
            return text.toUpperCase(Locale.ROOT);
        }
    }

    private List<Token> tokens(List<Line> lines) {
        List<Token> tokens = new ArrayList<>();
        for (Line line : lines) {
            tokens.add(new Token(TokenKind.LINE, "", line.number));
            Matcher matcher = dialect.token.matcher(line.code);
            while (matcher.find()) {
                String text = matcher.group();
                if (text.isBlank()) {
                    continue;
                }
                TokenKind kind;
                if (matcher.group("literal") != null || matcher.group("number") != null) {
                    kind = TokenKind.LITERAL;
                } else if (matcher.group("name") != null) {
                    kind = dialect.keywords.contains(text.toUpperCase(Locale.ROOT)) ? TokenKind.KEYWORD
                            : TokenKind.IDENTIFIER;
                } else if (".".equals(text)) {
                    kind = TokenKind.PERIOD;
                } else {
                    kind = TokenKind.SYMBOL;
                }
                tokens.add(new Token(kind, text, line.number));
            }
        }
        return tokens;
    }

    /**
     * Teilt den Ablaufteil in Anweisungen: jede beginnt an einem Verb; bei COBOL endet eine auch am Punkt, bei
     * Natural beginnt jede Zeile eine neue, außer sie setzt die vorige fort (AND, OR, TO …).
     */
    private List<List<Token>> statements(List<Token> tokens) {
        List<List<Token>> statements = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        boolean lineStart = false;
        for (Token token : tokens) {
            if (token.kind == TokenKind.LINE) {
                lineStart = true;
                continue;
            }
            boolean starts = token.kind == TokenKind.KEYWORD && dialect.verbs.contains(token.upper());
            if (dialect == Dialect.NATURAL && lineStart && (token.kind == TokenKind.KEYWORD
                    || token.kind == TokenKind.IDENTIFIER) && !dialect.continuations.contains(token.upper())) {
                starts = true;
            }
            lineStart = false;
            if (token.kind == TokenKind.PERIOD) {
                close(statements, current);
                current = new ArrayList<>();
                continue;
            }
            if (starts) {
                close(statements, current);
                current = new ArrayList<>();
            }
            current.add(token);
        }
        close(statements, current);
        return statements;
    }

    private static void close(List<List<Token>> statements, List<Token> current) {
        if (!current.isEmpty()) {
            statements.add(current);
        }
    }

    /** Wohin eine Anweisung schreibt: hinter (oder vor) einem Schlüsselwort, oder vor einer Zuweisung. */
    private record Target(String keyword, boolean after) {
    }

    private void accesses(List<Token> statement, Declarations declared, Map<String, Integer> uses) {
        String verb = statement.getFirst().upper();
        int write = -1;
        boolean writeAfter = true;
        // ADD A TO B, SUBTRACT A FROM B …: B ist zugleich Operand, wird also gelesen und gesetzt (ohne GIVING).
        boolean accumulates = false;
        int giving = index(statement, "GIVING");
        int assignment = indexOfSymbol(statement, dialect == Dialect.NATURAL ? Set.of(":=", "=") : Set.of("="));
        boolean assigning = "COMPUTE".equals(verb) || "ASSIGN".equals(verb) || indexOfSymbol(statement,
                Set.of(":=")) >= 0;
        if (giving >= 0) {
            write = giving;
        } else if (assigning && assignment >= 0) {
            write = assignment;
            writeAfter = false;
        } else if (dialect.writesAll.contains(verb)) {
            write = 0;
        } else {
            Target target = dialect.targets.get(verb);
            if (target != null) {
                int at = index(statement, target.keyword);
                if (at >= 0) {
                    write = at;
                    writeAfter = target.after;
                    accumulates = dialect.accumulating.contains(verb);
                }
            } else if ("SET".equals(verb)) {
                int to = index(statement, "TO");
                if (to >= 0) {
                    write = to;
                    writeAfter = false;
                }
            }
        }
        for (int index = 0; index < statement.size(); index++) {
            Token token = statement.get(index);
            if (token.kind != TokenKind.IDENTIFIER) {
                continue;
            }
            if (qualifier(statement, index)) {
                continue;
            }
            Declared item = declared.resolve(token.text, qualifiers(statement, index));
            if (item == null) {
                continue;
            }
            uses.merge(key(token.text), 1, Integer::sum);
            boolean writes = write >= 0 && (writeAfter ? index > write : index < write);
            item.access(writes, token.line);
            if (writes && accumulates) {
                item.access(false, token.line);
            }
            // Ein benannter Zustand (88) liest bzw. setzt sein Feld.
            if (STATE_LEVEL.equals(item.level) && item.group != null) {
                item.group.access(writes, token.line);
            }
        }
    }

    private static int index(List<Token> statement, String keyword) {
        for (int index = 1; index < statement.size(); index++) {
            Token token = statement.get(index);
            if (token.kind == TokenKind.KEYWORD && keyword.equals(token.upper())) {
                return index;
            }
        }
        return -1;
    }

    private static int indexOfSymbol(List<Token> statement, Set<String> symbols) {
        for (int index = 0; index < statement.size(); index++) {
            Token token = statement.get(index);
            if (token.kind == TokenKind.SYMBOL && symbols.contains(token.text)) {
                return index;
            }
        }
        return -1;
    }

    private java.util.Optional<Rule> rule(List<Token> statement, Declarations declared) {
        Token first = statement.getFirst();
        String verb = first.upper();
        RuleKind kind = null;
        if ("IF".equals(verb)) {
            kind = RuleKind.DECISION;
        } else if ("EVALUATE".equals(verb) || "DECIDE".equals(verb)) {
            kind = RuleKind.CASE;
        } else if ("WHEN".equals(verb) || "VALUE".equals(verb) || "NONE".equals(verb)) {
            kind = RuleKind.BRANCH;
        } else if ("REPEAT".equals(verb) || "FOR".equals(verb) || "UNTIL".equals(verb) || "WHILE".equals(verb)
                || "PERFORM".equals(verb) && (index(statement, "UNTIL") >= 0 || index(statement, "VARYING") >= 0
                        || index(statement, "TIMES") >= 0)) {
            kind = RuleKind.LOOP;
        } else if (dialect.calculations.contains(verb) || (verb.equals("ASSIGN") || indexOfSymbol(statement,
                Set.of(":=")) >= 0) && arithmetic(statement)) {
            kind = RuleKind.CALCULATION;
        }
        if (kind == null) {
            return java.util.Optional.empty();
        }
        List<Token> shown = statement;
        int then = index(statement, "THEN");
        if (then > 0) {
            shown = statement.subList(0, then);
        }
        StringBuilder text = new StringBuilder();
        StringBuilder meaning = new StringBuilder();
        Set<String> objects = new LinkedHashSet<>();
        for (int index = 0; index < shown.size(); index++) {
            Token token = shown.get(index);
            append(text, token.text);
            Declared item = token.kind == TokenKind.IDENTIFIER && !qualifier(shown, index)
                    ? declared.resolve(token.text, qualifiers(shown, index)) : null;
            if (item != null) {
                objects.add(item.name);
                if (STATE_LEVEL.equals(item.level)) {
                    append(meaning, token.text + " (" + stateMeaning(item) + ")");
                    if (!item.parent.isEmpty()) {
                        objects.add(item.parent);
                    }
                    continue;
                }
            }
            append(meaning, token.text);
        }
        return java.util.Optional.of(new Rule(first.line, kind, text.toString(), meaning.toString(),
                List.copyOf(objects)));
    }

    private static boolean arithmetic(List<Token> statement) {
        for (Token token : statement) {
            if (token.kind == TokenKind.SYMBOL && ("+".equals(token.text) || "-".equals(token.text)
                    || "*".equals(token.text) || "/".equals(token.text))) {
                return true;
            }
        }
        return false;
    }

    private static void append(StringBuilder builder, String part) {
        if (builder.isEmpty() || part.equals(")") || part.equals(",")
                || builder.charAt(builder.length() - 1) == '(') {
            builder.append(part);
        } else {
            builder.append(' ').append(part);
        }
    }

    // ---- Wörter --------------------------------------------------------------------------------------------------

    private static List<Word> words(List<String> identifiers, Map<String, Integer> uses) {
        Map<String, Integer> counts = new TreeMap<>();
        Map<String, Set<String>> owners = new TreeMap<>();
        for (String identifier : identifiers) {
            int used = uses.getOrDefault(key(identifier), 0);
            for (String part : parts(identifier)) {
                counts.merge(part, used, Integer::sum);
                owners.computeIfAbsent(part, ignored -> new LinkedHashSet<>()).add(identifier);
            }
        }
        return counts.entrySet().stream()
                .map(entry -> new Word(entry.getKey(), entry.getValue(), List.copyOf(owners.get(entry.getKey()))))
                .sorted(Comparator.comparingInt(Word::occurrences).reversed()
                        .thenComparing(Comparator.comparingInt((Word word) -> word.identifiers().size()).reversed())
                        .thenComparing(Word::word))
                .toList();
    }

    /** Die Wortbestandteile eines Bezeichners: Buchstabenfolgen, getrennt an Bindestrich, #, _ und Ziffern. */
    static List<String> parts(String identifier) {
        List<String> parts = new ArrayList<>();
        Matcher matcher = WORD_PART.matcher(identifier.toUpperCase(Locale.ROOT));
        while (matcher.find()) {
            String part = matcher.group();
            if (Character.isLetter(part.charAt(0))) {
                parts.add(part);
            }
        }
        return parts;
    }

    private static String key(String name) {
        return name.toUpperCase(Locale.ROOT);
    }

    // ---- Datenobjekt beim Lesen ----------------------------------------------------------------------------------

    private static final class Declared {
        final String name;
        final String area;
        final String level;
        final String format;
        final String value;
        final String parent;
        final int line;
        /** Die Namen aller umgebenden Gruppen (groß), für {@code NAME OF GRUPPE}. */
        final Set<String> groups;
        /** Die unmittelbar umgebende Gruppe; {@code null} auf oberster Stufe. */
        final Declared group;
        final Set<Integer> writes = new LinkedHashSet<>();
        final Set<Integer> reads = new LinkedHashSet<>();

        Declared(String name, String area, String level, String format, String value, String parent, int line,
                 Set<String> groups, Declared group) {
            this.name = name;
            this.area = area;
            this.level = level;
            this.format = format;
            this.value = value;
            this.parent = parent;
            this.line = line;
            this.groups = Set.copyOf(groups);
            this.group = group;
        }

        void access(boolean write, int at) {
            (write ? writes : reads).add(at);
        }

        DataObject toObject() {
            return new DataObject(name, area, level, format, value, parent, line, List.copyOf(writes),
                    List.copyOf(reads));
        }
    }

    // ---- Sprachen ------------------------------------------------------------------------------------------------

    private enum Dialect {
        COBOL(Pattern.compile("(?<literal>'(?:[^']|'')*'?|\"(?:[^\"]|\"\")*\"?)"
                        // Zahlen vor Namen, damit der Dezimalpunkt in 1.25 kein Satzende ist.
                        + "|(?<number>[0-9]+(?:\\.[0-9]+)?(?![A-Za-z0-9-]))"
                        + "|(?<name>[A-Za-z0-9]+(?:-+[A-Za-z0-9]+)*)"
                        + "|(?<sym>>=|<=|<>|[=<>+\\-*/(),:])|\\."),
                Set.of("ACCEPT", "ADD", "CALL", "CANCEL", "CLOSE", "COMPUTE", "CONTINUE", "DELETE", "DISPLAY",
                        "DIVIDE", "ELSE", "END-IF", "END-EVALUATE", "END-PERFORM", "END-READ", "END-CALL",
                        "END-COMPUTE", "END-SEARCH", "END-STRING", "END-UNSTRING", "EVALUATE", "EXEC", "EXIT", "GO",
                        "GOBACK", "IF", "INITIALIZE", "INSPECT", "MOVE", "MULTIPLY", "OPEN", "PERFORM", "READ",
                        "RELEASE", "RETURN", "REWRITE", "SEARCH", "SET", "SORT", "START", "STOP", "STRING",
                        "SUBTRACT", "UNSTRING", "WHEN", "WRITE"),
                Set.of("TO", "FROM", "BY", "INTO", "GIVING", "THEN", "UNTIL", "VARYING", "TIMES", "ROUNDED",
                        "REMAINDER", "AND", "OR", "NOT", "OF", "IN", "TRUE", "FALSE", "OTHER", "ALSO", "THRU",
                        "THROUGH", "EQUAL", "GREATER", "LESS", "THAN", "IS", "ZERO", "ZEROS", "ZEROES", "SPACE",
                        "SPACES", "HIGH-VALUE", "HIGH-VALUES", "LOW-VALUE", "LOW-VALUES", "AT", "END", "USING",
                        "RETURNING", "CORRESPONDING", "CORR", "INVALID", "KEY", "WITH", "TEST", "BEFORE", "AFTER",
                        "DELIMITED", "SIZE", "ALL", "REPLACING", "TALLYING", "FOR", "LEADING",
                        "CHARACTERS", "INPUT", "OUTPUT", "I-O", "EXTEND", "RUN", "ON", "ERROR", "EXCEPTION",
                        "OVERFLOW", "NEXT", "SENTENCE", "UP", "DOWN", "ADDRESS", "LENGTH", "NUMERIC", "ALPHABETIC",
                        "POSITIVE", "NEGATIVE", "END-EXEC", "SQL", "CICS"),
                Set.of(),
                Map.of("MOVE", new Target("TO", true), "ADD", new Target("TO", true),
                        "SUBTRACT", new Target("FROM", true), "MULTIPLY", new Target("BY", true),
                        "DIVIDE", new Target("INTO", true), "STRING", new Target("INTO", true),
                        "UNSTRING", new Target("INTO", true), "READ", new Target("INTO", true),
                        "RETURN", new Target("INTO", true)),
                Set.of("INITIALIZE", "ACCEPT"),
                Set.of("COMPUTE", "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE"),
                Set.of("ADD", "SUBTRACT", "MULTIPLY", "DIVIDE")),
        NATURAL(Pattern.compile("(?<literal>'(?:[^']|'')*'?|\"(?:[^\"]|\"\")*\"?)"
                        + "|(?<number>[0-9]+(?:[.,][0-9]+)?(?![A-Za-z#@$_-]))"
                        + "|(?<name>[A-Za-z#+&][A-Za-z0-9#@$_-]*|[0-9]+[A-Za-z#@$_-][A-Za-z0-9#@$_-]*)"
                        + "|(?<sym>:=|>=|<=|<>|[=<>+\\-*/(),:])|\\."),
                Set.of("ADD", "ASSIGN", "CALL", "CALLNAT", "CLOSE", "COMPRESS", "COMPUTE", "DECIDE", "DELETE",
                        "DISPLAY", "DIVIDE", "ELSE", "END-DECIDE", "END-FIND", "END-FOR", "END-IF", "END-READ",
                        "END-REPEAT", "END-SUBROUTINE", "END-HISTOGRAM", "ESCAPE", "EXAMINE", "FETCH", "FIND",
                        "FOR", "GET", "HISTOGRAM", "IF", "INPUT", "MOVE", "MULTIPLY", "PERFORM", "PRINT",
                        "READ", "REINPUT", "REPEAT", "RESET", "SEPARATE", "STORE", "SUBTRACT", "UPDATE",
                        "WHEN", "WRITE", "DEFINE", "END", "STOP", "TERMINATE", "BACKOUT"),
                Set.of("TO", "FROM", "BY", "INTO", "GIVING", "THEN", "UNTIL", "WHILE", "ROUNDED", "REMAINDER",
                        "AND", "OR", "NOT", "ON", "WITH", "WHERE", "EQ", "NE", "LT", "LE", "GT", "GE", "MASK",
                        "SCAN", "SUBROUTINE", "NUMBER", "POSITION", "LENGTH", "LEAVING", "NO", "SPACE", "DELIMITER",
                        "DELIMITERS", "ALL", "IGNORE", "OF", "IN", "TRUE", "FALSE", "ANY", "EVERY", "OTHER",
                        "BOTTOM", "TOP", "ROUTINE", "PROGRAM", "LOOP", "THRU", "STARTING", "ENDING", "SEQUENCE",
                        "PHYSICAL", "LOGICAL", "DESCENDING", "ASCENDING", "WORK", "FILE", "RECORD", "USING", "MAP",
                        "VALUE", "VALUES", "NONE", "FIRST",
                        "MARK", "ALARM", "TEXT", "NOTITLE", "NOHDR", "TRANSACTION", "IS", "SPECIFIED", "NULL"),
                Set.of("AND", "OR", "NOT", "TO", "FROM", "BY", "INTO", "GIVING", "THEN", "WITH", "WHERE", "EQ",
                        "NE", "LT", "LE", "GT", "GE", "THRU", "STARTING", "ENDING", "USING", "LEAVING", "DELIMITER",
                        "DELIMITERS"),
                Map.of("MOVE", new Target("TO", true), "ADD", new Target("TO", true),
                        "SUBTRACT", new Target("FROM", true), "MULTIPLY", new Target("BY", false),
                        "DIVIDE", new Target("INTO", true), "COMPRESS", new Target("INTO", true),
                        "SEPARATE", new Target("INTO", true), "EXAMINE", new Target("GIVING", true)),
                Set.of("RESET"),
                Set.of("COMPUTE", "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE"),
                Set.of("ADD", "SUBTRACT", "MULTIPLY", "DIVIDE"));

        final Pattern token;
        final Set<String> verbs;
        final Set<String> keywords;
        final Set<String> continuations;
        final Map<String, Target> targets;
        final Set<String> writesAll;
        final Set<String> calculations;
        /** Rechenverben, deren Ziel ohne GIVING zugleich Operand ist. */
        final Set<String> accumulating;

        Dialect(Pattern token, Set<String> verbs, Set<String> keywords, Set<String> continuations,
                Map<String, Target> targets, Set<String> writesAll, Set<String> calculations,
                Set<String> accumulating) {
            this.token = token;
            this.verbs = verbs;
            Set<String> all = new java.util.HashSet<>(keywords);
            all.addAll(verbs);
            this.keywords = Set.copyOf(all);
            this.continuations = continuations;
            this.targets = targets;
            this.writesAll = writesAll;
            this.calculations = calculations;
            this.accumulating = accumulating;
        }
    }
}
