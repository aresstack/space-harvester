package com.aresstack.spaceharvester.app.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Einzelne Nachrichten löschen und „Ab hier in neuem Chat fortsetzen“ (Angelo 01.12.2026). */
class ChatRecordContinueTest {

    private static ChatRecord chat() {
        return ChatRecord.fresh(1, "projekt", "gruppe")
                .plus(ChatRecord.Message.user("F1", 1), 1)
                .plus(ChatRecord.Message.assistant("A1", false, 2), 2)
                .plus(ChatRecord.Message.user("F2", 3), 3)
                .plus(ChatRecord.Message.assistant("A2", false, 4), 4);
    }

    @Test
    void deletingRemovesOnlyThatMessageAndKeepsTheChat() {
        ChatRecord chat = chat();
        ChatRecord less = chat.without(2);
        assertThat(less.messages()).extracting(ChatRecord.Message::text).containsExactly("F1", "A1", "A2");
        assertThat(less.id()).isEqualTo(chat.id());
        assertThat(less.modifiedAt()).isEqualTo(chat.modifiedAt());
        assertThat(less.projectId()).isEqualTo("projekt");
        assertThat(less.groupId()).isEqualTo("gruppe");
        assertThat(chat.messages()).hasSize(4);
        assertThatThrownBy(() -> chat.without(4)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void attachmentsOfADeletedQuestionMoveToTheNextQuestionSoTheirNumbersStay() {
        ChatRecord chat = ChatRecord.fresh(1)
                .plus(ChatRecord.Message.user("F1", 1, null, null, java.util.List.of("/a/bericht.pdf")), 1)
                .plus(ChatRecord.Message.user("F2", 2, null, null, java.util.List.of("/b/bericht.pdf")), 2)
                .plus(ChatRecord.Message.user("F3 bericht.pdf (2)", 3, null, null,
                        java.util.List.of("/c/bericht.pdf")), 3);
        ChatRecord less = chat.without(0);
        assertThat(less.messages()).extracting(ChatRecord.Message::text).containsExactly("F2", "F3 bericht.pdf (2)");
        assertThat(less.messages().get(0).attachments()).containsExactly("/a/bericht.pdf", "/b/bericht.pdf");
        assertThat(AttachmentChatTools.labels(java.util.List.of(java.nio.file.Path.of("/a/bericht.pdf"),
                java.nio.file.Path.of("/b/bericht.pdf"), java.nio.file.Path.of("/c/bericht.pdf"))))
                .containsValue("bericht.pdf (2)");
        // Die Zeile der zweiten Frage findet ihre Nachricht trotz der gewanderten Anhänge.
        assertThat(less.indexOf(chat.messages().get(1))).isZero();
    }

    @Test
    void indexOfFindsTheSameOrAnEqualMessage() {
        ChatRecord chat = chat();
        assertThat(chat.indexOf(chat.messages().get(3))).isEqualTo(3);
        assertThat(chat.indexOf(ChatRecord.Message.user("F2", 3))).isEqualTo(2);
        assertThat(chat.indexOf(ChatRecord.Message.user("weg", 9))).isEqualTo(-1);
        assertThat(chat.indexOf(null)).isEqualTo(-1);
    }

    @Test
    void continuingTakesTheHistoryUpToAndIncludingTheMessageIntoANewChat() {
        ChatRecord chat = chat();
        ChatRecord next = chat.continueFrom(1, "Mein Chat", 10);
        assertThat(next.id()).isNotEqualTo(chat.id());
        assertThat(next.messages()).extracting(ChatRecord.Message::text).containsExactly("F1", "A1");
        assertThat(next.title()).isEqualTo("Mein Chat (Fortsetzung)");
        assertThat(next.createdAt()).isEqualTo(10);
        assertThat(next.projectId()).isEqualTo("projekt");
        assertThat(next.groupId()).isEqualTo("gruppe");
        assertThat(chat.messages()).hasSize(4);
    }

    @Test
    void aContinuationOfAContinuationCountsOn() {
        assertThat(ChatRecord.continuationTitle("Chat")).isEqualTo("Chat (Fortsetzung)");
        assertThat(ChatRecord.continuationTitle("Chat (Fortsetzung)")).isEqualTo("Chat (Fortsetzung 2)");
        assertThat(ChatRecord.continuationTitle("Chat (Fortsetzung 2)")).isEqualTo("Chat (Fortsetzung 3)");
        assertThat(ChatRecord.continuationTitle(" ")).isEqualTo("Chat (Fortsetzung)");
    }
}
