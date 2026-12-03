package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionCheckClosure;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.ExceptionEvidence;
import com.aresstack.spaceharvester.application.deadlines.DeadlineAssessment.Proof;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Entry;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Kind;
import com.aresstack.spaceharvester.application.deadlines.WhatIsMissing.Remedy;
import com.aresstack.spaceharvester.application.extraction.AnalysisNote;
import com.aresstack.spaceharvester.application.extraction.AnalysisSection;
import com.aresstack.spaceharvester.application.extraction.AnalysisState;
import com.aresstack.spaceharvester.application.extraction.DocumentAnalysis;
import com.aresstack.spaceharvester.application.extraction.DocumentRef;
import com.aresstack.spaceharvester.application.extraction.ExtractedField;
import com.aresstack.spaceharvester.application.extraction.ExtractionOrigin;
import com.aresstack.spaceharvester.application.extraction.FieldStatus;
import com.aresstack.spaceharvester.application.extraction.Processor;
import com.aresstack.spaceharvester.application.extraction.Qualifier;
import com.aresstack.spaceharvester.application.extraction.SourceReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Die eine Stelle, an der die Liste „Was fehlt“ entsteht (ADR 0035, Nachtrag Paket 4a): je Sachverhalt ein Aufruf von
 * {@link DeadlineRuleEvaluator} mit den belegten Dokumentfakten, den bestätigten Benutzerangaben und dem Abschluss;
 * daraus das Prüfergebnis und die Einträge. Deterministisch und ohne Seiteneffekte: Analyse, Angaben, Abschlüsse und
 * der Zustand des Rechtswissens kommen herein, gesucht und gespeichert wird hier nichts.
 *
 * <p>Die Sätze sind ein Vorschlag nach den Textregeln des UX-Managers (du, keine Gedankenstriche, keine Fachkürzel
 * ohne Erklärung); festgelegt werden sie dort.
 */
public final class DeadlineReviewer {

