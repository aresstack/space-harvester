package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Die Artefakt-Reiter für den Chat (ADR 0053 §2): {@link ChatPanel.ArtifactHost} bedient von den Reitern der
 * Leseansicht statt von einer eigenen Artefakt-Mitte.
 * <ul>
 *   <li>{@link #open}: ein Verweis im Chat bringt das Artefakt als Reiter nach vorn.</li>
 *   <li>{@link #focus}: das Artefakt im vorderen Reiter, wenn es zum Projekt des offenen Chats gehört.</li>
 *   <li>{@link #changed}: ein offener Reiter zeigt die Änderung von selbst ({@link ArtifactView}). Ist das Artefakt
 *       nicht offen, öffnet sich nichts (ADR 0047 §6 Punkt 8): die Zahl am Chip „Artefakte“ steigt, die Statuszeile
 *       meldet es einmal.</li>
 * </ul>
 * Offene Reiter gehören dem Fenster, nicht dem Chat: Ein Chatwechsel schließt und öffnet keine Reiter.
 */
final class ReaderArtifacts implements ChatPanel.ArtifactHost {

    private final ChatArtifactStore store;
    private final ReaderTabs tabs;
    private final PageDetailPanel detail;
    private final Consumer<String> status;
    /** Holt die Leseansicht nach vorn, wenn ein Verweis ein Artefakt öffnet. */
    private final Runnable reveal;
    private Path folder;
    private String chatId;
    /** Ob links die Artefakte stehen: dann zählt der Chip nicht. */
    private boolean front;
    /** Je Projekt (Ordner seiner Artefakte), wie viele Artefakte die KI ungesehen geändert hat. */
    private final java.util.Map<Path, Integer> unseen = new java.util.HashMap<>();
    private int shownUnseen;
    private IntConsumer unseenChanged = count -> { };

    ReaderArtifacts(ChatArtifactStore store, ReaderTabs tabs, PageDetailPanel detail, Consumer<String> status,
                    Runnable reveal) {
        this.store = Objects.requireNonNull(store, "store");
        this.tabs = Objects.requireNonNull(tabs, "tabs");
        this.detail = Objects.requireNonNull(detail, "detail");
        this.status = status == null ? text -> { } : status;
        this.reveal = reveal == null ? () -> { } : reveal;
    }

    @Override
    public void chat(Path folder, String chatId) {
        this.folder = folder;
        this.chatId = chatId;
        // Der Chip zählt nur, was im Projekt des Chats ungesehen ist.
        publishUnseen();
    }

    @Override
    public void open(String artifactId) {
        if (chatId == null || artifactId == null) {
            return;
        }
        String id = artifactId.strip().toUpperCase(Locale.ROOT);
        String projectId = store.projectOf(folder, chatId);
        if (store.readInProject(projectId, id) == null) {
            return;
        }
        reveal.run();
        tabs.openArtifact(projectId, id);
    }

    @Override
    public void changed(String artifactId) {
        if (chatId == null || artifactId == null) {
            return;
        }
        String id = artifactId.strip().toUpperCase(Locale.ROOT);
        ChatArtifact artifact = store.read(folder, chatId, id);
        if (artifact == null) {
            return;
        }
        Path owner = store.owner(folder, chatId);
        boolean shown = detail.showsArtifactOf(owner) && id.equals(focus());
        if (!front && !shown && owner != null) {
            unseen.merge(owner, 1, Integer::sum);
            publishUnseen();
        }
        if (!shown) {
            status.accept((artifact.kind() == ChatArtifact.Kind.GRAPHIC ? "Grafik" : "Dokument") + " „"
                    + artifact.title() + "“ " + (artifact.revision() <= 1 ? "angelegt" : "geändert"));
        }
    }

    @Override
    public String focus() {
        Path owner = chatId == null ? null : store.owner(folder, chatId);
        if (owner == null || !detail.showsArtifactOf(owner)) {
            return null;
        }
        return detail.shownArtifact().map(PageDetailPanel.Place::pageId).orElse(null);
    }

    /** Ob links die Artefakte stehen; beim Zeigen verschwindet die Zahl am Chip. */
    void front(boolean shown) {
        front = shown;
        if (shown && unseenHere() > 0) {
            unseen.remove(store.owner(folder, chatId));
            publishUnseen();
        }
    }

    /** Meldet, wie viele Artefakte seit dem letzten Blick neu oder geändert sind (Chip an „Artefakte“). */
    void onUnseen(IntConsumer listener) {
        unseenChanged = listener == null ? count -> { } : listener;
    }

    private void publishUnseen() {
        int count = unseenHere();
        if (count != shownUnseen) {
            shownUnseen = count;
            unseenChanged.accept(count);
        }
    }

    private int unseenHere() {
        Path owner = chatId == null ? null : store.owner(folder, chatId);
        return owner == null ? 0 : unseen.getOrDefault(owner, 0);
    }
}
