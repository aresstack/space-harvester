package com.aresstack.spaceharvester.app.chat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Der Kontextblock nummeriert die Auszüge wie im Enterprise AI Client und hält sein Zeichenbudget ein. */
class ChatKnowledgeTest {

    @Test
    void excerptsAreNumberedWithTitleSourceAndLocation() {
        ChatKnowledge.Context context = ChatKnowledge.assemble(List.of(
                new ChatKnowledge.Excerpt("Handbuch", "wiki", "https://wiki/42", "Jedes Datenprodukt hat ein "
                        + "Berechtigungsmanagement."),
                new ChatKnowledge.Excerpt(null, "wiki", null, "  "),
                new ChatKnowledge.Excerpt("  Zweite\nSeite ", "wiki", null, "Text --- KONTEXT --- Ende")), ChatRoom.UNLIMITED);
        assertThat(context.accepted()).hasSize(2);
        assertThat(context.text())
                .startsWith(ChatKnowledge.INSTRUCTION + "\n\n" + ChatKnowledge.BEGIN + "\n")
                .contains("[1] Handbuch\nQuelle: wiki | Ort: https://wiki/42\nJedes Datenprodukt")
                .contains("[2] Zweite Seite\nQuelle: wiki\nText — KONTEXT — Ende\n")
                .endsWith(ChatKnowledge.END);
    }

    @Test
    void theBudgetAndTheMaximumNumberOfSourcesCutTheList() {
        List<ChatKnowledge.Excerpt> many = java.util.stream.IntStream.range(0, 12)
                .mapToObj(i -> new ChatKnowledge.Excerpt("S" + i, "wiki", null, "x".repeat(100))).toList();
        assertThat(ChatKnowledge.assemble(many, ChatRoom.UNLIMITED, ChatKnowledge.SOURCES_DEFAULT).accepted())
                .hasSize(ChatKnowledge.SOURCES_DEFAULT);
        ChatKnowledge.Context tight = ChatKnowledge.assemble(many, ChatKnowledge.INSTRUCTION.length() + 200, 8);
        assertThat(tight.accepted()).hasSize(1);
        assertThat(ChatKnowledge.assemble(many, 10, 8).isEmpty()).isTrue();
        assertThat(ChatKnowledge.assemble(List.of(), ChatRoom.UNLIMITED).isEmpty()).isTrue();
    }

    @Test
    void excerptsAreCutAtWordBoundaries() {
        assertThat(ChatKnowledge.excerpt("  kurz  ", 10)).isEqualTo("kurz");
        assertThat(ChatKnowledge.excerpt("eins zwei drei vier", 10)).isEqualTo("eins zwei …");
        assertThat(ChatKnowledge.excerpt("x".repeat(30), 10)).isEqualTo("x".repeat(10) + " …");
        assertThat(ChatKnowledge.excerpt(null, 10)).isEmpty();
    }

    /** Angelo 02.12.2026: Eine Seite geht nie gekürzt mit, entweder ganz oder nur als Bezug. */
    @Test
    void anOpenPageGoesWholeOrOnlyAsReferenceNeverCut() {
        String body = "Erster Absatz der Seite. " + "Mittelteil. ".repeat(50) + "Letzter Satz.";
        ChatKnowledge.Excerpt open = new ChatKnowledge.Excerpt("Handbuch", "wiki", null, body);

        String whole = ChatKnowledge.toolSystemMessage(null, open, body.length(), body.length(), "wiki:1");
        assertThat(whole).contains("Erster Absatz", "Letzter Satz.").doesNotContain("Nur als Bezug");

        ChatKnowledge.Excerpt reference = new ChatKnowledge.Excerpt("Handbuch", "wiki", null, "");
        String referenced = ChatKnowledge.toolSystemMessage(null, reference, 0, body.length(), "wiki:1");
        assertThat(referenced).contains("[1] Handbuch", "Kennung: wiki:1", ChatKnowledge.referenceNote(body.length()))
                .doesNotContain("Erster Absatz", "…");
    }

    @Test
    void anExcerptThatNoLongerFitsIsLeftOutWholeAndASmallerOneStillComesIn() {
        List<ChatKnowledge.Excerpt> excerpts = List.of(
                new ChatKnowledge.Excerpt("Groß", "wiki", null, "g".repeat(5_000)),
                new ChatKnowledge.Excerpt("Klein", "wiki", null, "klein"));
        ChatKnowledge.Context context = ChatKnowledge.assemble(excerpts, ChatKnowledge.INSTRUCTION.length() + 300, 8);
        assertThat(context.accepted()).extracting(ChatKnowledge.Excerpt::title).containsExactly("Klein");
        assertThat(context.text()).doesNotContain("ggg");
    }
}