    // Jeder Eintrag hat einen Befund ohne Anrede und, wo der Benutzer etwas tun soll, eine Aufforderung als eigenen
    // Satz (*_REQUEST). Ansicht und Chat zeigen beide, der annotierte Export nur den Befund (UX-Manager 03.12.2026).
    static final String AI_NOT_RELEASED = "Die KI ist für dieses Dokument nicht freigegeben. Gelaufen ist nur die "
            + "Mustersuche.";
    /** Freigegeben wird die ganze Ablage, nicht das Dokument; kennt die Prüfung ihren Namen, nennt der Satz ihn. */
    static final String AI_SOURCE_NOT_RELEASED = "Die %s ist für die KI nicht freigegeben. Gelaufen ist nur die "
            + "Mustersuche.";
    static final String OUTDATED = "Das gespeicherte Ergebnis stammt von einer früheren Version der Analyse.";
    static final String OUTDATED_REQUEST = "Bitte analysiere das Dokument neu.";
    static final String AI_UNAVAILABLE = "Die KI ist nicht gelaufen. Gelaufen ist nur die Mustersuche.";
    static final String AI_PARTIAL = "Die KI hat einen Teil des Dokuments nicht gelesen (%s).";
    static final String KNOWLEDGE_NOT_CONFIGURED = "Noch keine Wissensquelle ist als Rechtsquelle markiert. Ausnahmen "
            + "aus Erlassen oder Genehmigungen kann die App so nicht finden.";
    static final String KNOWLEDGE_EMPTY = "Die Rechtsquellen sind markiert, aber noch nicht eingelesen.";
    static final String BOOK_MISSING = "Im Text steht nicht, ob das Konto im Vorschussbuch oder im Verwahrungsbuch "
            + "geführt wird.";
    static final String BOOK_CONFLICT = "Der Text nennt Vorschuss und Verwahrung.";
    static final String BOOK_CONFLICT_REQUEST = "Wähle das Buch, in dem das Konto geführt wird.";
    static final String ORIGIN_YEAR_MISSING = "Das Entstehungsjahr fehlt. Ohne das Jahr nennt die App nur die "
            + "abstrakte Frist.";
    static final String NO_RULE = "Für das Buch „%s“ kennt der Regelkatalog keine Frist.";
    static final String EXCEPTIONS_CONFLICT = "Mehrere Ausnahmen sind nachgewiesen (%s). Welche Vorrang hat, muss "
            + "eine Rechtsquelle klären.";
    static final String TO_CONFIRM = "Die eingegebene Angabe %s „%s“ gehört zu einer früheren Fassung des Dokuments.";
    static final String TO_CONFIRM_REQUEST = "Bitte bestätige sie.";
    static final String RELATION_OPEN = "Nicht belegt, dass %s diesen Sachverhalt betrifft.";
    static final String EFFECT_OPEN = "Nicht belegt, dass %s zum Entstehungsjahr galt.";
    static final String EFFECT_NOT_PROVEN = "%s galt zum maßgeblichen Zeitpunkt nicht.";
    static final String LEGAL_EFFECT_OPEN = "Nicht belegt, dass %s die Standardfrist verdrängt.";
    static final String REQUESTED_ONLY = "Die Fristverlängerung ist nur beantragt. Ein Antrag ist keine Genehmigung.";
    static final String REQUESTED_ONLY_REQUEST = "Lege die Genehmigung ab.";
    static final String GRANT_CLAIMED = "Eine Genehmigung des Bundesministeriums der Finanzen (BMF) wird nur erwähnt.";
    static final String GRANT_CLAIMED_REQUEST = "Lege die Genehmigung selbst ab.";
    static final String ISSUER_UNPROVEN = "Nicht belegt, wer die Verlängerung ausspricht. Wirksam ist sie nur vom "
            + "Bundesministerium der Finanzen (BMF).";
    static final String ISSUER_NOT_COMPETENT = "Die Verlängerung spricht nicht das Bundesministerium der Finanzen "
            + "(BMF) aus. Wirksam ist sie nur mit dessen Genehmigung.";
    static final String LEGAL_SEARCH_INCOMPLETE = "Die Suche in den Rechtsquellen ist nicht vollständig: Quellen "
            + "laden noch oder antworten nicht.";
    static final String LEGAL_SEARCH_INCOMPLETE_REQUEST = "Öffne das Dokument später erneut.";
    static final String LEGAL_SEARCH_INCOMPLETE_SUBJECT = "rechtsquellen-unvollstaendig";
    static final String LEGAL_HIT = "Die Rechtsquelle „%s“ nennt Kennzeichen dieses Sachverhalts.";
    static final String LEGAL_HIT_REQUEST = "Prüfe, ob sie eine Ausnahme regelt.";
    static final String FIELD_CONFLICT = "%s: Der Text macht widersprüchliche Angaben (%s).";
    static final String FIELD_UNVERIFIED = "%s: Die KI nennt „%s“, die Stelle im Text ist nicht bestätigt.";
    static final String FIELD_NOT_FOUND = "%s steht nicht im Text.";
    static final String PROVEN = "%s ist nachgewiesen.";
    static final String SETTLED_BY_USER = "Angabe von dir";
    static final String SETTLED_BY_SOURCE = "liegt vor: %s";
    static final String USER_VALUE = "%s: %s";

    static final String REASON_MATTERS = "Der Text nennt Konten oder Sachverhalte.";
    static final String REASON_LEGAL_SOURCE = "Der Text ist als „%s“ bezeichnet und nennt kein Konto.";
    static final String REASON_DEFAULT_LEGAL_SOURCE = "Die Mustersuche ordnet den Text als Rechtsquelle ein.";
    static final String REASON_DEFAULT = "Der Text nennt kein Konto. Die App nimmt einen Einzelfall an.";
    /** Dokumentarten, die als Rechtsquelle gelten, wenn kein Konto genannt ist. */
    private static final Pattern LEGAL_SOURCE_KINDS = Pattern.compile(
            "(?i)erlass|rundschreiben|richtlinie|vorschrift|verordnung|gesetz|genehmigung|verfügung");

    /** Die Stufe, die Benutzerangaben als Feld trägt. */
    static final Processor USER = new Processor("user", "1");
    static final String MATTER_SECTION = "Sachverhalt";

    private final DeadlineRuleEvaluator evaluator;

    public DeadlineReviewer(DeadlineRuleEvaluator evaluator) {
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
    }

    /** Version des Regelkatalogs. */
    public String catalogVersion() {
        return evaluator.catalogVersion();
    }

    /**
     * Das Prüfergebnis.
     *
     * @param analysis            das Analyseergebnis; nur ein abgeschlossenes wird geprüft
     * @param inputs              alle Angaben des Benutzers zu diesem Dokument, jeder Fassung
     * @param closures            gespeicherter Abschluss je stabiler Kennung des Sachverhalts
     * @param knowledge           Zustand des Rechtswissens
     * @param knowledgeGeneration Stand des Rechtswissens
     */
    public DeadlineReview review(DocumentAnalysis analysis, List<UserInput> inputs,
                                 Function<String, Optional<ExceptionCheckClosure>> closures,
                                 LegalKnowledgeRepository.State knowledge, String knowledgeGeneration) {
        return review(analysis, inputs, closures, knowledge, knowledgeGeneration,
                query -> new LegalKnowledgeRepository.Found(List.of(), true));
    }

