package com.aresstack.spaceharvester.mainframe.reading;

import com.aresstack.spaceharvester.mainframe.cobol.CobolAnalyzer;
import com.aresstack.spaceharvester.mainframe.cobol.CobolSource;
import com.aresstack.spaceharvester.mainframe.cobol.CopybookResolver;
import com.aresstack.spaceharvester.mainframe.outline.Outline;
import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.DataObject;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.Rule;
import com.aresstack.spaceharvester.mainframe.reading.ProgramReading.RuleKind;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProgramReaderTest {

    private static final String NATURAL = """
            DEFINE DATA
            PARAMETER
            1 #KUNDEN-NR (N8)
            LOCAL
            1 #RABATT-SATZ (P3.2) INIT <0>
            1 #BRUTTO-BETRAG (P9.2)
            1 #NETTO-BETRAG (P9.2)
            1 KUNDE-V VIEW OF KUNDE
              2 KUNDEN-STATUS
            END-DEFINE
            * Rabatt nach Kundenstatus
            FIND KUNDE-V WITH KUNDEN-NR = #KUNDEN-NR
              DECIDE ON FIRST VALUE OF KUNDEN-STATUS
                VALUE 'G'
                  #RABATT-SATZ := 10
                VALUE 'S'
                  MOVE 5 TO #RABATT-SATZ
                NONE
                  RESET #RABATT-SATZ
              END-DECIDE
            END-FIND
            IF #BRUTTO-BETRAG > 1000 /* Großauftrag
              COMPUTE #NETTO-BETRAG = #BRUTTO-BETRAG - #BRUTTO-BETRAG * #RABATT-SATZ / 100
            END-IF
            END
            """;

    @Test
    void naturalDataObjectsKnowWhereTheyAreSetAndRead() {
        ProgramReading reading = ProgramReader.read(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT"),
                NATURAL);

        assertThat(reading.dataObjects()).extracting(DataObject::name)
                .containsExactly("#KUNDEN-NR", "#RABATT-SATZ", "#BRUTTO-BETRAG", "#NETTO-BETRAG", "KUNDE-V",
                        "KUNDEN-STATUS");
        DataObject rabatt = object(reading, "#RABATT-SATZ");
        assertThat(rabatt.area()).isEqualTo("LOCAL");
        assertThat(rabatt.format()).isEqualTo("P3.2");
        assertThat(rabatt.writes()).containsExactly(15, 17, 19);
        assertThat(rabatt.reads()).containsExactly(23);
        assertThat(object(reading, "#NETTO-BETRAG").writes()).containsExactly(23);
        assertThat(object(reading, "#NETTO-BETRAG").reads()).isEmpty();
        assertThat(object(reading, "#BRUTTO-BETRAG").reads()).containsExactly(22, 23);
        assertThat(object(reading, "#KUNDEN-NR").reads()).containsExactly(12);
        assertThat(object(reading, "KUNDE-V").format()).isEqualTo("VIEW OF KUNDE");
        assertThat(object(reading, "KUNDEN-STATUS").parent()).isEqualTo("KUNDE-V");
    }

    @Test
    void naturalRulesShowDecisionsCasesAndCalculations() {
        ProgramReading reading = ProgramReader.read(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT"),
                NATURAL);

        assertThat(reading.rules()).extracting(Rule::line, Rule::kind).containsExactly(
                org.assertj.core.groups.Tuple.tuple(13, RuleKind.CASE),
                org.assertj.core.groups.Tuple.tuple(14, RuleKind.BRANCH),
                org.assertj.core.groups.Tuple.tuple(16, RuleKind.BRANCH),
                org.assertj.core.groups.Tuple.tuple(18, RuleKind.BRANCH),
                org.assertj.core.groups.Tuple.tuple(22, RuleKind.DECISION),
                org.assertj.core.groups.Tuple.tuple(23, RuleKind.CALCULATION));
        Rule decision = reading.rules().get(4);
        assertThat(decision.statement()).isEqualTo("IF #BRUTTO-BETRAG > 1000");
        assertThat(decision.objects()).containsExactly("#BRUTTO-BETRAG");
        assertThat(reading.rules().get(5).objects()).containsExactly("#NETTO-BETRAG", "#BRUTTO-BETRAG",
                "#RABATT-SATZ");
    }

    @Test
    void identifierWordsAreCountedByUse() {
        ProgramReading reading = ProgramReader.read(Outline.parse(SourceLanguage.NATURAL, NATURAL, "LIB/RABATT"),
                NATURAL);

        var betrag = reading.words().stream().filter(word -> word.word().equals("BETRAG")).findFirst().orElseThrow();
        assertThat(betrag.identifiers()).containsExactly("#BRUTTO-BETRAG", "#NETTO-BETRAG");
        assertThat(betrag.occurrences()).isEqualTo(4);
        assertThat(reading.words().getFirst().word()).isEqualTo("BETRAG");
        assertThat(ProgramReader.parts("#KUNDEN-NR2")).containsExactly("KUNDEN", "NR");
    }

    private static final String COBOL = """
                   IDENTIFICATION DIVISION.
                   PROGRAM-ID. RABATT.
                   DATA DIVISION.
                   WORKING-STORAGE SECTION.
                   01  KD-SATZ.
                       05  KD-STATUS        PIC X.
                           88  KD-GOLD      VALUE 'G'.
                       05  KD-UMSATZ        PIC 9(7)V99.
                   01  WS-RABATT            PIC 9(2) VALUE ZERO.
                   PROCEDURE DIVISION.
                  * Rabatt berechnen
                   HAUPT.
                       IF KD-GOLD
                          AND KD-UMSATZ > 1000
                           MOVE 10 TO WS-RABATT
                       ELSE
                           COMPUTE WS-RABATT = KD-UMSATZ / 1000
                       END-IF
                       SET KD-GOLD TO TRUE
                       GOBACK.
            """;

    @Test
    void cobolNamedStatesAreResolvedInDecisions() {
        CobolSource source = CobolSource.fixed("RABATT", COBOL);
        CopybookResolver none = (including, name, library) -> Optional.empty();
        Outline outline = Outline.fromCobolAnalysis(source, CobolAnalyzer.proLeap().analyze(source, none));

        ProgramReading reading = ProgramReader.read(outline, COBOL);

        DataObject gold = object(reading, "KD-GOLD");
        assertThat(gold.level()).isEqualTo("88");
        assertThat(gold.parent()).isEqualTo("KD-STATUS");
        assertThat(object(reading, "KD-STATUS").reads()).containsExactly(13);
        assertThat(object(reading, "KD-STATUS").writes()).containsExactly(19);
        assertThat(object(reading, "WS-RABATT").writes()).containsExactly(15, 17);
        assertThat(object(reading, "KD-UMSATZ").reads()).containsExactly(14, 17);
        List<Rule> rules = reading.rules();
        assertThat(rules.getFirst().kind()).isEqualTo(RuleKind.STATE);
        assertThat(rules.getFirst().meaning()).isEqualTo("KD-GOLD (KD-STATUS = 'G')");
        Rule decision = rules.stream().filter(rule -> rule.kind() == RuleKind.DECISION).findFirst().orElseThrow();
        assertThat(decision.line()).isEqualTo(13);
        assertThat(decision.meaning()).isEqualTo("IF KD-GOLD (KD-STATUS = 'G') AND KD-UMSATZ > 1000");
        assertThat(decision.objects()).containsExactly("KD-GOLD", "KD-STATUS", "KD-UMSATZ");
        assertThat(rules).extracting(Rule::kind).contains(RuleKind.CALCULATION);
    }

    @Test
    void otherLanguagesHaveNoProgramReading() {
        assertThat(ProgramReader.read(Outline.parse(SourceLanguage.JCL, "//JOB1 JOB\n", "J"), "//JOB1 JOB\n")
                .isEmpty()).isTrue();
    }

    private static DataObject object(ProgramReading reading, String name) {
        return reading.dataObjects().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }
}
