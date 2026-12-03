package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.source.KnowledgeTextSegmentation;
import com.aresstack.spaceharvester.application.passages.OpenNlpSentenceSegmenter;
import com.aresstack.spaceharvester.application.passages.SentenceSegmenter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static com.aresstack.spaceharvester.application.deadlines.DeadlineFieldKeys.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Regex-Stufe an einem erfundenen Erlass; alle Nummern, Namen und Daten sind ausgedacht. */
class IdentifierExtractorTest {

    private static final SentenceSegmenter SENTENCES = OpenNlpSentenceSegmenter.german(
            SentenceSegmenter.splitter(KnowledgeTextSegmentation.defaults()));
    private static final DocumentRef DOC = new DocumentRef("test", "erlass-1", "v1");

    private static final String DECREE = """
            Bundesministerium für Beispielwesen
            Referat Z 9
            Geschäftszeichen: Z 9 - H 4711/26/10001 :001
            DOK 2026/0123456
            Musterstadt, 14. August 2026
            Betreff: Abwicklung von Vorschuss- und Verwahrungskonten
            Bezug: Erlass vom 12.03.2025 – Z 9 - H 4711/25/10003
            Bezug: Rundschreiben vom 02.01.2026

            1. Vorschussbuch, Abschnitt 1, Unterabschnitt 2
            Bewirtschafternummer: 0991 2340
            Objektkonto: 8817 2201
            Buchungsstelle: 0101 3711
            Die offenen Beträge sind jeweils für jede einzelne Zahlung spätestens bis zum 31.03.2027
            auszugleichen. Eine Verlängerung der Frist wurde beantragt.

            2. Verwahrungsbuch, Abschnitt 3
            Bewirtschafternummer: 09912341
            Objektkonto: 8817 2299
            Es handelt sich um durchlaufende Gelder.
            Die Verwahrung darf nicht über das Ende des zweiten folgenden Haushaltsjahres hinaus bestehen.
            Die Verlängerung wird hiermit genehmigt.
            """;

    /**
     * Ein Erlass in Briefform mit dem Aufbau einer echten Seite: Absenderblock, Datum allein in der Zeile, Betreff
     * ohne Beschriftung mit Kennzeichen darin, eine Nummer über das Zeilenende, Silbentrennung, Nummern in Klammern,
     * Sachbuchkontonummer in eigener Zeile.
     */
    private static final String LETTER = """
            ABDRUCK

            Bundesministerium
            für Beispielwesen

            Bundesministerium für Beispielwesen, 00000 Musterstadt
            Nur per E-Mail

            Musterbehörde
            - Referat M 1 -

            Beispielstraße 1
            00000 Musterstadt
            Bearbeitet von:
            N. N.
            Referat: Z 9
            Tel. +49 00 00 000-0000
            postfach@example.invalid
            www.example.invalid
            14. August 2026

            Vorschuss- und Verwahrungskonten;
            Einrichtung Einzelvorschusskonto 07 55 1234 (VO-BSP) bei der Bewirtschafternummer 099 12
            345 (Musterbehörde)
            Bezug: Ihr Antrag vom 3. August 2026;
            Rundschreiben vom 5. Mai 2022 - Z 9 - H 4711/22/10002 :001 (2022/0123456) –

            GZ: Z 9 - H 4711/26/10001 :001
            DOK: ABC.1234.200.1.7654321
            Seite 1 von 2
            (bei Antwort bitte GZ und DOK angeben)

            Sehr geehrte Damen und Herren,

            ich habe die Kasse gebeten, für die bewirtschaftende Stelle Musterbehörde mit der
            Bewirtschafternummer 099 12 345 im Vorschussbuch im Abschnitt 3 (9099 0000 55) Unter-
            abschnitt 5 (07 55 1234) ein Einzelvorschusskonto mit der Sachbuchkontonummer

            099 12 345/07 55 1234

            bei der Musterkasse einzurichten.

            Das Vorschusskonto 07 55 1234 darf nur für hinterlegte Sicherheiten genutzt werden.

            Ein Vorschuss ist so schnell wie möglich, grundsätzlich im Haushaltsjahr seiner Entstehung
            auszugleichen. Bei den hinterlegten Sicherheiten handelt es sich um durchlaufende Gelder
            gem. Nr. 2.4 VO/VW-RiB. Nur die Erstattungen sind als Ausgaben im Haushalt zu buchen.
            """;

    private final IdentifierExtractor extractor = new IdentifierExtractor(SENTENCES);

    @Test
    void readsDocumentFactsOnlyFromTheHeader() {
        DocumentAnalysis result = extract(DECREE);

        AnalysisSection document = section(result, "", SECTION_DOCUMENT);
        assertThat(value(document, FILE_REFERENCE)).contains("Z 9 - H 4711/26/10001 :001");
        assertThat(value(document, DOK_ID)).contains("2026/0123456");
        assertThat(value(document, DOCUMENT_DATE)).contains("2026-08-14");
        assertThat(value(document, DIVISION)).contains("Z 9");
        assertThat(document.fields()).filteredOn(f -> f.key().equals(REFERENCED_DOCUMENT)).hasSize(2)
                .allMatch(f -> f.status() == FieldStatus.EXPLICIT)
                .extracting(ExtractedField::group).containsExactly("bezug-1", "bezug-2");
        assertThat(result.processors()).containsExactly(IdentifierExtractor.PROCESSOR);
    }

    @Test
    void separatesMattersAndNeverMixesTheirValues() {
        DocumentAnalysis result = extract(DECREE);

        AnalysisSection first = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        AnalysisSection second = section(result, "sachverhalt-2", SECTION_ACCOUNT);
        assertThat(first.matter()).isEqualTo("1. Vorschussbuch, Abschnitt 1, Unterabschnitt 2");
        assertThat(value(first, BOOK)).contains(BOOK_ADVANCE);
        assertThat(value(first, MANAGER_NUMBER)).contains("09912340");
        assertThat(value(first, OBJECT_ACCOUNT)).contains("88172201");
        assertThat(value(first, BOOKING_POINT)).contains("01013711");
        assertThat(value(first, SECTION)).contains("1");
        assertThat(value(first, SUBSECTION)).contains("2");
        assertThat(value(first, ACCOUNT_CATEGORY)).isEmpty();

        assertThat(value(second, BOOK)).contains(BOOK_CUSTODY);
        assertThat(value(second, MANAGER_NUMBER)).contains("09912341");
        assertThat(value(second, SECTION)).contains("3");
        assertThat(value(second, BOOKING_POINT)).isEmpty();
        assertThat(value(second, ACCOUNT_CATEGORY)).contains(CATEGORY_PASS_THROUGH);

        ExtractedField manager = field(first, MANAGER_NUMBER).orElseThrow();
        assertThat(manager.rawValue()).isEqualTo("0991 2340");
        assertThat(DECREE.substring(manager.source().start(), manager.source().end())).isEqualTo("0991 2340");
        assertThat(manager.origin()).isEqualTo(ExtractionOrigin.REGEX);
        assertThat(manager.verified()).isTrue();
    }