    /**
     * Das Prüfergebnis mit Treffern aus den Rechtsquellen.
     *
     * @param legalSearch Suche in den markierten Rechtsquellen je Sachverhalt (Paket 4b1), nur bei {@code READY}
     *                    gefragt; die Anfrage trägt die normalisierten Kennzeichen und das Buch
     */
    public DeadlineReview review(DocumentAnalysis analysis, List<UserInput> inputs,
                                 Function<String, Optional<ExceptionCheckClosure>> closures,
                                 LegalKnowledgeRepository.State knowledge, String knowledgeGeneration,
                                 Function<LegalKnowledgeRepository.LegalQuery,
                                         LegalKnowledgeRepository.Found> legalSearch) {
        return review(analysis, inputs, closures, knowledge, knowledgeGeneration, legalSearch,
                hit -> Optional.empty());
    }

    /**
     * Das Prüfergebnis mit Treffern und ihren bestätigten Steckbriefen (Paket 4b2).
     *
     * @param profiles der bestätigte Steckbrief zu einem Treffer, sonst leer
     */
    public DeadlineReview review(DocumentAnalysis analysis, List<UserInput> inputs,
                                 Function<String, Optional<ExceptionCheckClosure>> closures,
                                 LegalKnowledgeRepository.State knowledge, String knowledgeGeneration,
                                 Function<LegalKnowledgeRepository.LegalQuery,
                                         LegalKnowledgeRepository.Found> legalSearch,
                                 Function<LegalKnowledgeRepository.LegalHit, Optional<LegalSourceProfile>> profiles) {
        return review(analysis, inputs, closures, knowledge, knowledgeGeneration, legalSearch, profiles, "");
    }

    /**
     * Das Prüfergebnis; der Satz zur fehlenden KI-Freigabe nennt die Ablage.
     *
     * @param sourceName Name der Ablage des Dokuments zur Anzeige, etwa „E-Akte“; leer, wenn unbekannt. Freigegeben
     *                   wird die ganze Ablage, nicht das einzelne Dokument (ADR 0028, Nachtrag zu ADR 0035)
     */
    public DeadlineReview review(DocumentAnalysis analysis, List<UserInput> inputs,
                                 Function<String, Optional<ExceptionCheckClosure>> closures,
                                 LegalKnowledgeRepository.State knowledge, String knowledgeGeneration,
                                 Function<LegalKnowledgeRepository.LegalQuery,
                                         LegalKnowledgeRepository.Found> legalSearch,
                                 Function<LegalKnowledgeRepository.LegalHit, Optional<LegalSourceProfile>> profiles,
                                 String sourceName) {
        Objects.requireNonNull(analysis, "analysis");
        Objects.requireNonNull(profiles, "profiles");
        Objects.requireNonNull(legalSearch, "legalSearch");
        DocumentRef document = analysis.document();
        if (analysis.state() != AnalysisState.COMPLETED) {
            return DeadlineReview.none(document);
        }
        String generation = knowledgeGeneration == null ? "" : knowledgeGeneration;
        List<Entry> documentOpen = new ArrayList<>();
        List<Entry> documentDone = new ArrayList<>();
        for (AnalysisNote note : analysis.notes()) {
            if (note.code() == AnalysisNote.Code.AI_NOT_RELEASED) {
                documentOpen.add(Entry.open(Kind.AI_NOT_RUN, sourceName == null || sourceName.isBlank()
                                ? AI_NOT_RELEASED : AI_SOURCE_NOT_RELEASED.formatted(sourceName),
                        SourceReference.NONE, Remedy.RELEASE,
                        note.code().name()));
            } else if (note.code() == AnalysisNote.Code.OUTDATED) {
                documentOpen.add(Entry.open(Kind.OUTDATED, OUTDATED, OUTDATED_REQUEST, SourceReference.NONE,
                        Remedy.REANALYZE,
                        note.code().name()));
            } else if (note.code() == AnalysisNote.Code.AI_UNAVAILABLE) {
                documentOpen.add(Entry.open(Kind.AI_NOT_RUN, note.text().isBlank() ? AI_UNAVAILABLE : note.text(),
                        SourceReference.NONE, Remedy.SETUP, note.code().name()));
            } else if (note.code() == AnalysisNote.Code.AI_PARTIAL && listed(note)) {
                documentOpen.add(Entry.open(Kind.AI_NOT_RUN, AI_PARTIAL.formatted(note.text()), SourceReference.NONE,
                        Remedy.REANALYZE, note.code().name()));
            }
        }
        if (knowledge != LegalKnowledgeRepository.State.READY) {
            documentOpen.add(Entry.open(Kind.LEGAL_SOURCES_EMPTY,
                    knowledge == LegalKnowledgeRepository.State.EMPTY ? KNOWLEDGE_EMPTY : KNOWLEDGE_NOT_CONFIGURED,
                    SourceReference.NONE, Remedy.SETUP, knowledge.name()));
        }

        Map<String, List<AnalysisSection>> grouped = matters(analysis);
        if (!grouped.containsKey("")) {
            // Der Kopf gehört zu keinem Sachverhalt; seine Widersprüche und Unbestätigtes stehen beim Dokument.
            fieldEntries(fields(analysis.sections().stream().filter(s -> s.matterId().isEmpty()).toList()), false,
                    documentOpen);
        }
        DeadlineReview.Classification classification = classification(analysis, grouped, inputs, documentOpen,
                documentDone);
        if (classification.legalSource()) {
            List<AnalysisSection> rest = new ArrayList<>();
            grouped.values().forEach(rest::addAll);
            fieldEntries(fields(rest), false, documentOpen);
            return new DeadlineReview(document, classification, new WhatIsMissing(documentOpen, documentDone),
                    List.of(), catalogVersion(), generation);
        }
        WhatIsMissing documentMissing = new WhatIsMissing(documentOpen, documentDone);

        Optional<String> issuer = DeadlineRuleEvaluator.issuer(analysis);
        List<DeadlineReview.Matter> matters = new ArrayList<>();
        for (Map.Entry<String, List<AnalysisSection>> group : byKey(grouped).entrySet()) {
            matters.add(matter(document, group.getKey(), group.getValue(), inputs, closures, knowledge, generation,
                    issuer, legalSearch, profiles));
        }
        return new DeadlineReview(document, classification, documentMissing, matters, catalogVersion(), generation);
    }

