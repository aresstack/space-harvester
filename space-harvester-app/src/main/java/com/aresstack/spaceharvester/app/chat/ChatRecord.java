package com.aresstack.spaceharvester.app.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Ein gespeicherter Chat (nach {@code ChatRecord} des Enterprise AI Client, verschlankt): Kennung, Titel, Zeiten und
 * die Nachrichten. Die Kennung ist eine UUID und bleibt; der Titel ist anfangs die Kennung und wird, was der Benutzer
 * beim Umbenennen eingibt (Angelo, 16.11.2026).
 *
 * @param id         UUID, zugleich Dateiname
 * @param title      Anzeigename; gleich {@code id}, solange nicht umbenannt
 * @param createdAt  Epoche in Millisekunden
 * @param modifiedAt Epoche in Millisekunden der letzten Nachricht oder Umbenennung
 * @param messages   die Nachrichten in Reihenfolge
 * @param projectId  das Projekt, zu dem der Chat gehört (ADR 0043, Nachtrag F2); {@code null} = Standardprojekt
 *                   „AresStack“. Eine Kennung, die es nicht (mehr) gibt, gilt ebenfalls als Standardprojekt; das
 *                   entscheidet {@code ProjectStore#resolve}, nicht der Chat. Geht mit dem Chat in den Papierkorb
 *                   und zurück, denn es steht in seiner Datei.
 * @param groupId    die farbige Gruppe innerhalb des Projekts (F2); {@code null} = ohne Gruppe, ebenso eine Kennung,
 *                   die das Projekt nicht kennt
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public record ChatRecord(String id, String title, long createdAt, long modifiedAt, List<Message> messages,
                         @com.fasterxml.jackson.annotation.JsonInclude(
                                 com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         String projectId,
                         @com.fasterxml.jackson.annotation.JsonInclude(
                                 com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         String groupId) {

    public ChatRecord {
        Objects.requireNonNull(id, "id");
        title = title == null || title.isBlank() ? id : title;
        messages = List.copyOf(messages == null ? List.of() : messages);
        projectId = projectId == null || projectId.isBlank() ? null : projectId;
        groupId = groupId == null || groupId.isBlank() ? null : groupId;
    }

    /** Ein Chat des Standardprojekts ohne Gruppe. */
    public ChatRecord(String id, String title, long createdAt, long modifiedAt, List<Message> messages) {
        this(id, title, createdAt, modifiedAt, messages, null, null);
    }

    /** Ein neuer, leerer Chat mit frischer UUID als Titel im Standardprojekt. */
    public static ChatRecord fresh(long now) {
        return fresh(now, null);
    }

    /** Ein neuer, leerer Chat mit frischer UUID als Titel im Projekt {@code projectId} (ADR 0043, F6). */
    public static ChatRecord fresh(long now, String projectId) {
        return fresh(now, projectId, null);
    }

    /** Ein neuer, leerer Chat im Projekt und gleich in einer seiner Gruppen („Neuer Chat in dieser Gruppe“). */
    public static ChatRecord fresh(long now, String projectId, String groupId) {
        String id = UUID.randomUUID().toString();
        return new ChatRecord(id, id, now, now, List.of(), projectId, groupId);
    }

    /**
     * Derselbe Chat in einem anderen Projekt, ohne Gruppe („In Projekt verschieben“); {@code null} = Standardprojekt.
     * Die Änderungszeit bleibt, damit der Chat in den Listen nicht nach oben springt.
     */
    public ChatRecord inProject(String newProjectId) {
        return new ChatRecord(id, title, createdAt, modifiedAt, messages, newProjectId, null);
    }

    /** Derselbe Chat in einer Gruppe seines Projekts; {@code null} = ohne Gruppe. Die Änderungszeit bleibt. */
    public ChatRecord inGroup(String newGroupId) {
        return new ChatRecord(id, title, createdAt, modifiedAt, messages, projectId, newGroupId);
    }

    /**
     * Derselbe Chat mit umgeschriebenem Text jeder Nachricht (etwa Verweise auf umgezogene Artefakte, ADR 0043 F3);
     * Änderungszeit und alles andere bleiben.
     */
    public ChatRecord withTexts(java.util.function.UnaryOperator<String> rewrite) {
        List<Message> next = new ArrayList<>(messages.size());
        for (Message message : messages) {
            next.add(new Message(message.role(), rewrite.apply(message.text()), message.cancelled(), message.at(),
                    message.area(), message.scope(), message.sources(), message.attachments(),
                    message.references(), message.artifacts()));
        }
        return new ChatRecord(id, title, createdAt, modifiedAt, next, projectId, groupId);
    }

    /** Ob der Titel vom Benutzer stammt (nicht mehr die Kennung). */
    public boolean renamed() {
        return !title.equals(id);
    }

    public boolean isEmpty() {
        return messages.isEmpty();
    }

    public ChatRecord withTitle(String newTitle, long now) {
        return new ChatRecord(id, newTitle, createdAt, now, messages, projectId, groupId);
    }

    public ChatRecord plus(Message message, long now) {
        List<Message> next = new ArrayList<>(messages);
        next.add(message);
        return new ChatRecord(id, title, createdAt, now, next, projectId, groupId);
    }

    /**
     * Derselbe Chat ohne die Nachricht an {@code index} (Angelo 01.12.2026: einzelne Fragen, Antworten oder
     * Fehlermeldungen aus dem Verlauf löschen). Nur diese eine Nachricht fällt weg, die Antwort darunter bleibt. Da der
     * Verlauf bei jeder Frage aus den gespeicherten Nachrichten neu gebaut wird ({@code ChatTurn#conversation}), geht
     * sie danach auch nicht mehr an das Modell; Werkzeugaufrufe einer Antwort werden nie gespeichert und fallen
     * deshalb mit ihr weg. Die Änderungszeit bleibt, damit der Chat in den Listen nicht nach oben springt.
     */
    public ChatRecord without(int index) {
        Objects.checkIndex(index, messages.size());
        List<Message> next = new ArrayList<>(messages);
        Message removed = next.remove(index);
        if (removed.user() && !removed.attachments().isEmpty()) {
            // Spätere Fragen nennen ihre Anhänge mit Nummern über alle Anhänge des Chats („bericht.pdf (2)“,
            // AttachmentChatTools.labels). Damit diese Nummern stimmen, wandern die Anhänge der gelöschten Frage an den
            // Anfang der nächsten Frage; die Reihenfolge aller Anhänge bleibt so gleich.
            for (int i = index; i < next.size(); i++) {
                Message later = next.get(i);
                if (later.user()) {
                    List<String> carried = new ArrayList<>(removed.attachments());
                    carried.addAll(later.attachments());
                    next.set(i, new Message(later.role(), later.text(), later.cancelled(), later.at(), later.area(),
                            later.scope(), later.sources(), carried, later.references(), later.artifacts()));
                    break;
                }
            }
        }
        return new ChatRecord(id, title, createdAt, modifiedAt, next, projectId, groupId);
    }

    /**
     * Derselbe Chat mit den Nachrichten vor {@code index} (Angelo 02.12.2026, wie in ChatGPT): „Erneut versuchen“ und
     * „Bearbeiten“ verwerfen die Frage an {@code index} samt allem danach und schicken sie von dort neu ab.
     */
    public ChatRecord before(int index) {
        Objects.checkIndex(index, messages.size());
        return new ChatRecord(id, title, createdAt, modifiedAt, messages.subList(0, index), projectId, groupId);
    }

    /**
     * Die Stelle von {@code message} im Verlauf: zuerst dieselbe Nachricht, sonst die erste gleiche (ein Chat wird
     * zwischendurch neu von der Platte gelesen); {@code -1}, wenn es sie nicht mehr gibt.
     */
    public int indexOf(Message message) {
        for (int i = 0; i < messages.size(); i++) {
            if (messages.get(i) == message) {
                return i;
            }
        }
        if (message == null) {
            return -1;
        }
        int equal = messages.indexOf(message);
        if (equal >= 0) {
            return equal;
        }
        // Eine Frage, an die beim Löschen davor Anhänge gewandert sind ({@link #without}): Rolle, Zeit und Text.
        for (int i = 0; i < messages.size(); i++) {
            Message candidate = messages.get(i);
            if (candidate.role().equals(message.role()) && candidate.at() == message.at()
                    && candidate.text().equals(message.text())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * „Ab hier in neuem Chat fortsetzen“ (Angelo 01.12.2026, wie in ChatGPT): ein neuer Chat mit frischer Kennung im
     * selben Projekt und derselben Gruppe, der den Verlauf bis einschließlich der Nachricht an {@code index} übernimmt.
     * Dieser Chat bleibt unverändert.
     *
     * @param name der Anzeigename dieses Chats; der neue heißt {@link #continuationTitle} davon
     */
    public ChatRecord continueFrom(int index, String name, long now) {
        Objects.checkIndex(index, messages.size());
        String newId = UUID.randomUUID().toString();
        return new ChatRecord(newId, continuationTitle(name), now, now, messages.subList(0, index + 1), projectId,
                groupId);
    }

    private static final java.util.regex.Pattern CONTINUATION =
            java.util.regex.Pattern.compile("^(.*) \\(Fortsetzung(?: (\\d{1,6}))?\\)$", java.util.regex.Pattern.DOTALL);

    /**
     * „Name (Fortsetzung)“; ist der Name schon eine Fortsetzung, zählt er weiter: „(Fortsetzung 2)“, „(Fortsetzung 3)“
     * (UX-Strang 01.12.2026), nie „(Fortsetzung) (Fortsetzung)“.
     */
    public static String continuationTitle(String name) {
        String base = name == null || name.isBlank() ? "Chat" : name.strip();
        java.util.regex.Matcher matcher = CONTINUATION.matcher(base);
        if (!matcher.matches()) {
            return base + " (Fortsetzung)";
        }
        int number = matcher.group(2) == null ? 1 : Integer.parseInt(matcher.group(2));
        return matcher.group(1) + " (Fortsetzung " + (number + 1) + ")";
    }

    /**
     * Eine Nachricht.
     *
     * @param role      {@code user} oder {@code assistant}
     * @param text      der Text; bei einer abgebrochenen Antwort der bis dahin empfangene
     * @param cancelled ob die Antwort abgebrochen wurde; sie bleibt sichtbar, geht aber nicht mehr an das Modell
     * @param at        Epoche in Millisekunden
     * @param area      bei einer Frage der Bereich in Worten, für den sie gestellt wurde (die Auswahl links beim
     *                  Senden, Angelo 21.11.2026: der Chat bleibt stehen, der Bereich wandert); {@code null} bei
     *                  Antworten und bei Chats aus der Zeit davor
     * @param scope     bei einer Frage die Kennung dieses Bereichs (Quelle, Space, Seite), an der ein Wechsel des
     *                  Bereichs erkannt wird, auch wenn zwei Bereiche gleich heißen; {@code null} wie {@code area}
     * @param sources   bei einer Antwort die nummerierten Quellen, die das Modell hatte (Position = Nummer, ab 1);
     *                  leer bei Fragen, ohne Quellen und bei Chats aus der Zeit davor
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(String role, String text, boolean cancelled, long at, String area, String scope,
                          @com.fasterxml.jackson.annotation.JsonInclude(
                                  com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                          List<Source> sources,
                          @com.fasterxml.jackson.annotation.JsonInclude(
                                  com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                          List<String> attachments,
                          @com.fasterxml.jackson.annotation.JsonInclude(
                                  com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                          List<Reference> references,
                          @com.fasterxml.jackson.annotation.JsonInclude(
                                  com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                          List<ArtifactReference> artifacts) {

        public static final String USER = "user";
        public static final String ASSISTANT = "assistant";

        public Message {
            Objects.requireNonNull(role, "role");
            text = text == null ? "" : text;
            area = area == null || area.isBlank() ? null : area;
            scope = scope == null || scope.isBlank() ? null : scope;
            sources = sources == null ? List.of() : List.copyOf(sources);
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            references = references == null ? List.of() : List.copyOf(references);
            artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        }

        public Message(String role, String text, boolean cancelled, long at, String area, String scope,
                       List<Source> sources, List<String> attachments, List<Reference> references) {
            this(role, text, cancelled, at, area, scope, sources, attachments, references, List.of());
        }

        public Message(String role, String text, boolean cancelled, long at, String area, String scope,
                       List<Source> sources, List<String> attachments) {
            this(role, text, cancelled, at, area, scope, sources, attachments, List.of());
        }

        public Message(String role, String text, boolean cancelled, long at, String area, String scope,
                       List<Source> sources) {
            this(role, text, cancelled, at, area, scope, sources, List.of());
        }

        public Message(String role, String text, boolean cancelled, long at, String area, String scope) {
            this(role, text, cancelled, at, area, scope, List.of());
        }

        public Message(String role, String text, boolean cancelled, long at) {
            this(role, text, cancelled, at, null, null);
        }

        public static Message user(String text, long at) {
            return new Message(USER, text, false, at, null, null);
        }

        /** Eine Frage samt dem Bereich, für den sie gestellt wurde: in Worten und als Kennung. */
        public static Message user(String text, long at, String area, String scope) {
            return new Message(USER, text, false, at, area, scope);
        }

        /**
         * Eine Frage samt ihren Dateianhängen (Pfade): Im Text stehen nur ihre Namen, den Inhalt liest das Modell per
         * {@link AttachmentChatTools} (Angelo 30.11.2026), auch in späteren Fragen desselben Chats.
         */
        public static Message user(String text, long at, String area, String scope, List<String> attachments) {
            return new Message(USER, text, false, at, area, scope, List.of(), attachments);
        }

        /**
         * Wie oben, samt Verweisen auf Knoten des Quellenbaums (Angelo 02.12.2026: aus dem Baum in den Chat gezogen):
         * Im Text stehen nur Titel und Kennung; die Knoten samt Unterseiten gehören ab dieser Frage zum Bereich des
         * Chats, das Modell liest sie mit den Werkzeugen der Wissensquellen.
         */
        public static Message user(String text, long at, String area, String scope, List<String> attachments,
                                   List<Reference> references) {
            return new Message(USER, text, false, at, area, scope, List.of(), attachments, references);
        }

        /**
         * Wie oben, samt Artefakten aus der Leiste (Angelo 04.12.2026); sie bleiben an der Frage, damit „Erneut
         * versuchen“ und „Bearbeiten“ sie wieder mitsenden.
         */
        public static Message user(String text, long at, String area, String scope, List<String> attachments,
                                   List<Reference> references, List<ArtifactReference> artifacts) {
            return new Message(USER, text, false, at, area, scope, List.of(), attachments, references, artifacts);
        }

        public static Message assistant(String text, boolean cancelled, long at) {
            return new Message(ASSISTANT, text, cancelled, at, null, null);
        }

        /** Eine Antwort samt ihren nummerierten Quellen. */
        public static Message assistant(String text, boolean cancelled, long at, List<Source> sources) {
            return new Message(ASSISTANT, text, cancelled, at, null, null, sources);
        }

        public boolean user() {
            return USER.equals(role);
        }

        public boolean assistant() {
            return ASSISTANT.equals(role);
        }
    }

    /**
     * Ein Verweis auf einen Knoten des Quellenbaums (Quelle, Space oder Seite samt Unterseiten), den der Benutzer in den
     * Chat gezogen hat (Angelo 02.12.2026). Kein Inhalt, nur die Kennung: Zugriff über die Werkzeuge der Wissensquellen.
     *
     * @param title    Titel des Knotens, wie der Baum ihn zeigt
     * @param sourceId Kennung der Wissensquelle
     * @param spaceKey Space oder {@code null} für die ganze Quelle
     * @param pageId   Seite samt Unterseiten oder {@code null} für den ganzen Space
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Reference(String title, String sourceId, String spaceKey, String pageId) {

        public Reference {
            Objects.requireNonNull(sourceId, "sourceId");
            title = title == null || title.isBlank() ? (pageId != null ? pageId : spaceKey != null ? spaceKey
                    : sourceId) : title.strip();
        }

        /** Die Wurzel im Bereich des Chats: Quelle, Space oder Seite samt Unterseiten. */
        public com.aresstack.spaceharvester.application.holdings.Selection.Root root() {
            return new com.aresstack.spaceharvester.application.holdings.Selection.Root(sourceId, spaceKey, pageId);
        }
    }

    /**
     * Ein Verweis auf ein Artefakt des Projekts (Dokument D…, Grafik G…, Buch B…), das der Benutzer aus der Leiste
     * „Artefakte“ in den Chat gezogen hat (Angelo 04.12.2026: etwa zwei doppelt angelegte Dokumente zum Zusammenlegen).
     * Die Kennung ist im Projekt eindeutig, der Titel oft nicht; im Text der Frage steht beides.
     *
     * @param id      Kennung des Artefakts, etwa D3
     * @param graphic ob es eine Grafik ist (sonst Dokument oder Buch)
     * @param title   Titel, wie die Leiste ihn zeigt
     */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record ArtifactReference(String id, boolean graphic, String title) {

        public ArtifactReference {
            Objects.requireNonNull(id, "id");
            title = title == null || title.isBlank() ? id : title.strip();
        }

        /** „Dokument D3 „Titel““, „Grafik G1 …“ oder „Buch B1 …“: so steht der Verweis in Frage und Regeln. */
        public String label() {
            String kind = graphic ? "Grafik" : id.startsWith("B") ? "Buch" : "Dokument";
            return kind + " " + id + " \u201E" + title + "\u201C";
        }
    }

    /**
     * Eine Quelle einer Antwort, wie sie das Modell als [n] zitieren konnte.
     *
     * @param title    Titel der Seite
     * @param sourceId Kennung der Wissensquelle
     * @param pageId   die Seite oder {@code null}, wenn nicht bekannt (etwa beim Überblick)
     * @param location Adresse der Seite oder {@code null}
     */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record Source(String title, String sourceId, String pageId, String location) {

        public Source {
            Objects.requireNonNull(sourceId, "sourceId");
        }

        /** Die Quelle eines Auszugs aus dem Kontext des Turns. */
        public static Source of(ChatKnowledge.Excerpt excerpt) {
            return new Source(excerpt.title(), excerpt.sourceId(), excerpt.pageId(), excerpt.location());
        }
    }
}