    @Test
    void readsDeadlineStatementsWithModalityNegationAndQualifier() {
        DocumentAnalysis result = extract(DECREE);

        AnalysisSection first = section(result, "sachverhalt-1", SECTION_DEADLINES);
        ExtractedField statement = field(first, DEADLINE_STATEMENT).orElseThrow();
        assertThat(statement.group()).isEqualTo("frist-1");
        assertThat(statement.value()).startsWith("Die offenen Beträge").endsWith("auszugleichen.");
        assertThat(value(first, DEADLINE_END)).contains("2027-03-31");
        assertThat(value(first, DEADLINE_REFERENCE)).contains(REFERS_TO_PAYMENT);
        ExtractedField requested = field(first, DEADLINE_EXTENSION).orElseThrow();
        assertThat(requested.qualifier()).isEqualTo(Qualifier.REQUESTED);
        assertThat(requested.group()).isEqualTo("frist-2");

        AnalysisSection second = section(result, "sachverhalt-2", SECTION_DEADLINES);
        ExtractedField custody = field(second, DEADLINE_STATEMENT).orElseThrow();
        assertThat(custody.note()).contains("Modalverb duerfen").contains("verneint");
        assertThat(value(second, DEADLINE_END)).as("nie berechnet").isEmpty();
        assertThat(field(second, DEADLINE_EXTENSION).orElseThrow().qualifier()).isEqualTo(Qualifier.GRANTED);
    }

    @Test
    void contradictoryBooksInOneMatterStayVisible() {
        DocumentAnalysis result = extract("""
                Abschnitt 4
                Bewirtschafternummer: 1111
                Die Beträge werden im Vorschussbuch und im Verwahrungsbuch geführt.
                """);

        AnalysisSection matter = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        assertThat(matter.fields()).filteredOn(f -> f.key().equals(BOOK)).hasSize(2)
                .allMatch(f -> f.status() == FieldStatus.CONFLICT);
    }

    @Test
    void negatedPassThroughAndUnclearExtensionAreNotRead() {
        DocumentAnalysis result = extract("""
                Vorschussbuch
                Objektkonto: 2222
                Es handelt sich nicht um durchlaufende Gelder.
                Die beantragte Verlängerung der Frist wurde genehmigt.
                """);

        assertThat(value(section(result, "sachverhalt-1", SECTION_ACCOUNT), ACCOUNT_CATEGORY)).isEmpty();
        ExtractedField extension = field(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_EXTENSION)
                .orElseThrow();
        assertThat(extension.qualifier()).as("Antrag ist nie Genehmigung").isEqualTo(Qualifier.NONE);
        assertThat(extension.note()).contains("bitte prüfen");
    }

    @Test
    void aBindingExtensionCountsAsGrantedAPossibilityDoesNot() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 3333
                Die Frist wird bis zum 30.06.2028 verlängert.