    /**
     * Ob ein Hinweis der Analyse als offener Punkt des Dokuments in der Liste steht. Wer die Liste neben den Hinweisen
     * zeigt (annotierter Export), lässt einen solchen Hinweis weg, damit dasselbe nicht zweimal dasteht.
     */
    static boolean listed(AnalysisNote note) {
        return switch (note.code()) {
            case AI_NOT_RELEASED, OUTDATED, AI_UNAVAILABLE -> true;
            // Ein ungelesener Teil kann die Ausnahme enthalten; verworfene Angaben ohne Beleg dagegen nicht.
            case AI_PARTIAL -> !ExtractionValidator.PROCESSOR.equals(note.processor());
            case TEXT_TRUNCATED, TEXT_RECOGNIZED -> false;
        };
    }

    private DeadlineReview.Matter matter(DocumentRef document, String matterKey, List<AnalysisSection> sections,
                                         List<UserInput> inputs,
                                         Function<String, Optional<ExceptionCheckClosure>> closures,
                                         LegalKnowledgeRepository.State knowledge, String generation,
                                         Optional<String> issuer,
                                         Function<LegalKnowledgeRepository.LegalQuery,
                                                 LegalKnowledgeRepository.Found> legalSearch,
                                         Function<LegalKnowledgeRepository.LegalHit,
                                                 Optional<LegalSourceProfile>> profiles) {
        List<ExtractedField> fields = new ArrayList<>();
        sections.forEach(section -> fields.addAll(section.fields()));
        String heading = sections.stream().map(AnalysisSection::matter).filter(m -> !m.isEmpty()).findFirst()
                .orElse("");
        String matterId = sections.getFirst().matterId();

        List<Entry> open = new ArrayList<>();
        List<Entry> done = new ArrayList<>();
        Optional<UserInput> year = input(inputs, matterKey, UserInput.Field.ORIGIN_YEAR);
        Optional<UserInput> book = input(inputs, matterKey, UserInput.Field.BOOK);
        boolean yearConfirmed = year.filter(i -> i.confirmedFor(document)).isPresent();
        boolean bookConfirmed = book.filter(i -> i.confirmedFor(document)).isPresent();

        List<ExtractedField> evaluated = new ArrayList<>(fields);
        if (bookConfirmed) {
            evaluated.removeIf(f -> f.key().equals(DeadlineFieldKeys.BOOK));
            evaluated.add(new ExtractedField(DeadlineFieldKeys.BOOK, UserInput.Field.BOOK.label(), book.get().value(),
                    book.get().value(), FieldStatus.EXPLICIT, ExtractionOrigin.USER, USER, true,
                    SourceReference.NONE, Qualifier.NONE, "", SETTLED_BY_USER));
            done.add(userDone(book.get()));
        }
        if (yearConfirmed) {
            done.add(userDone(year.get()));
        }
        Optional<ExceptionCheckClosure> closure = closures.apply(matterKey);
        AnalysisSection matter = new AnalysisSection(matterKey, heading, MATTER_SECTION, evaluated);
        LegalKnowledgeRepository.Found found = knowledge == LegalKnowledgeRepository.State.READY
                ? legalQuery(evaluated).map(legalSearch).orElse(null) : null;
        List<LegalKnowledgeRepository.LegalHit> hits = found == null ? List.of() : found.hits();
        if (found != null && !found.complete()) {
            open.add(Entry.open(Kind.LEGAL_SOURCES_EMPTY, LEGAL_SEARCH_INCOMPLETE, LEGAL_SEARCH_INCOMPLETE_REQUEST,
                    SourceReference.NONE,
                    Remedy.CHECK, LEGAL_SEARCH_INCOMPLETE_SUBJECT));
        }
        DeadlineRuleEvaluator.Result result = evaluator.evaluate(new DeadlineRuleEvaluator.Request(document, matter,
                yearConfirmed ? Optional.of(year.get().year()) : Optional.empty(), knowledge, generation, closure,
                issuer, hits == null ? List.of() : hits,
                hits == null ? List.of() : hits.stream().map(profiles).flatMap(Optional::stream).toList()));

        for (String missing : result.missing()) {
            if (missing.equals(DeadlineFieldKeys.BOOK)) {
                open.add(book.isPresent() ? toConfirm(book.get())
                        : Entry.open(Kind.INFORMATION_MISSING, BOOK_MISSING, SourceReference.NONE, Remedy.INPUT,
                        UserInput.Field.BOOK.name()));
            } else if (missing.equals("entstehungsjahr")) {
                open.add(year.isPresent() ? toConfirm(year.get())
                        : Entry.open(Kind.INFORMATION_MISSING, ORIGIN_YEAR_MISSING, SourceReference.NONE,
                        Remedy.INPUT, UserInput.Field.ORIGIN_YEAR.name()));
            } else if (missing.startsWith("regel:")) {
                String bookName = missing.substring("regel:".length());
                open.add(Entry.open(Kind.DOCUMENT_MISSING, NO_RULE.formatted(ShownValues.book(bookName)),
                        SourceReference.NONE,
                        Remedy.DOCUMENT, missing));
            }
        }
        List<String> exceptionConflicts = new ArrayList<>();
        for (String conflict : result.conflicts()) {
            if (conflict.equals(DeadlineFieldKeys.BOOK)) {
                open.add(Entry.open(Kind.CONFLICT, BOOK_CONFLICT, BOOK_CONFLICT_REQUEST,
                        location(fields, DeadlineFieldKeys.BOOK),
                        Remedy.INPUT, UserInput.Field.BOOK.name()));
            } else if (conflict.startsWith("ausnahme:")) {
                exceptionConflicts.add(conflict.substring("ausnahme:".length()));
            }
        }
        if (!exceptionConflicts.isEmpty()) {
            open.add(Entry.open(Kind.CONFLICT, EXCEPTIONS_CONFLICT.formatted(String.join(", ", exceptionConflicts)),
                    SourceReference.NONE, Remedy.DOCUMENT, "ausnahme"));
        }
        for (ExceptionEvidence candidate : result.candidates()) {
            if (candidate.proven()) {
                if (exceptionConflicts.isEmpty()) {
                    done.add(new Entry(Kind.PROOF_MISSING, PROVEN.formatted(name(candidate)), "",
                            location(fields, candidate), Remedy.DOCUMENT, candidate.exception().id(),
                            SETTLED_BY_SOURCE.formatted(name(candidate))));
                }
                continue;
            }
            if (candidate.exception().id().startsWith(DeadlineRuleEvaluator.LEGAL_HIT)) {
                open.add(Entry.open(Kind.PROOF_MISSING, LEGAL_HIT.formatted(candidate.exception().legalBasis()),
                        LEGAL_HIT_REQUEST,
                        SourceReference.NONE, Remedy.CHECK, candidate.exception().id()));
                continue;
            }
            open.add(candidate(candidate, fields));
        }
        fieldEntries(fields, bookConfirmed, open);
        boolean stale = closure.isPresent() && !current(closure.get(), document, generation);
        return new DeadlineReview.Matter(matterKey, matterId, heading, result.assessment(), result.candidates(),
                new WhatIsMissing(open, done), closure, stale);
    }

