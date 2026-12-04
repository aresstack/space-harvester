package com.aresstack.spaceharvester.app.chat.artifact;

import java.util.ArrayList;
import java.util.List;

/**
 * Ein Artefakt eines Projekts (ADR 0045 Abschnitt 1, ADR 0047): feste Kennung, Art, Titel, der Chat, der es erzeugt
 * hat ({@code chatId}, sonst {@code null}), die dauerhaften Freigaben für andere Chats ({@code grants}, ADR 0058) und
 * eine Folge von Revisionen. Jede
 * Änderung, ob von der KI oder vom Benutzer, hängt eine Revision an; nichts wird überschrieben. „Rückgängig“ ist selbst
 * eine Revision, die den Stand vor der aktuellen wiederherstellt und deren Vorgänger übernimmt, sodass wiederholtes
 * Rückgängig Schritt für Schritt zurückgeht.
 */
public record ChatArtifact(String id, Kind kind, String title, long createdAt, List<Revision> revisions,
                           String chatId, List<Grant> grants) {

    /** Ohne erzeugenden Chat (ältere Ablage, Buch, Tests). */
    public ChatArtifact(String id, Kind kind, String title, long createdAt, List<Revision> revisions) {
        this(id, kind, title, createdAt, revisions, null);
    }

    /** Ohne dauerhafte Freigaben (ADR 0058: neu angelegt oder aus einer älteren Datei). */
    public ChatArtifact(String id, Kind kind, String title, long createdAt, List<Revision> revisions, String chatId) {
        this(id, kind, title, createdAt, revisions, chatId, List.of());
    }

    /** Ein Recht, das ein anderer Chat an einem Artefakt dauerhaft hat (ADR 0058 §2); heute nur Schreiben. */
    public enum Right { WRITE }

    /**
     * Eine dauerhafte Freigabe (ADR 0058 §2, Angelo 04.12.2026: „Für immer erlauben wird der Chat mit seiner Chat-ID
     * fest hinzugefügt“): die Kennung des Chats und sein Recht. Ein Verweisfeld, kein Zahlenfeld: Fehlt die Liste in
     * einer älteren Datei, ist sie leer (#1737).
     */
    public record Grant(String chatId, Right right) {
    }

    /** Ob {@code chat} das Recht {@code right} dauerhaft hat. */
    public boolean granted(String chat, Right right) {
        if (chat == null) {
            return false;
        }
        for (Grant grant : grants) {
            if (chat.equals(grant.chatId()) && grant.right() == right) {
                return true;
            }
        }
        return false;
    }

    /** Mit der Freigabe {@code right} für {@code chat}; unverändert, wenn sie schon besteht. */
    ChatArtifact withGrant(String chat, Right right) {
        if (chat == null || chat.isBlank() || granted(chat, right)) {
            return this;
        }
        List<Grant> list = new ArrayList<>(grants);
        list.add(new Grant(chat, right));
        return new ChatArtifact(id, kind, title, createdAt, revisions, chatId, list);
    }

    /** Ohne die Freigabe {@code right} für {@code chat}. */
    ChatArtifact withoutGrant(String chat, Right right) {
        List<Grant> list = new ArrayList<>(grants);
        list.removeIf(grant -> grant.chatId() != null && grant.chatId().equals(chat) && grant.right() == right);
        return new ChatArtifact(id, kind, title, createdAt, revisions, chatId, list);
    }

    /** Dokument (Markdown in Abschnitten) oder Grafik (SVG). */
    public enum Kind { DOCUMENT, GRAPHIC }

    /** Wer eine Revision geschrieben hat. */
    public enum Origin { AI, USER }

    /**
     * Ein Stand des Artefakts.
     *
     * @param number  fortlaufend ab 1
     * @param parent  der Stand, auf den „Rückgängig“ zurückführt; 0 für den ersten
     * @param changed die Kennungen der berührten Abschnitte (für die Hervorhebung)
     * @param document die Abschnitte (nur Dokument)
     * @param svg      das SVG (nur Grafik)
     * @param edition  die Auflage, die dieser Stand abschließt (Buch, ADR 0047), sonst 0
     */
    public record Revision(long number, long parent, long at, Origin origin, String note, List<String> changed,
                           SectionDocument document, String svg, int edition) {
        public Revision {
            changed = changed == null ? List.of() : List.copyOf(changed);
            note = note == null ? "" : note;
            svg = svg == null ? "" : svg;
            document = document == null ? SectionDocument.empty() : document;
        }

        public Revision(long number, long parent, long at, Origin origin, String note, List<String> changed,
                        SectionDocument document, String svg) {
            this(number, parent, at, origin, note, changed, document, svg, 0);
        }

        Revision closing(int number) {
            return new Revision(this.number, parent, at, origin, note, changed, document, svg, number);
        }
    }

    /** Eine Auflage eines Buchs: Nummer, Zeit ihres letzten Stands, die Revision dazu; die neueste ist offen. */
    public record Edition(int number, long at, long revision, boolean current) {
    }

    /**
     * Die Auflagen (ADR 0047, Angelo 27.11.: globale Artefakte sind versioniert, ältere Auflagen bleiben ansehbar):
     * die abgeschlossenen in Reihenfolge und zuletzt die offene, an der gearbeitet wird.
     */
    public List<Edition> editions() {
        List<Edition> editions = new ArrayList<>();
        for (Revision each : revisions) {
            if (each.edition() > 0) {
                editions.add(new Edition(each.edition(), each.at(), each.number(), false));
            }
        }
        editions.add(new Edition(editions.size() + 1, current().at(), current().number(), true));
        return editions;
    }

    /** Der Stand einer Auflage (nur lesen und ausgeben); {@code null}, wenn es sie nicht gibt. */
    public Revision edition(int number) {
        for (Edition each : editions()) {
            if (each.number() == number) {
                return revision(each.revision());
            }
        }
        return null;
    }

    /** Schließt die offene Auflage mit ihrem letzten Stand ab. */
    ChatArtifact closeEdition() {
        int number = editions().size();
        List<Revision> list = new ArrayList<>(revisions);
        list.set(list.size() - 1, current().closing(number));
        return new ChatArtifact(id, kind, title, createdAt, list, chatId, grants);
    }

    public ChatArtifact {
        revisions = List.copyOf(revisions);
        grants = grants == null ? List.of() : grants.stream()
                .filter(grant -> grant != null && grant.chatId() != null && grant.right() != null).toList();
        title = title == null || title.isBlank() ? id : title.strip();
    }

    public Revision current() {
        return revisions.get(revisions.size() - 1);
    }

    public long revision() {
        return current().number();
    }

    public SectionDocument document() {
        return current().document();
    }

    /** Der Inhalt zum Anzeigen und Exportieren: Markdown des Dokuments oder das SVG der Grafik. */
    public String content() {
        return kind == Kind.GRAPHIC ? current().svg() : document().markdown();
    }

    /** Ob „Rückgängig“ etwas zurückholen kann. */
    public boolean undoable() {
        return current().parent() > 0;
    }

    public Revision revision(long number) {
        for (Revision revision : revisions) {
            if (revision.number() == number) {
                return revision;
            }
        }
        return null;
    }

    ChatArtifact with(Revision revision) {
        List<Revision> list = new ArrayList<>(revisions);
        list.add(revision);
        return new ChatArtifact(id, kind, title, createdAt, list, chatId, grants);
    }

    ChatArtifact withTitle(String newTitle) {
        return new ChatArtifact(id, kind, newTitle, createdAt, revisions, chatId, grants);
    }

    /** Mit dem Chat, der es erzeugt hat (ADR 0047: eine Tatsache, keine Ordnung). */
    ChatArtifact withChat(String creator) {
        return new ChatArtifact(id, kind, title, createdAt, revisions, creator, grants);
    }
}