                2. Verwahrungsbuch
                Objektkonto: 4444
                Eine Verlängerung der Frist ist möglich.
                """);

        assertThat(field(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_EXTENSION).orElseThrow()
                .qualifier()).as("verbindlich ausgesprochen").isEqualTo(Qualifier.GRANTED);
        assertThat(field(section(result, "sachverhalt-2", SECTION_DEADLINES), DEADLINE_EXTENSION).orElseThrow()
                .qualifier()).as("nur möglich").isEqualTo(Qualifier.NONE);
    }

    @Test
    void anApprovalInTheFirstPersonCountsAsGranted() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 3333
                Der Verlängerung der Frist bis zum 30.06.2028 stimme ich zu.

                2. Verwahrungsbuch
                Objektkonto: 4444
                Der Verlängerung der Frist stimme ich nicht zu.

                3. Vorschussbuch
                Objektkonto: 5555
                Ihrem Antrag auf Verlängerung der Frist stimme ich zu.

                4. Verwahrungsbuch
                Objektkonto: 6666
                Die Ausnahme von der Frist genehmige ich bis zum 31.03.2028.

                5. Vorschussbuch
                Objektkonto: 7777
                Gegen die Verlängerung der Frist bis zum 30.06.2028 habe ich keine Bedenken.
                """);

        assertThat(field(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_EXTENSION).orElseThrow()
                .qualifier()).as("„stimme ich zu“ ist die Genehmigung").isEqualTo(Qualifier.GRANTED);
        ExtractedField refused = field(section(result, "sachverhalt-2", SECTION_DEADLINES), DEADLINE_EXTENSION)
                .orElseThrow();
        assertThat(refused.qualifier()).isEqualTo(Qualifier.NONE);
        assertThat(refused.note()).contains("verneint");
        ExtractedField withRequest = field(section(result, "sachverhalt-3", SECTION_DEADLINES), DEADLINE_EXTENSION)
                .orElseThrow();
        assertThat(withRequest.qualifier()).as("Antrag und Genehmigung im selben Satz wie beim Genehmigungswort")
                .isEqualTo(Qualifier.NONE);
        assertThat(withRequest.note()).contains("bitte prüfen");
        assertThat(field(section(result, "sachverhalt-4", SECTION_DEADLINES), DEADLINE_EXCEPTION).orElseThrow()
                .qualifier()).isEqualTo(Qualifier.GRANTED);
        ExtractedField noObjection = field(section(result, "sachverhalt-5", SECTION_DEADLINES), DEADLINE_EXTENSION)
                .orElseThrow();
        assertThat(noObjection.qualifier()).as("„keine Bedenken“ stimmt zu").isEqualTo(Qualifier.GRANTED);
        assertThat(noObjection.note()).as("und ist keine Verneinung").doesNotContain("verneint");
    }

    @Test
    void secondAccountStartsANewMatterWithoutHeading() {
        DocumentAnalysis result = extract("""
                Betreff: Konten im Vorschussbuch
                Bewirtschafternummer: 1111
                Objektkonto: 1234
                Bewirtschafternummer: 2222
                Objektkonto: 5678
                """);

        assertThat(value(section(result, "", SECTION_DOCUMENT), SUBJECT)).contains("Konten im Vorschussbuch");
        assertThat(value(section(result, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT)).contains("1234");
        assertThat(value(section(result, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT)).contains("5678");
        assertThat(section(result, "sachverhalt-1", SECTION_ACCOUNT).matter()).isEqualTo("Sachverhalt 1");
    }

    @Test
    void sentencesWithoutRuleAreNoDeadlineStatements() {
        assertThat(IdentifierExtractor.isDeadlineSentence("Die Frist endete im letzten Jahr.")).isFalse();
        assertThat(IdentifierExtractor.isDeadlineSentence("Die Abrechnung ist bis zum 30.06.2027 vorzulegen."))
                .isTrue();
        assertThat(IdentifierExtractor.isDeadlineSentence("Das Konto muss innerhalb eines Monats ausgeglichen werden."))
                .isTrue();
        assertThat(IdentifierExtractor.isDeadlineSentence(
                "Umbuchungen können nur innerhalb des gleichen Sachbuchs vorgenommen werden."))
                .as("innerhalb ohne Zeiteinheit ist kein Fristsignal").isFalse();
        assertThat(IdentifierExtractor.isDeadlineSentence(
                "Der Ausgleich erfolgt spätestens zwei Jahre nach der Buchung.")).as("Regelverb statt Modalverb")
                .isTrue();
        assertThat(IdentifierExtractor.isDeadlineSentence("Diese Regelung gilt bis zum 31.12.2028."))
                .as("Geltungsdauer, keine Frist").isFalse();
    }

    @Test
    void truncatedTextIsNoted() {
        DocumentAnalysis result = extractor.extract(new AnalysisInput(DOC, "", "", "Abschnitt 1", true),
                DocumentAnalysis.notAnalyzed(DOC));

        assertThat(result.notes()).singleElement().satisfies(note -> assertThat(note.code().name())
                .isEqualTo("TEXT_TRUNCATED"));
    }

    // --- Erlass in Briefform ---------------------------------------------------------------------------------

    @Test
    void theHeadOfALetterEndsAtTheSalutation() {
        DocumentAnalysis result = extract(LETTER);

        AnalysisSection document = section(result, "", SECTION_DOCUMENT);
        assertThat(value(document, FILE_REFERENCE)).as("trotz Kennzeichen im Betreff").contains(
                "Z 9 - H 4711/26/10001 :001");
        assertThat(value(document, DOK_ID)).as("Kennung mit Buchstaben").contains("ABC.1234.200.1.7654321");
        assertThat(value(document, DOCUMENT_DATE)).as("Datum allein in der Zeile").contains("2026-08-14");
        assertThat(value(document, DIVISION)).contains("Z 9");
        ExtractedField subject = field(document, SUBJECT).orElseThrow();
        assertThat(subject.value()).as("Absatz vor dem Bezug").isEqualTo("Vorschuss- und Verwahrungskonten; Einrichtung"
                + " Einzelvorschusskonto 07 55 1234 (VO-BSP) bei der Bewirtschafternummer 099 12 345 (Musterbehörde)");
        assertThat(subject.status()).as("ohne Beschriftung nur abgeleitet").isEqualTo(FieldStatus.DERIVED);
        assertThat(fields(document, REFERENCED_DOCUMENT)).extracting(ExtractedField::value).containsExactly(
                "Ihr Antrag vom 3. August 2026",
                "Rundschreiben vom 5. Mai 2022 - Z 9 - H 4711/22/10002 :001 (2022/0123456)");
        assertThat(fields(document, DOCUMENT_CLASS)).as("ein Einzelfall wird nicht eingeordnet").isEmpty();
    }

    @Test
    void theBodyOfALetterIsOneMatterWithAllItsIdentifiers() {
        DocumentAnalysis result = extract(LETTER);

        assertThat(matterIds(result)).as("Betreff, Silbentrennung und Kontowort beginnen keinen Sachverhalt")
                .containsExactly("sachverhalt-1");
        AnalysisSection account = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        assertThat(account.fields()).noneMatch(f -> f.status() == FieldStatus.CONFLICT);
        assertThat(fields(account, MANAGER_NUMBER)).extracting(ExtractedField::value).containsExactly("09912345");
        assertThat(value(account, BOOK)).contains(BOOK_ADVANCE);
        assertThat(value(account, SECTION)).contains("3");
        ExtractedField subsection = field(account, SUBSECTION).orElseThrow();
        assertThat(subsection.value()).as("Silbentrennung am Zeilenende").isEqualTo("5");
        assertThat(LETTER.substring(subsection.source().start(), subsection.source().end()))
                .as("Fundstelle gilt im Originaltext").isEqualTo("Unter-\nabschnitt 5");
        ExtractedField bookingPoint = field(account, BOOKING_POINT).orElseThrow();
        assertThat(bookingPoint.value()).as("Nummer in Klammern hinter dem Abschnitt").isEqualTo("9099000055");
        assertThat(bookingPoint.status()).isEqualTo(FieldStatus.DERIVED);
        ExtractedField objectAccount = field(account, OBJECT_ACCOUNT).orElseThrow();
        assertThat(objectAccount.value()).as("Nummer hinter dem Kontowort").isEqualTo("07551234");
        assertThat(objectAccount.status()).isEqualTo(FieldStatus.DERIVED);
        assertThat(objectAccount.note()).contains("Vorschusskonto");
        assertThat(value(account, LEDGER_ACCOUNT)).as("Wert in eigener Zeile").contains("0991234507551234");
        assertThat(value(account, ACCOUNT_CATEGORY)).contains(CATEGORY_PASS_THROUGH);
    }

    @Test
    void theFrameworkRuleWithoutSignalWordIsADeadlineStatement() {
        DocumentAnalysis result = extract(LETTER);

        assertThat(fields(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_STATEMENT))
                .extracting(ExtractedField::value)
                .anyMatch(value -> value.startsWith("Ein Vorschuss ist so schnell wie möglich, grundsätzlich im"
                        + " Haushaltsjahr seiner Entstehung auszugleichen."));
    }

    @Test
    void thePartsOfALetterAreTheHeadWithTheSalutationAndTheBody() {
        List<DocumentPart> parts = IdentifierExtractor.parts(new AnalysisInput(DOC, "", "", LETTER, false));

        assertThat(parts).extracting(DocumentPart::matterId).containsExactly("", "sachverhalt-1");
        assertThat(parts.get(0).of(LETTER)).contains("GZ: Z 9").contains("Sehr geehrte").doesNotContain("ich habe");
        assertThat(parts.get(1).of(LETTER)).startsWith("ich habe die Kasse gebeten").endsWith("zu buchen.\n");
    }

    @Test
    void aNumberRunningOverTheLineEndIsReadWhole() {
        String text = """
                Betreff: Einrichtung eines Kontos bei der Bewirtschafternummer 099 12
                345 (Musterbehörde)

                Sehr geehrte Damen und Herren,

                das Konto wird im Vorschussbuch geführt.
                """;

        ExtractedField manager = field(section(extract(text), "sachverhalt-1", SECTION_ACCOUNT), MANAGER_NUMBER)
                .orElseThrow();
        assertThat(manager.value()).as("nicht nach fünf Ziffern abgeschnitten").isEqualTo("09912345");
        assertThat(manager.note()).contains("Zeilenende");
        assertThat(manager.source().section()).isEqualTo("Betreff");
        assertThat(text.substring(manager.source().start(), manager.source().end())).isEqualTo("099 12\n345");
    }

    @Test
    void aSecondAccountInANewParagraphStartsANewMatter() {
        DocumentAnalysis result = extract("""
                Musterstadt, 14. August 2026
                Betreff: Einrichtung von Konten

                Sehr geehrte Damen und Herren,

                für die Bewirtschafternummer 0991 2345 wird im Vorschussbuch ein Konto eingerichtet.

                Für die Bewirtschafternummer 0991 2346 wird im Verwahrungsbuch ein Konto eingerichtet. Es handelt
                sich um durchlaufende Gelder.

                Die Bewirtschafternummer 0991 2346 bleibt unverändert.
                """);

        assertThat(matterIds(result)).as("dieselbe Nummer noch einmal ist kein dritter Sachverhalt")
                .containsExactly("sachverhalt-1", "sachverhalt-2");
        AnalysisSection first = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        AnalysisSection second = section(result, "sachverhalt-2", SECTION_ACCOUNT);
        assertThat(value(first, MANAGER_NUMBER)).contains("09912345");
        assertThat(value(first, BOOK)).contains(BOOK_ADVANCE);
        assertThat(value(first, ACCOUNT_CATEGORY)).isEmpty();
        assertThat(value(second, MANAGER_NUMBER)).contains("09912346");
        assertThat(value(second, BOOK)).contains(BOOK_CUSTODY);
        assertThat(value(second, ACCOUNT_CATEGORY)).contains(CATEGORY_PASS_THROUGH);
    }

    // --- Kontowort: Beleg für ein weiteres Konto, nie ein Anfang ----------------------------------------------

    @Test
    void twoAccountWordsInTwoParagraphsAreTwoMatters() {
        String text = letter("""
                für das Vorschusskonto 0755 1234 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Für das Vorschusskonto 0755 1235 sind die Beträge spätestens bis zum 30.06.2027 auszugleichen.
                """);
        DocumentAnalysis result = extract(text);

        assertThat(matterIds(result)).containsExactly("sachverhalt-1", "sachverhalt-2");
        ExtractedField first = field(section(result, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT).orElseThrow();
        ExtractedField second = field(section(result, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT).orElseThrow();
        assertThat(first.value()).isEqualTo("07551234");
        assertThat(second.value()).isEqualTo("07551235");
        assertThat(first.status()).as("kein Widerspruch mehr, aber weiter abgeleitet").isEqualTo(FieldStatus.DERIVED);
        assertThat(second.status()).isEqualTo(FieldStatus.DERIVED);
        assertThat(second.note()).contains("achtstellige Nummer hinter „Vorschusskonto“");
        assertThat(value(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_END)).contains("2027-03-31");
        assertThat(value(section(result, "sachverhalt-2", SECTION_DEADLINES), DEADLINE_END)).contains("2027-06-30");

        List<DocumentPart> parts = IdentifierExtractor.parts(new AnalysisInput(DOC, "", "", text, false));
        assertThat(parts).extracting(DocumentPart::matterId).containsExactly("", "sachverhalt-1", "sachverhalt-2");
        assertThat(parts.get(1).of(text)).as("der erste beginnt wie bisher nach der Anrede")
                .startsWith("für das Vorschusskonto 0755 1234");
        assertThat(parts.get(2).of(text)).startsWith("Für das Vorschusskonto 0755 1235");
    }

    @Test
    void withoutSalutationTheFirstMatterBeginsAtTheParagraphOfTheFirstAccountWord() {
        String text = """
                Vermerk
                Geschäftszeichen: Z 9 - H 4711/26/10002

                Zur Abwicklung der Konten gilt Folgendes.
                Für das Vorschusskonto 0755 1234 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Für das Vorschusskonto 0755 1235 sind die Beträge spätestens bis zum 30.06.2027 auszugleichen.
                """;

        List<DocumentPart> parts = IdentifierExtractor.parts(new AnalysisInput(DOC, "", "", text, false));

        assertThat(parts).extracting(DocumentPart::matterId).containsExactly("", "sachverhalt-1", "sachverhalt-2");
        assertThat(parts.get(0).of(text)).startsWith("Vermerk").doesNotContain("Zur Abwicklung");
        assertThat(parts.get(1).of(text)).as("rückwirkend am Absatz der ersten Nummer")
                .startsWith("Zur Abwicklung der Konten");
        assertThat(parts.get(2).of(text)).startsWith("Für das Vorschusskonto 0755 1235");
        assertThat(value(section(extract(text), "", SECTION_DOCUMENT), FILE_REFERENCE)).as("der Kopf bleibt lesbar")
                .contains("Z 9 - H 4711/26/10002");
    }

    @Test
    void aSingleAccountWordNeitherOpensAMatterNorEndsTheHead() {
        DocumentAnalysis note = extract("""
                Vermerk

                Das Vorschusskonto 0755 1234 wird weiter geführt.

                Das Vorschusskonto 0755 1234 ist bis zum 31.03.2027 auszugleichen.
                """);
        assertThat(matterIds(note)).as("ohne Anrede, Überschrift und Beschriftung wie bisher kein Sachverhalt")
                .isEmpty();

        String text = """
                Vermerk

                Das Vorschusskonto 0755 1234 wird weiter geführt.

                1. Vorschussbuch
                Objektkonto: 8817 2201
                """;
        List<DocumentPart> parts = IdentifierExtractor.parts(new AnalysisInput(DOC, "", "", text, false));
        assertThat(parts).extracting(DocumentPart::matterId).containsExactly("", "sachverhalt-1");
        assertThat(parts.get(0).of(text)).as("das Kontowort bleibt im Kopf").contains("Vorschusskonto 0755 1234");
        assertThat(fields(section(extract(text), "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("88172201");
    }

    @Test
    void anAccountWordDoesNotSeparateWithoutProofOfAnotherAccount() {
        assertThat(matterIds(extract(letter("""
                für das Vorschusskonto 0755 1234 gilt die Frist bis zum 31.03.2027.

                Das Vorschusskonto 0755 1234 darf nur für hinterlegte Sicherheiten genutzt werden.
                """)))).as("dieselbe Nummer").containsExactly("sachverhalt-1");
        assertThat(matterIds(extract(letter("""
                für das Vorschusskonto 0755 1234 und 0755 1235 gilt die Frist bis zum 31.03.2027.
                """)))).as("Aufzählung in einem Satz").containsExactly("sachverhalt-1");
        assertThat(matterIds(extract(letter("""
                für das Vorschusskonto 0755 1234 gilt die Frist bis zum 31.03.2027.

                Dies gilt nicht für das Vorschusskonto 0755 1235.
                """)))).as("verneinte Nennung").containsExactly("sachverhalt-1");
        DocumentAnalysis otherIdentifier = extract(letter("""
                für das Verwahrkonto 9099 0000 55 gilt die Frist bis zum 31.03.2027.

                Das Vorschusskonto 0755 1234 darf nur für hinterlegte Sicherheiten genutzt werden.
                """));
        assertThat(matterIds(otherIdentifier)).as("zehnstellig, dann achtstellig: zwei Kennzeichen eines Kontos")
                .containsExactly("sachverhalt-1");
        assertThat(section(otherIdentifier, "sachverhalt-1", SECTION_ACCOUNT).fields())
                .noneMatch(f -> f.status() == FieldStatus.CONFLICT);

        DocumentAnalysis sameParagraph = extract(letter("""
                das Vorschusskonto 0755 1234 wird weiter geführt.
                Das Vorschusskonto 0755 1235 wird neu eingerichtet.
                """));
        assertThat(matterIds(sameParagraph)).containsExactly("sachverhalt-1");
        assertThat(fields(section(sameParagraph, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .as("zwei Nummern im selben Absatz bleiben ein Widerspruch").hasSize(2)
                .allMatch(f -> f.status() == FieldStatus.CONFLICT);
    }

    @Test
    void anAccountWordHoldsUpOnlyBoundariesOfItsOwnIdentifier() {
        DocumentAnalysis result = extract(letter("""
                für die Bewirtschafternummer 0991 2345 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Das Vorschusskonto 0755 1234 wird weiter geführt.
                Für die Bewirtschafternummer 0991 2346 sind die Beträge spätestens bis zum 30.06.2027 auszugleichen.

                Für das Vorschusskonto 0755 1299 sind die Beträge spätestens bis zum 30.09.2027 auszugleichen.
                """));

        assertThat(matterIds(result)).as("die andere Bewirtschafternummer trennt wie ohne das Kontowort davor")
                .containsExactly("sachverhalt-1", "sachverhalt-2", "sachverhalt-3");
        assertThat(fields(section(result, "sachverhalt-1", SECTION_ACCOUNT), MANAGER_NUMBER))
                .extracting(ExtractedField::value).containsExactly("09912345");
        AnalysisSection second = section(result, "sachverhalt-2", SECTION_ACCOUNT);
        assertThat(fields(second, MANAGER_NUMBER)).extracting(ExtractedField::value).containsExactly("09912346");
        assertThat(fields(second, OBJECT_ACCOUNT)).as("der Absatzanfang gehört zum neuen Sachverhalt")
                .extracting(ExtractedField::value).containsExactly("07551234");
        assertThat(value(section(result, "sachverhalt-2", SECTION_DEADLINES), DEADLINE_END)).contains("2027-06-30");
        assertThat(fields(section(result, "sachverhalt-3", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .as("das Konto vom Absatzanfang zählt für den neuen Sachverhalt weiter")
                .extracting(ExtractedField::value).containsExactly("07551299");
    }

    @Test
    void aProhibitionBehindAnAccountWordDoesNotNegateTheAccount() {
        DocumentAnalysis result = extract(letter("""
                für das Vorschusskonto 0755 1234 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Für das Vorschusskonto 0755 1235 dürfen die Beträge nicht über das Ende des Haushaltsjahres 2027
                hinaus bestehen.
                """));

        assertThat(matterIds(result)).as("verneint ist das Bestehenbleiben, nicht das Konto")
                .containsExactly("sachverhalt-1", "sachverhalt-2");
        assertThat(fields(section(result, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("07551235");
        assertThat(field(section(result, "sachverhalt-2", SECTION_DEADLINES), DEADLINE_STATEMENT).orElseThrow().value())
                .as("das Verbot ist die Fristaussage des zweiten Kontos").contains("0755 1235");
    }

    @Test
    void aNegationBehindTheAccountWordSeparatesOneBeforeItDoesNot() {
        assertThat(matterIds(extract(letter("""
                für das Vorschusskonto 0755 1234 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Für das Vorschusskonto 0755 1235 gilt dies nicht.
                """)))).as("nachgestellt: der Satz sagt etwas über ein anderes Konto")
                .containsExactly("sachverhalt-1", "sachverhalt-2");
        assertThat(matterIds(extract(letter("""
                für das Vorschusskonto 0755 1234 sind die Beträge spätestens bis zum 31.03.2027 auszugleichen.

                Dies gilt nicht für das Vorschusskonto 0755 1235.
                """)))).as("vorangestellt: das Konto ist nur ausgenommen").containsExactly("sachverhalt-1");
    }

    @Test
    void tenDigitNumbersBehindAccountWordsNeverSeparate() {
        DocumentAnalysis result = extract(letter("""
                für das Verwahrkonto 9099 0000 55 gilt die Frist bis zum 31.03.2027.

                Für das Verwahrkonto 9099 0000 66 gilt die Frist bis zum 30.06.2027.
                """));

        assertThat(matterIds(result)).as("wie zwei beschriftete Buchungsstellen: keine Grenze")
                .containsExactly("sachverhalt-1");
        assertThat(fields(section(result, "sachverhalt-1", SECTION_ACCOUNT), BOOKING_POINT))
                .extracting(ExtractedField::value).containsExactly("9099000055", "9099000066");
    }

    @Test
    void labelledAndDerivedNumbersOfOneIdentifierSeparateInBothDirections() {
        DocumentAnalysis labelledFirst = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Die Beträge sind spätestens bis zum 31.03.2027 auszugleichen.

                Das Vorschusskonto 0755 1234 darf nur für hinterlegte Sicherheiten genutzt werden.
                """);
        assertThat(matterIds(labelledFirst)).containsExactly("sachverhalt-1", "sachverhalt-2");
        assertThat(fields(section(labelledFirst, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("88172201");
        assertThat(fields(section(labelledFirst, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("07551234");

        DocumentAnalysis derivedFirst = extract(letter("""
                für das Vorschusskonto 0755 1234 gilt die Frist bis zum 31.03.2027.

                Für das Objektkonto 8817 2201 gilt die Frist bis zum 30.06.2027.
                """));
        assertThat(matterIds(derivedFirst)).containsExactly("sachverhalt-1", "sachverhalt-2");
        assertThat(fields(section(derivedFirst, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("07551234");
        assertThat(fields(section(derivedFirst, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .extracting(ExtractedField::value).containsExactly("88172201");
    }

    @Test
    void anAccountWordIsNoLabelThatALineCouldRepeat() {
        DocumentAnalysis sameNumber = extract("""
                1. Vorschussbuch
                Das Vorschusskonto 0755 1234 wird weiter geführt.

                Objektkonto: 0755 1234
                Die Beträge sind spätestens bis zum 31.03.2027 auszugleichen.
                """);
        assertThat(matterIds(sameNumber)).as("dieselbe Nummer, erst im Text, dann beschriftet")
                .containsExactly("sachverhalt-1");
        assertThat(section(sameNumber, "sachverhalt-1", SECTION_ACCOUNT).fields())
                .noneMatch(f -> f.status() == FieldStatus.CONFLICT);

        DocumentAnalysis otherNumber = extract("""
                1. Vorschussbuch
                Das Vorschusskonto 0755 1234 wird weiter geführt.

                Objektkonto: 8817 2201
                Die Beträge sind spätestens bis zum 31.03.2027 auszugleichen.
                """);
        assertThat(matterIds(otherNumber)).as("die Zeilenregel gilt nur für eine wiederholte Beschriftung")
                .containsExactly("sachverhalt-1");
        assertThat(fields(section(otherNumber, "sachverhalt-1", SECTION_ACCOUNT), OBJECT_ACCOUNT)).hasSize(2)
                .allMatch(f -> f.status() == FieldStatus.CONFLICT);
    }

    @Test
    void aNumberAlreadyNamedBehindALabelIsABackReference() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Die Beträge sind spätestens bis zum 31.03.2027 auszugleichen.

                2. Verwahrungsbuch
                Objektkonto: 8817 2299
                Die Beträge sind spätestens bis zum 30.06.2027 auszugleichen.

                Das Vorschusskonto 8817 2201 bleibt davon unberührt.
                """);
        assertThat(matterIds(result)).as("kein dritter Sachverhalt").containsExactly("sachverhalt-1", "sachverhalt-2");
        assertThat(fields(section(result, "sachverhalt-2", SECTION_ACCOUNT), OBJECT_ACCOUNT))
                .as("der Widerspruch bleibt sichtbar").hasSize(2).allMatch(f -> f.status() == FieldStatus.CONFLICT);

        assertThat(matterIds(extract("""
                Betreff: Einrichtung eines Kontos bei der Bewirtschafternummer 0991 2345

                Sehr geehrte Damen und Herren,

                für das Vorschusskonto 0755 1234 gilt die Frist bis zum 31.03.2027.

                Das Vorschusskonto 0991 2345 ist damit vollständig abgewickelt.
                """))).as("auch hinter einer anderen Beschriftung, hier im Betreff").containsExactly("sachverhalt-1");
    }

    @Test
    void aShortLetterIsAMatterIfItsSubjectNamesTheTopicButAnInvoiceIsNot() {
        DocumentAnalysis decree = extract("""
                Betreff: Verwahrungen;
                hier: Verlängerung der Ausgleichsfrist
                Bezug: Ihr Antrag vom 12.03.2026

                Sehr geehrte Damen und Herren,

                die Frist wird bis zum 30.06.2028 verlängert.
                """);
        DocumentAnalysis invoice = extract("""
                Musterfirma GmbH
                Musterstadt, 14. August 2026

                Sehr geehrte Damen und Herren,

                für die Lieferung berechnen wir 1.200,00 EUR. Der Betrag ist innerhalb von 14 Tagen zu zahlen.
                """);

        assertThat(field(section(decree, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_EXTENSION).orElseThrow()
                .qualifier()).as("verbindlich ausgesprochen").isEqualTo(Qualifier.GRANTED);
        assertThat(matterIds(invoice)).as("kein Konto, kein Vorschuss, keine Verwahrung").isEmpty();
        assertThat(value(section(invoice, "", SECTION_DOCUMENT), DOCUMENT_DATE)).contains("2026-08-14");
    }

    // --- Kopf ------------------------------------------------------------------------------------------------

    @Test
    void anIndentedLabelOfTheHeadEndsTheSubject() {
        DocumentAnalysis result = extract("""
                Betreff: Vorschusskonto der Musterbehörde
                   Geschäftszeichen: Z 9 - H 4711/26/10001 :001
                   Datum: 14. August 2026

                1. Vorschussbuch
                Objektkonto: 8817 2201
                """);

        AnalysisSection document = section(result, "", SECTION_DOCUMENT);
        assertThat(value(document, SUBJECT)).contains("Vorschusskonto der Musterbehörde");
        assertThat(value(document, FILE_REFERENCE)).contains("Z 9 - H 4711/26/10001 :001");
        assertThat(value(document, DOCUMENT_DATE)).contains("2026-08-14");
    }

    @Test
    void subjectAndReferencesRunOverSeveralLines() {
        DocumentAnalysis result = extract("""
                Bundesministerium für Beispielwesen
                Musterstadt, den 14. August 2026
                Betreff: Ausnahme von der Ausgleichsfrist für das Konto
                         im Vorschussbuch;
                         hier: Ausgleichsfristen
                Bezug:   Erlass vom 12.03.2025 – Z 9 - H 4711/25/10003
                         Rundschreiben vom 02.01.2026
                Anlagen: 2

                1. Verwahrungsbuch, Abschnitt 3
                Objektkonto: 8817 2299
                """);

        AnalysisSection document = section(result, "", SECTION_DOCUMENT);
        assertThat(value(document, DOCUMENT_DATE)).as("Datum mit „den“").contains("2026-08-14");
        assertThat(value(document, SUBJECT)).as("das Buch im Betreff beendet den Kopf nicht")
                .contains("Ausnahme von der Ausgleichsfrist für das Konto im Vorschussbuch; hier: Ausgleichsfristen");
        assertThat(fields(document, REFERENCED_DOCUMENT)).extracting(ExtractedField::value).containsExactly(
                "Erlass vom 12.03.2025 – Z 9 - H 4711/25/10003", "Rundschreiben vom 02.01.2026");
        assertThat(matterIds(result)).containsExactly("sachverhalt-1");
        assertThat(value(section(result, "sachverhalt-1", SECTION_ACCOUNT), BOOK)).contains(BOOK_CUSTODY);
    }

    // --- Sachverhalte und Kennzeichen ------------------------------------------------------------------------

    @Test
    void aWrappedLineNamingTheBookIsNoHeading() {
        DocumentAnalysis result = extract("""
                Bewirtschafternummer: 0991 2345
                Die Beträge werden nach Abstimmung mit der Kasse im
                Vorschussbuch, Abschnitt 4, Unterabschnitt 6
                geführt und dort einzeln nachgewiesen.
                Buchungsstelle: 9099 0000 55
                """);

        assertThat(matterIds(result)).containsExactly("sachverhalt-1");
        AnalysisSection account = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        assertThat(value(account, MANAGER_NUMBER)).contains("09912345");
        assertThat(value(account, BOOKING_POINT)).contains("9099000055");
        assertThat(value(account, SECTION)).as("aus dem Satz, der das Buch nennt").contains("4");
        assertThat(value(account, SUBSECTION)).contains("6");
    }

    @Test
    void enumeratedNumbersAreAllReadWithoutConflict() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Die Buchungen erfolgen bei Buchungsstelle 9070 0000 97 und 9071 0000 96.
                """);

        assertThat(fields(section(result, "sachverhalt-1", SECTION_ACCOUNT), BOOKING_POINT))
                .allMatch(f -> f.status() == FieldStatus.EXPLICIT)
                .extracting(ExtractedField::value).containsExactly("9070000097", "9071000096");
    }

    @Test
    void aFillerWordAndAnAccountWordLeadToTheNumber() {
        DocumentAnalysis result = extract("""
                1. Verwahrungsbuch
                Das zugehörige Objektkonto lautet 8817 2201. Das Sammelverwahrkonto 9099 0000 55 bleibt bestehen.
                """);

        AnalysisSection account = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        ExtractedField objectAccount = field(account, OBJECT_ACCOUNT).orElseThrow();
        assertThat(objectAccount.value()).isEqualTo("88172201");
        assertThat(objectAccount.status()).isEqualTo(FieldStatus.EXPLICIT);
        ExtractedField bookingPoint = field(account, BOOKING_POINT).orElseThrow();
        assertThat(bookingPoint.value()).isEqualTo("9099000055");
        assertThat(bookingPoint.status()).as("die Stellenzahl ordnet zu").isEqualTo(FieldStatus.DERIVED);
        assertThat(bookingPoint.note()).contains("zehnstellige");
    }

    @Test
    void aValueInTheLineBelowItsLabelIsReadAndBelongsToNoSentence() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Bewirtschafternummer
                0991 2345
                Objektkonto:
                8817 2201
                Die Beträge sind bis zum 31.03.2028 auszugleichen.
                """);

        AnalysisSection account = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        assertThat(value(account, MANAGER_NUMBER)).contains("09912345");
        assertThat(value(account, OBJECT_ACCOUNT)).contains("88172201");
        assertThat(value(section(result, "sachverhalt-1", SECTION_DEADLINES), DEADLINE_STATEMENT))
                .as("ohne die Kontoangaben davor").contains("Die Beträge sind bis zum 31.03.2028 auszugleichen.");
    }

    @Test
    void aNumberingOrADateBelowALabelIsNoIdentifier() {
        DocumentAnalysis result = extract("""
                Bewirtschafternummer: 0991 2345
                Die Beträge stehen im Vorschussbuch unter dem genannten Objektkonto
                31.12.2026 noch offen. Zuständig bleibt die Stelle mit der Buchungsstelle
                1. die Kasse, 2. die bewirtschaftende Stelle.
                """);

        AnalysisSection account = section(result, "sachverhalt-1", SECTION_ACCOUNT);
        assertThat(value(account, OBJECT_ACCOUNT)).as("ein Datum ist kein Objektkonto").isEmpty();
        assertThat(value(account, BOOKING_POINT)).as("eine Nummerierung ist keine Buchungsstelle").isEmpty();
    }

    @Test
    void anEllipsisNamesBothBooks() {
        DocumentAnalysis result = extract("""
                Bewirtschafternummer: 0991 2345
                Die Beträge werden im Vorschuss- oder Verwahrungsbuch geführt.
                """);

        assertThat(fields(section(result, "sachverhalt-1", SECTION_ACCOUNT), BOOK)).hasSize(2)
                .allMatch(f -> f.status() == FieldStatus.CONFLICT);
    }

    // --- Verneinung ------------------------------------------------------------------------------------------

    @Test
    void aNegationCountsOnlyInTheClauseOfTheTerm() {
        DocumentAnalysis negated = extract("""
                1. Verwahrungsbuch
                Objektkonto: 8817 2299
                Es handelt sich nach Prüfung der vorgelegten Unterlagen nicht um
                durchlaufende Gelder im Sinne der Nr. 6 VO/VW-RiB.
                """);
        DocumentAnalysis elsewhere = extract("""
                1. Verwahrungsbuch
                Objektkonto: 8817 2299
                Da es sich um durchlaufende Gelder handelt, ist kein Ausgleich im laufenden Haushaltsjahr nötig.
                """);
        DocumentAnalysis enumerated = extract("""
                1. Verwahrungsbuch
                Objektkonto: 8817 2299
                Es handelt sich nicht um Vorschüsse, durchlaufende Gelder oder Sicherheitsleistungen.
                """);

        assertThat(value(section(negated, "sachverhalt-1", SECTION_ACCOUNT), ACCOUNT_CATEGORY))
                .as("Verneinung in der Zeile davor").isEmpty();
        assertThat(value(section(enumerated, "sachverhalt-1", SECTION_ACCOUNT), ACCOUNT_CATEGORY))
                .as("die Verneinung reicht über das Komma der Aufzählung").isEmpty();
        ExtractedField category = field(section(elsewhere, "sachverhalt-1", SECTION_ACCOUNT), ACCOUNT_CATEGORY)
                .orElseThrow();
        assertThat(category.value()).as("fremde Verneinung im Nachsatz").isEqualTo(CATEGORY_PASS_THROUGH);
        assertThat(category.note()).contains("anderen Teilsatz");
    }

    @Test
    void theDecreeSettingADeviatingDeadlineItselfCountsAsGranted() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Die Beträge sind abweichend von Nr. 6 VO/VW-RiB nicht innerhalb des Haushaltsjahres ihrer Entstehung,
                sondern jeweils für jede einzelne Zahlung spätestens bis zum 31.03.2028 auszugleichen.
                """);

        AnalysisSection deadlines = section(result, "sachverhalt-1", SECTION_DEADLINES);
        ExtractedField statement = field(deadlines, DEADLINE_STATEMENT).orElseThrow();
        assertThat(statement.note()).as("die Pflicht besteht").contains("sondern").doesNotContain("verneint");
        assertThat(value(deadlines, DEADLINE_END)).contains("2028-03-31");
        assertThat(value(deadlines, DEADLINE_REFERENCE)).contains(REFERS_TO_PAYMENT);
        ExtractedField exception = field(deadlines, DEADLINE_EXCEPTION).orElseThrow();
        assertThat(exception.qualifier()).isEqualTo(Qualifier.GRANTED);
        assertThat(exception.group()).as("gehört zur Fristaussage desselben Satzes").isEqualTo(statement.group());
        assertThat(exception.note()).contains("setzt die abweichende Frist selbst");
    }

    // --- Ausnahme und Geltung --------------------------------------------------------------------------------

    @Test
    void exceptionsAndValidityAreReadWithoutModalVerb() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Der Ausgleich erfolgt für jede einzelne Zahlung spätestens zwei Jahre nach ihrer Buchung.

                Von dieser Frist ausgenommen sind Sicherheitsleistungen.

                Diese Ausnahme gilt bis zum 31.12.2028.
                """);

        AnalysisSection deadlines = section(result, "sachverhalt-1", SECTION_DEADLINES);
        assertThat(fields(deadlines, DEADLINE_STATEMENT)).extracting(ExtractedField::value)
                .containsExactly("Der Ausgleich erfolgt für jede einzelne Zahlung spätestens zwei Jahre nach ihrer"
                        + " Buchung.");
        ExtractedField exception = fields(deadlines, DEADLINE_EXCEPTION).get(0);
        assertThat(fields(deadlines, DEADLINE_EXCEPTION)).as("der Geltungssatz ist keine zweite Ausnahme").hasSize(1);
        assertThat(exception.value()).isEqualTo("Von dieser Frist ausgenommen sind Sicherheitsleistungen.");
        assertThat(exception.qualifier()).as("weder beantragt noch genehmigt").isEqualTo(Qualifier.NONE);
        ExtractedField validUntil = field(section(result, "", SECTION_DOCUMENT), VALID_UNTIL).orElseThrow();
        assertThat(validUntil.value()).isEqualTo("2028-12-31");
        assertThat(validUntil.source().section()).isEqualTo("1. Vorschussbuch");
    }

    @Test
    void anExceptionIsGrantedOnlyByAnUnnegatedDecision() {
        DocumentAnalysis result = extract("""
                1. Verwahrungsbuch
                Objektkonto: 8817 2299
                Das Bundesministerium für Beispielwesen hat der Ausnahme von der Frist zugestimmt.

                2. Verwahrungsbuch
                Objektkonto: 8817 2298
                Die Ausnahme von der Frist wurde beantragt.

                3. Verwahrungsbuch
                Objektkonto: 8817 2297
                Der Ausnahme von der Frist wird nicht zugestimmt.

                4. Vorschussbuch
                Objektkonto: 8817 2296
                Abweichend von Nr. 6 VO/VW-RiB können die Beträge spätestens bis zum 31.03.2028 ausgeglichen werden.

                5. Vorschussbuch
                Objektkonto: 8817 2295
                Abweichend von Nr. 6 VO/VW-RiB sind die Beträge nicht bis zum 31.03.2028 auszugleichen.
                """);

        assertThat(exception(result, 1).qualifier()).isEqualTo(Qualifier.GRANTED);
        assertThat(exception(result, 2).qualifier()).as("Antrag ist nie Genehmigung").isEqualTo(Qualifier.REQUESTED);
        assertThat(exception(result, 3).qualifier()).as("abgelehnt").isEqualTo(Qualifier.NONE);
        assertThat(exception(result, 3).note()).contains("bitte prüfen");
        assertThat(exception(result, 4).qualifier()).as("nur eine Möglichkeit").isEqualTo(Qualifier.NONE);
        assertThat(exception(result, 5).qualifier()).as("die abweichende Frist ist verneint").isEqualTo(Qualifier.NONE);
        assertThat(exception(result, 5).note()).contains("verneint");
    }

    @Test
    void aDeniedDeviationSetsNoDeadlineOfItsOwn() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Nicht abweichend von Nr. 6 VO/VW-RiB, sondern nach der allgemeinen Regel sind die Beträge spätestens
                bis zum 31.03.2028 auszugleichen.

                2. Vorschussbuch
                Objektkonto: 8817 2202
                Abweichend von Nr. 6 VO/VW-RiB wird nicht verfahren; die Beträge sind spätestens bis zum 31.03.2028
                auszugleichen.

                3. Vorschussbuch
                Objektkonto: 8817 2203
                Abweichend von Nr. 6 VO/VW-RiB wird nicht verfahren, sondern nach der allgemeinen Regel sind die
                Beträge spätestens bis zum 31.03.2028 auszugleichen.

                4. Vorschussbuch
                Objektkonto: 8817 2204
                Die Beträge sind keineswegs abweichend von Nr. 6 VO/VW-RiB, sondern spätestens bis zum 31.03.2028
                auszugleichen.

                5. Vorschussbuch
                Objektkonto: 8817 2205
                Die Beträge sind nicht abweichend von Nr. 6 VO/VW-RiB innerhalb von sechs Monaten, sondern nach der
                allgemeinen Regel spätestens bis zum 31.03.2028 auszugleichen.

                6. Vorschussbuch
                Objektkonto: 8817 2206
                Die Beträge sind nicht innerhalb von sechs Monaten, sondern abweichend von Nr. 6 VO/VW-RiB spätestens
                bis zum 31.03.2028 auszugleichen.

                7. Vorschussbuch
                Objektkonto: 8817 2207
                Abweichend von Nr. 6 VO/VW-RiB sind Beträge, die nicht verzinst werden, spätestens bis zum 31.03.2028
                auszugleichen.
                """);

        for (int denied = 1; denied <= 5; denied++) {
            ExtractedField exception = exception(result, denied);
            assertThat(exception.qualifier()).as("Sachverhalt %d weicht nicht ab", denied).isEqualTo(Qualifier.NONE);
            assertThat(exception.note()).as("Sachverhalt %d", denied).contains("Abweichung verneint, bitte prüfen")
                    .doesNotContain("setzt die abweichende Frist selbst");
        }
        assertThat(exception(result, 6).qualifier()).as("die Abweichung steht hinter „sondern“ und gilt")
                .isEqualTo(Qualifier.GRANTED);
        assertThat(exception(result, 7).qualifier()).as("verneint ist nur der Nebensatz")
                .isEqualTo(Qualifier.GRANTED);
        assertThat(exception(result, 7).note()).contains("setzt die abweichende Frist selbst");
    }

    @Test
    void aReportOfADeviationSetsNoDeadline() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Abweichend von der Regel wurden die Beträge spätestens bis zum 31.03.2025 ausgeglichen.
                """);

        ExtractedField exception = exception(result, 1);
        assertThat(exception.qualifier()).as("ein Bericht regelt nichts").isEqualTo(Qualifier.NONE);
        assertThat(exception.note()).doesNotContain("setzt die abweichende Frist selbst");
    }

    @Test
    void aNegatedValidityNamesNoEnd() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Die Regelung gilt nicht bis zum 31.12.2028.

                Die Regelung gilt nicht bis zum Ablauf des Jahres 2028.
                """);

        assertThat(result.sections().stream().flatMap(section -> section.fields().stream())
                .filter(f -> f.key().equals(VALID_UNTIL)).toList()).as("„gilt nicht bis“ ist kein Ende").isEmpty();
    }

    @Test
    void validityUntilTheEndOfAYearIsDerived() {
        DocumentAnalysis result = extract("""
                1. Vorschussbuch
                Objektkonto: 8817 2201
                Die Regelung gilt bis zum Ablauf des Jahres 2028.
                """);

        ExtractedField validUntil = field(section(result, "", SECTION_DOCUMENT), VALID_UNTIL).orElseThrow();
        assertThat(validUntil.value()).isEqualTo("2028-12-31");
        assertThat(validUntil.status()).isEqualTo(FieldStatus.DERIVED);
    }

    // --- Dokumentart -----------------------------------------------------------------------------------------

    @Test
    void aRegulationWithATableOfContentsIsNoSingleCase() {
        String regulation = """
                Bestimmungen über Vorschüsse und Verwahrungen

                Inhaltsverzeichnis
                1. Vorschussbuch
                2. Verwahrungsbuch

                1. Vorschussbuch
                Ein Vorschuss ist spätestens bis zum Ende des zweiten Haushaltsjahres auszugleichen.

                2. Verwahrungsbuch
                Eine Verwahrung darf nicht über das Ende des zweiten Haushaltsjahres hinaus bestehen.
                """;
        DocumentAnalysis result = extract(regulation);

        assertThat(matterIds(result)).as("keine Sachverhalte aus Überschriften einer Vorschrift").isEmpty();
        ExtractedField kind = field(section(result, "", SECTION_DOCUMENT), DOCUMENT_CLASS).orElseThrow();
        assertThat(kind.value()).isEqualTo(CLASS_REFERENCE);
        assertThat(kind.status()).isEqualTo(FieldStatus.DERIVED);
        assertThat(kind.note()).contains("Inhaltsverzeichnis");
        assertThat(IdentifierExtractor.parts(new AnalysisInput(DOC, "", "", regulation, false))).isEmpty();
    }

    @Test
    void manyHeadingsWithoutAnyAccountAreARegulationButNotWithAnAccount() {
        String headings = """
                Abschnitt 1
                In diesen Abschnitt gehören Vorschüsse an Beschäftigte.

                Abschnitt 2
                In diesen Abschnitt gehören Vorschüsse an Dritte.

                Abschnitt 3
                In diesen Abschnitt gehören durchlaufende Gelder.

                Abschnitt 4
                In diesen Abschnitt gehören Sicherheitsleistungen.

                Abschnitt 5
                In diesen Abschnitt gehören sonstige Verwahrungen.
                """;

        DocumentAnalysis regulation = extract(headings);
        DocumentAnalysis decree = extract(headings + "Bewirtschafternummer: 0991 2345\n");

        assertThat(matterIds(regulation)).isEmpty();
        assertThat(value(section(regulation, "", SECTION_DOCUMENT), DOCUMENT_CLASS)).contains(CLASS_REFERENCE);
        assertThat(matterIds(decree)).as("mit einem Konto ein Einzelfall").hasSize(5);
        assertThat(decree.sections()).noneMatch(s -> s.fields().stream().anyMatch(f -> f.key().equals(DOCUMENT_CLASS)));
    }

    /** Ein erfundener Brief zu Vorschusskonten mit diesem Text nach der Anrede. */
    private static String letter(String body) {
        return "Betreff: Abwicklung von Vorschusskonten\n\nSehr geehrte Damen und Herren,\n\n" + body;
    }

    private DocumentAnalysis extract(String text) {
        return extractor.extract(new AnalysisInput(DOC, "Erlass", "text/plain", text, false),
                DocumentAnalysis.notAnalyzed(DOC));
    }

    private static AnalysisSection section(DocumentAnalysis result, String matterId, String title) {
        return result.sections().stream().filter(s -> s.matterId().equals(matterId) && s.title().equals(title))
                .findFirst().orElseThrow(() -> new AssertionError("kein Abschnitt " + matterId + "/" + title
                        + " in " + result.sections()));
    }

    /** Die Ausnahme im n-ten Sachverhalt (ab 1). */
    private static ExtractedField exception(DocumentAnalysis result, int matter) {
        return field(section(result, "sachverhalt-" + matter, SECTION_DEADLINES), DEADLINE_EXCEPTION).orElseThrow();
    }

    /** Die Kennungen der Sachverhalte in Lesereihenfolge, jede einmal. */
    private static List<String> matterIds(DocumentAnalysis result) {
        return result.sections().stream().map(AnalysisSection::matterId).filter(id -> !id.isEmpty()).distinct()
                .toList();
    }

    private static List<ExtractedField> fields(AnalysisSection section, String key) {
        return section.fields().stream().filter(f -> f.key().equals(key)).toList();
    }

    private static Optional<ExtractedField> field(AnalysisSection section, String key) {
        return section.fields().stream().filter(f -> f.key().equals(key)).findFirst();
    }

    private static Optional<String> value(AnalysisSection section, String key) {
        return field(section, key).map(ExtractedField::value);
    }
}