    /**
     * Die Anfrage an die Rechtsquellen: die normalisierten Kennzeichen des Sachverhalts als Suchtext, das Buch als
     * Kontenart; leer ohne Kennzeichen (dann gibt es nichts, wonach sinnvoll zu suchen wäre).
     */
    static Optional<LegalKnowledgeRepository.LegalQuery> legalQuery(List<ExtractedField> fields) {
        Set<String> identifiers = new LinkedHashSet<>();
        String book = "";
        for (ExtractedField field : fields) {
            if (!usable(field)) {
                continue;
            }
            if (IDENTIFIER_KEYS.contains(field.key())) {
                IdentifierNormalizer.digits(field.value()).ifPresent(identifiers::add);
            } else if (field.key().equals(DeadlineFieldKeys.BOOK) && book.isEmpty()) {
                book = field.value();
            }
        }
        if (identifiers.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new LegalKnowledgeRepository.LegalQuery(String.join(" ", identifiers), "", "", book, "",
                null));
    }

    /** Kennzeichen, nach denen in den Rechtsquellen gesucht wird. */
    static final List<String> IDENTIFIER_KEYS = List.of(DeadlineFieldKeys.MANAGER_NUMBER,
            DeadlineFieldKeys.OBJECT_ACCOUNT, DeadlineFieldKeys.BOOKING_POINT, DeadlineFieldKeys.BUDGET_ITEM);

