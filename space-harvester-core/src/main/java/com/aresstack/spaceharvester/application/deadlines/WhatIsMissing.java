package com.aresstack.spaceharvester.application.deadlines;

import com.aresstack.spaceharvester.application.extraction.SourceReference;

import java.util.List;
import java.util.Objects;

/**
 * Die Liste „Was fehlt“ zu einem Dokument oder Sachverhalt (ADR 0035, Nachtrag Paket 4a): was der Benutzer noch
 * angeben, ablegen oder prüfen muss, bevor die Frist feststeht, und was schon erledigt ist. Sie entsteht an genau einer
 * Stelle im Core ({@link DeadlineReviewer}); Extraktionsansicht, annotierter Export und Chat lesen sie nur und zeigen
 * dieselben Sätze.
 *
 * @param open offene Einträge, in der Reihenfolge der Prüfung
 * @param done erledigte Einträge mit ihrer Herkunft ({@link Entry#settledBy()})
 */
public record WhatIsMissing(List<Entry> open, List<Entry> done) {

    /** Nichts offen, nichts erledigt. */
    public static final WhatIsMissing NOTHING = new WhatIsMissing(List.of(), List.of());

    public WhatIsMissing {
        open = List.copyOf(open);
        done = List.copyOf(done);
    }

    /** Ob nichts mehr fehlt. */
    public boolean complete() {
        return open.isEmpty();
    }

    /** Art eines Eintrags. */
    public enum Kind {
        /** Eine Angabe fehlt (Entstehungsjahr, Buch …) oder steht nicht im Text. */
        INFORMATION_MISSING,
        /** Eine Unterlage fehlt, etwa die Genehmigung zu einem Antrag. */
        DOCUMENT_MISSING,
        /** Eine Ausnahme ist genannt, aber nicht in allen Merkmalen nachgewiesen. */
        PROOF_MISSING,
        /** Angaben widersprechen sich. */
        CONFLICT,
        /** Die KI ist nicht gelaufen; nur die Mustersuche. */
        AI_NOT_RUN,
        /** Keine Rechtsquellen eingerichtet oder eingelesen. */
        LEGAL_SOURCES_EMPTY,
        /** Das gespeicherte Ergebnis stammt von einer früheren Version der Analyse. */
        OUTDATED
    }

    /** Was einen Eintrag erledigt; genau eine Aktion je Eintrag. */
    public enum Remedy {
        /** Eine Eingabe des Benutzers ({@link Entry#subject()} sagt, welche). */
        INPUT,
        /** Eine Unterlage ablegen. */
        DOCUMENT,
        /** Das Dokument für die KI freigeben (ADR 0028). */
        RELEASE,
        /** Etwas einrichten: Modell oder Rechtsquellen. */
        SETUP,
        /** Die Fundstelle im Dokument ansehen; die App kann es nicht selbst erledigen. */
        CHECK,
        /** Das Dokument neu analysieren. */
        REANALYZE
    }

    /**
     * Ein Eintrag. Er hat zwei Teile: den Befund als sachlichen Satz und, wo der Benutzer etwas tun soll, die
     * Aufforderung als eigenen Satz (UX-Manager 03.12.2026). Extraktionsansicht und Chat zeigen beide
     * ({@link #full()}); der annotierte Export zeigt nur den Befund, weil die Kopie an jemanden geht, dem die Anrede
     * nicht gilt.
     *
     * @param kind      Art
     * @param sentence  der Befund für Menschen, überall derselbe, ohne Anrede
     * @param request   die Aufforderung an den Benutzer, etwa „Lege die Genehmigung ab.“; leer ohne
     * @param location  Fundstelle im Dokument, {@link SourceReference#NONE} ohne
     * @param remedy    was ihn erledigt
     * @param subject   worauf er sich bezieht: bei {@link Remedy#INPUT} der Name von {@link UserInput.Field}, sonst
     *                  Feldschlüssel, Regel oder Hinweiscode; leer ohne
     * @param settledBy bei erledigten Einträgen die Herkunft, etwa „Angabe von dir“; bei offenen leer
     */
    public record Entry(Kind kind, String sentence, String request, SourceReference location, Remedy remedy,
                        String subject, String settledBy) {

        public Entry {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(sentence, "sentence");
            Objects.requireNonNull(remedy, "remedy");
            request = request == null ? "" : request;
            location = location == null ? SourceReference.NONE : location;
            subject = subject == null ? "" : subject;
            settledBy = settledBy == null ? "" : settledBy;
        }

        /** Ein offener Eintrag ohne Aufforderung. */
        public static Entry open(Kind kind, String sentence, SourceReference location, Remedy remedy,
                                 String subject) {
            return new Entry(kind, sentence, "", location, remedy, subject, "");
        }

        /** Ein offener Eintrag mit Aufforderung. */
        public static Entry open(Kind kind, String sentence, String request, SourceReference location, Remedy remedy,
                                 String subject) {
            return new Entry(kind, sentence, request, location, remedy, subject, "");
        }

        /** Befund und Aufforderung zusammen, wie Ansicht und Chat sie zeigen. */
        public String full() {
            return request.isEmpty() ? sentence : sentence + " " + request;
        }
    }
}
