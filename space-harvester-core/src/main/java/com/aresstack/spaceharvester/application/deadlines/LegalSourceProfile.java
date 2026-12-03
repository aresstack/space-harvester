package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Der Steckbrief einer abgelegten Rechtsquelle (ADR 0035, Paket 4b2): was sie ist, wer sie ausgestellt hat, wann und
 * wie lange sie gilt und für welche Kennzeichen. Gefüllt von derselben Extraktion ({@link #draft}), vom Benutzer
 * bestätigt, abgelegt im Core-Speicher ({@link LegalSourceProfiles}), nie in der Konfiguration oder im Repository.
 * Er gehört zu genau einer Seite einer markierten Rechtsquelle.
 *
 * <p>Nur ein bestätigter Steckbrief der Art Einzelgenehmigung mit Aussteller BMF, gültig am Prüftag und mit einem
 * Kennzeichen des Sachverhalts kann eine Abweichung tragen ({@link DeadlineRuleEvaluator}).
 *
 * @param sourceId    die Rechtsquelle (Wissensquelle mit Markierung)
 * @param pageId      die Seite darin, so wie die Suche sie als {@link LegalKnowledgeRepository.LegalHit#documentId()}
 *                    meldet
 * @param version     die Fassung der Seite, deren Inhalt der Benutzer bestätigt hat (wie
 *                    {@link LegalKnowledgeRepository.LegalHit#version()}); leer, wenn die Quelle keine meldet
 * @param facts       die bestätigten Angaben
 * @param confirmedBy wer bestätigt hat
 * @param confirmedAt wann
 */
public record LegalSourceProfile(String sourceId, String pageId, String version, Facts facts, String confirmedBy,
                                 Instant confirmedAt) {

    public LegalSourceProfile {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(pageId, "pageId");
        version = version == null ? "" : version;
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(confirmedAt, "confirmedAt");
        if (confirmedBy == null || confirmedBy.isBlank()) {
            throw new IllegalArgumentException("Steckbrief ohne Benutzer");
        }
    }

    /**
     * Ob der Steckbrief zu diesem Treffer der Suche gehört: dieselbe Seite in derselben Fassung. Eine geänderte oder
     * ersetzte Datei ist ein offener Kandidat, bis der Benutzer ihren Steckbrief neu bestätigt.
     */
    public boolean describes(LegalKnowledgeRepository.LegalHit hit) {
        return sourceId.equals(hit.sourceId()) && pageId.equals(hit.documentId())
                && (version.isEmpty() || version.equals(hit.version()));
    }

    /**
     * Die Angaben eines Steckbriefs; leere Angaben sind unbekannt.
     *
     * @param kind          Art
     * @param issuer        Aussteller, etwa „Bundesministerium der Finanzen“
     * @param date          Datum des Dokuments
     * @param fileReference Geschäftszeichen
     * @param validFrom     gültig ab
     * @param validUntil    gültig bis
     * @param identifiers   Kennzeichen (Buchungsstellen, Objektkonten, Bewirtschafternummern), nur Ziffern
     */
    public record Facts(LegalKnowledgeRepository.Kind kind, String issuer, Optional<LocalDate> date,
                        String fileReference, Optional<LocalDate> validFrom, Optional<LocalDate> validUntil,
                        List<String> identifiers) {

        /** Nichts bekannt. */
        public static final Facts EMPTY = new Facts(LegalKnowledgeRepository.Kind.UNKNOWN, "", Optional.empty(), "",
                Optional.empty(), Optional.empty(), List.of());

        public Facts {
            kind = kind == null ? LegalKnowledgeRepository.Kind.UNKNOWN : kind;
            issuer = issuer == null ? "" : issuer.strip();
            date = date == null ? Optional.empty() : date;
            fileReference = fileReference == null ? "" : fileReference.strip();
            validFrom = validFrom == null ? Optional.empty() : validFrom;
            validUntil = validUntil == null ? Optional.empty() : validUntil;
            Set<String> digits = new LinkedHashSet<>();
            if (identifiers != null) {
                identifiers.forEach(identifier -> IdentifierNormalizer.digits(identifier).ifPresent(digits::add));
            }
            identifiers = List.copyOf(digits);
        }

        /**
         * Bestätigt durch {@code user} für die Seite {@code pageId} der Rechtsquelle {@code sourceId} in der Fassung
         * {@code version}.
         */
        public LegalSourceProfile confirm(String sourceId, String pageId, String version, String user, Instant at) {
            return new LegalSourceProfile(sourceId, pageId, version, this, user, at);
        }
    }

    /** Wörter in der Dokumentart je Art; die erste passende zählt. */
    private static final List<KindWord> KIND_WORDS = List.of(
            new KindWord(Pattern.compile("(?i)genehmigung"), LegalKnowledgeRepository.Kind.INDIVIDUAL_APPROVAL),
            new KindWord(Pattern.compile("(?i)erlass|verfügung"), LegalKnowledgeRepository.Kind.DECREE),
            new KindWord(Pattern.compile("(?i)dienstanweisung|vorschrift"),
                    LegalKnowledgeRepository.Kind.SERVICE_INSTRUCTION),
            new KindWord(Pattern.compile("(?i)rundschreiben|richtlinie"), LegalKnowledgeRepository.Kind.GUIDELINE),
            new KindWord(Pattern.compile("(?i)gesetz|verordnung"), LegalKnowledgeRepository.Kind.NORM));

    private record KindWord(Pattern pattern, LegalKnowledgeRepository.Kind kind) {
    }

    /**
     * Der Vorschlag aus der Extraktion: belegte Angaben des Dokuments (aus dem Text gelesen oder abgeleitet und gegen den
     * Text geprüft). Widersprüchliches oder Unbelegtes bleibt leer; der Benutzer ergänzt und bestätigt.
     */
    public static Facts draft(DocumentAnalysis analysis) {
        Objects.requireNonNull(analysis, "analysis");
        String kindText = single(analysis, DeadlineFieldKeys.DOCUMENT_KIND).orElse("");
        LegalKnowledgeRepository.Kind kind = KIND_WORDS.stream().filter(w -> w.pattern().matcher(kindText).find())
                .map(KindWord::kind).findFirst().orElse(LegalKnowledgeRepository.Kind.UNKNOWN);
        Set<String> identifiers = new LinkedHashSet<>();
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                if (DeadlineReviewer.IDENTIFIER_KEYS.contains(field.key()) && usable(field)) {
                    IdentifierNormalizer.digits(field.value()).ifPresent(identifiers::add);
                }
            }
        }
        return new Facts(kind, single(analysis, DeadlineFieldKeys.ISSUER).orElse(""),
                single(analysis, DeadlineFieldKeys.DOCUMENT_DATE).flatMap(LegalSourceProfile::isoDate),
                single(analysis, DeadlineFieldKeys.FILE_REFERENCE).orElse(""),
                single(analysis, DeadlineFieldKeys.VALID_FROM).flatMap(LegalSourceProfile::isoDate),
                single(analysis, DeadlineFieldKeys.VALID_UNTIL).flatMap(LegalSourceProfile::isoDate),
                List.copyOf(identifiers));
    }

    /** Der eine belegte Wert eines Schlüssels; leer bei keinem oder mehreren verschiedenen. */
    private static Optional<String> single(DocumentAnalysis analysis, String key) {
        Set<String> values = new LinkedHashSet<>();
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                if (field.key().equals(key) && usable(field)) {
                    values.add(field.value());
                }
            }
        }
        return values.size() == 1 ? Optional.of(values.iterator().next()) : Optional.empty();
    }

    /** Datumsfelder stehen normalisiert als ISO-Datum im Ergebnis ({@code 2025-02-01}). */
    private static Optional<LocalDate> isoDate(String value) {
        try {
            return Optional.of(LocalDate.parse(value));
        } catch (java.time.format.DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static boolean usable(ExtractedField field) {
        return field.verified() && (field.status() == FieldStatus.EXPLICIT || field.status() == FieldStatus.DERIVED);
    }
}