    /** Widersprüche, unbestätigte Angaben der KI und nicht Gefundenes aus den Feldern des Sachverhalts. */
    private static void fieldEntries(List<ExtractedField> fields, boolean bookSettled, List<Entry> open) {
        Map<String, List<ExtractedField>> conflicts = new LinkedHashMap<>();
        Set<String> notFound = new LinkedHashSet<>();
        Map<String, ExtractedField> notFoundFields = new LinkedHashMap<>();
        for (ExtractedField field : fields) {
            if (field.key().equals(DeadlineFieldKeys.BOOK)) {
                continue; // das Buch prüft der Evaluator; eine Angabe von dir erledigt es
            }
            switch (field.status()) {
                case CONFLICT -> conflicts.computeIfAbsent(field.key(), k -> new ArrayList<>()).add(field);
                case NOT_FOUND -> {
                    if (notFound.add(field.key())) {
                        notFoundFields.put(field.key(), field);
                    }
                }
                case EXPLICIT, DERIVED -> {
                    if (field.origin() == ExtractionOrigin.AI && !field.verified()) {
                        open.add(Entry.open(Kind.PROOF_MISSING, FIELD_UNVERIFIED.formatted(field.label(),
                                field.value()), field.source(), Remedy.CHECK, field.key()));
                    }
                }
            }
        }
        for (List<ExtractedField> conflicting : conflicts.values()) {
            ExtractedField first = conflicting.getFirst();
            Set<String> values = new LinkedHashSet<>();
            conflicting.forEach(f -> values.add(f.value()));
            open.add(Entry.open(Kind.CONFLICT, FIELD_CONFLICT.formatted(first.label(), String.join(", ", values)),
                    first.source(), Remedy.CHECK, first.key()));
        }
        Set<String> found = new LinkedHashSet<>();
        fields.stream().filter(f -> f.status() != FieldStatus.NOT_FOUND).forEach(f -> found.add(f.key()));
        for (ExtractedField field : notFoundFields.values()) {
            if (!found.contains(field.key())) {
                open.add(Entry.open(Kind.INFORMATION_MISSING, FIELD_NOT_FOUND.formatted(field.label()),
                        SourceReference.NONE, Remedy.CHECK, field.key()));
            }
        }
    }

    /** Ein offener Kandidat: welche Merkmale fehlen, in Sätzen. */
    private static Entry candidate(ExceptionEvidence candidate, List<ExtractedField> fields) {
        String name = name(candidate);
        List<String> sentences = new ArrayList<>();
        if (candidate.matterRelation() != Proof.PROVEN) {
            sentences.add(RELATION_OPEN.formatted(name));
        }
        if (candidate.effectiveness() == Proof.OPEN) {
            sentences.add(EFFECT_OPEN.formatted(name));
        } else if (candidate.effectiveness() == Proof.NOT_PROVEN) {
            sentences.add(EFFECT_NOT_PROVEN.formatted(name));
        }
        Kind kind = Kind.PROOF_MISSING;
        String request = "";
        if (candidate.legalEffect() == Proof.NOT_PROVEN) {
            sentences.add(REQUESTED_ONLY);
            request = REQUESTED_ONLY_REQUEST;
            kind = Kind.DOCUMENT_MISSING;
        } else if (candidate.legalEffect() == Proof.OPEN) {
            String effect = legalEffect(candidate, name);
            sentences.add(effect);
            request = GRANT_CLAIMED.equals(effect) ? GRANT_CLAIMED_REQUEST : "";
        }
        return Entry.open(kind, String.join(" ", sentences), request, location(fields, candidate), Remedy.DOCUMENT,
                candidate.exception().id());
    }

    /** Der Befund zur Rechtswirkung eines offenen Kandidaten. */
    private static String legalEffect(ExceptionEvidence candidate, String name) {
        for (String evidence : candidate.evidence()) {
            if (evidence.equals(DeadlineRuleEvaluator.GRANT_CLAIMED)) {
                return GRANT_CLAIMED;
            }
            if (evidence.equals(DeadlineRuleEvaluator.ISSUER_UNPROVEN)) {
                return ISSUER_UNPROVEN;
            }
            if (evidence.startsWith(DeadlineRuleEvaluator.ISSUER_NOT_COMPETENT)) {
                return ISSUER_NOT_COMPETENT;
            }
        }
        return LEGAL_EFFECT_OPEN.formatted(name);
    }

    private static String name(ExceptionEvidence candidate) {
        return candidate.exception().legalBasis().isBlank() ? candidate.exception().id()
                : candidate.exception().legalBasis();
    }

    /** Fundstelle eines Kandidaten: das Feld, dessen Wortlaut als Beleg dient. */
    private static SourceReference location(List<ExtractedField> fields, ExceptionEvidence candidate) {
        for (ExtractedField field : fields) {
            if (field.source().isEmpty()) {
                continue;
            }
            String quote = field.source().excerpt().isEmpty() ? field.rawValue() : field.source().excerpt();
            if (candidate.evidence().contains(quote)) {
                return field.source();
            }
        }
        for (String key : List.of(DeadlineFieldKeys.ACCOUNT_CATEGORY, DeadlineFieldKeys.BOOKING_POINT,
                DeadlineFieldKeys.BUDGET_ITEM, DeadlineFieldKeys.SECTION)) {
            SourceReference found = location(fields, key);
            if (!found.isEmpty()) {
                return found;
            }
        }
        return SourceReference.NONE;
    }

    private static SourceReference location(List<ExtractedField> fields, String key) {
        return fields.stream().filter(f -> f.key().equals(key) && !f.source().isEmpty()).map(ExtractedField::source)
                .findFirst().orElse(SourceReference.NONE);
    }

    /** Ob der Abschluss zu genau diesem Dokumentstand, Katalog und Wissensstand gehört. */
    private boolean current(ExceptionCheckClosure closure, DocumentRef document, String generation) {
        return closure.document().equals(document) && closure.catalogVersion().equals(catalogVersion())
                && closure.knowledgeGeneration().equals(generation);
    }

    /** Einordnung: die bestätigte Wahl des Benutzers, sonst die Einschätzung der App. */
    private static DeadlineReview.Classification classification(DocumentAnalysis analysis,
                                                                Map<String, List<AnalysisSection>> matters,
                                                                List<UserInput> inputs, List<Entry> open,
                                                                List<Entry> done) {
        Optional<UserInput> chosen = input(inputs, "", UserInput.Field.CLASSIFICATION);
        DeadlineReview.Classification guess = guess(analysis, matters);
        if (chosen.isEmpty()) {
            return guess;
        }
        if (!chosen.get().confirmedFor(analysis.document())) {
            open.add(toConfirm(chosen.get()));
            return guess;
        }
        done.add(userDone(chosen.get()));
        return new DeadlineReview.Classification(chosen.get().value(), true, guess.reason());
    }

    private static DeadlineReview.Classification guess(DocumentAnalysis analysis,
                                                       Map<String, List<AnalysisSection>> matters) {
        // Die Zerlegung ordnet selbst ein (Mustersuche Version 2): Eine Rechtsquelle hat dann keine Sachverhalte.
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                if (field.key().equals(DeadlineFieldKeys.DOCUMENT_CLASS) && usable(field)
                        && field.value().equals(UserInput.LEGAL_SOURCE)) {
                    return new DeadlineReview.Classification(UserInput.LEGAL_SOURCE, false,
                            field.note().isBlank() ? REASON_DEFAULT_LEGAL_SOURCE : field.note());
                }
            }
        }
        boolean namedMatters = matters.keySet().stream().anyMatch(id -> !id.isEmpty());
        if (namedMatters) {
            return new DeadlineReview.Classification(UserInput.SINGLE_CASE, false, REASON_MATTERS);
        }
        for (AnalysisSection section : analysis.sections()) {
            for (ExtractedField field : section.fields()) {
                if (field.key().equals(DeadlineFieldKeys.DOCUMENT_KIND) && usable(field)
                        && LEGAL_SOURCE_KINDS.matcher(field.value()).find() && !mentionsAccount(analysis)) {
                    return new DeadlineReview.Classification(UserInput.LEGAL_SOURCE, false,
                            REASON_LEGAL_SOURCE.formatted(field.rawValue()));
                }
            }
        }
        return new DeadlineReview.Classification(UserInput.SINGLE_CASE, false, REASON_DEFAULT);
    }

    private static boolean mentionsAccount(DocumentAnalysis analysis) {
        return analysis.sections().stream().flatMap(s -> s.fields().stream())
                .anyMatch(f -> usable(f) && (f.key().equals(DeadlineFieldKeys.OBJECT_ACCOUNT)
                        || f.key().equals(DeadlineFieldKeys.BOOKING_POINT)
                        || f.key().equals(DeadlineFieldKeys.MANAGER_NUMBER)));
    }

    private static boolean usable(ExtractedField field) {
        return field.status() == FieldStatus.EXPLICIT || field.status() == FieldStatus.DERIVED;
    }

    /**
     * Die Abschnitte je Kennung der Zerlegung. Hat das Dokument keinen benannten Sachverhalt, ist es als Ganzes einer
     * (alle Abschnitte unter leerer Kennung); sonst zählen nur die benannten, der Kopf gibt nur den Aussteller.
     */
    private static Map<String, List<AnalysisSection>> matters(DocumentAnalysis analysis) {
        Map<String, List<AnalysisSection>> grouped = new LinkedHashMap<>();
        for (AnalysisSection section : analysis.sections()) {
            grouped.computeIfAbsent(section.matterId(), id -> new ArrayList<>()).add(section);
        }
        if (grouped.keySet().stream().anyMatch(id -> !id.isEmpty())) {
            grouped.remove("");
        }
        return grouped;
    }

    /** Fasst Sachverhalte mit derselben stabilen Kennung zusammen (dasselbe Konto zweimal genannt). */
    private static Map<String, List<AnalysisSection>> byKey(Map<String, List<AnalysisSection>> grouped) {
        Map<String, List<AnalysisSection>> byKey = new LinkedHashMap<>();
        for (Map.Entry<String, List<AnalysisSection>> group : grouped.entrySet()) {
            List<ExtractedField> fields = new ArrayList<>();
            group.getValue().forEach(section -> fields.addAll(section.fields()));
            byKey.computeIfAbsent(MatterKeys.of(group.getKey(), fields), key -> new ArrayList<>())
                    .addAll(group.getValue());
        }
        return byKey;
    }

    private static List<ExtractedField> fields(List<AnalysisSection> sections) {
        List<ExtractedField> fields = new ArrayList<>();
        sections.forEach(section -> fields.addAll(section.fields()));
        return fields;
    }

    private static Optional<UserInput> input(List<UserInput> inputs, String matterKey, UserInput.Field field) {
        return inputs.stream().filter(i -> i.field() == field && i.matterKey().equals(field.documentWide() ? ""
                : matterKey)).findFirst();
    }

    private static Entry toConfirm(UserInput input) {
        return Entry.open(Kind.INFORMATION_MISSING, TO_CONFIRM.formatted(input.field().label(), input.shownValue()),
                TO_CONFIRM_REQUEST,
                SourceReference.NONE, Remedy.INPUT, input.field().name());
    }

    private static Entry userDone(UserInput input) {
        return new Entry(Kind.INFORMATION_MISSING, USER_VALUE.formatted(input.field().label(), input.shownValue()), "",
                SourceReference.NONE, Remedy.INPUT, input.field().name(), SETTLED_BY_USER);
    }
}
