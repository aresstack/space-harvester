package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.ui.content.ArtifactPane;
import com.aresstack.spaceharvester.app.ui.content.ChatPanel;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Der Ort der Artefakte im Command Deck (ADR 0056 §1): Ein Verweis im Chat öffnet das Artefakt als Reiter im gerade
 * gezeigten Bereich ({@link DeckArtifactTabs}); die Perspektive wechselt nicht.
 * <ul>
 *   <li>{@link #open}: holt den Reiter im gezeigten Bereich nach vorn (Einstellungen über dem Deck gehen dafür zu).</li>
 *   <li>{@link #focus}: das Artefakt im vorderen Reiter des gezeigten Bereichs, wenn es zum Projekt des offenen Chats
 *       gehört (für die Schreibwerkzeuge der KI).</li>
 *   <li>{@link #changed}: schaltet nicht um (ADR 0047 §5). Ein offener Reiter zeigt den neuen Stand selbst; steht er
 *       nicht vorn, meldet die Statuszeile „angelegt“ oder „geändert“, solange das Deck zu sehen ist.</li>
 * </ul>
 */
final class DeckArtifacts implements com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place {

    private final ChatArtifactStore store;
    private final Supplier<DeckArea> area;
    private final Function<DeckArea, DeckArtifactTabs> tabsOf;
    private final Consumer<String> status;
    private final Runnable reveal;
    private final BooleanSupplier active;
    private Path folder;
    private String chatId;

    DeckArtifacts(ChatArtifactStore store, Supplier<DeckArea> area, Function<DeckArea, DeckArtifactTabs> tabsOf,
                  Consumer<String> status, Runnable reveal, BooleanSupplier active) {
        this.store = Objects.requireNonNull(store, "store");
        this.area = Objects.requireNonNull(area, "area");
        this.tabsOf = Objects.requireNonNull(tabsOf, "tabsOf");
        this.status = status == null ? text -> { } : status;
        this.reveal = reveal == null ? () -> { } : reveal;
        this.active = active == null ? () -> true : active;
    }

    /** Ob der gezeigte Bereich eine Reiterzeile hat; ohne öffnet der Verweis wie in einer Perspektive ohne Ort. */
    @Override
    public boolean available() {
        return tabsOf.apply(area.get()) != null;
    }

    @Override
    public void chat(Path folder, String chatId) {
        this.folder = folder;
        this.chatId = chatId;
    }

    @Override
    public void open(String artifactId) {
        if (chatId == null || artifactId == null) {
            return;
        }
        String id = artifactId.strip().toUpperCase(Locale.ROOT);
        String projectId = store.projectOf(folder, chatId);
        ChatArtifact artifact = store.readInProject(projectId, id);
        if (artifact == null) {
            return;
        }
        DeckArtifactTabs tabs = tabsOf.apply(area.get());
        if (tabs == null) {
            return;
        }
        reveal.run();
        tabs.open(projectId, artifact.id(), artifact.title());
    }

    @Override
    public void changed(String artifactId) {
        if (chatId == null || artifactId == null || !active.getAsBoolean()) {
            return;
        }
        String id = artifactId.strip().toUpperCase(Locale.ROOT);
        ChatArtifact artifact = store.read(folder, chatId, id);
        if (artifact == null || id.equals(focus())) {
            return;
        }
        status.accept(ArtifactPane.kind(artifact) + " „" + artifact.title() + "“ "
                + (artifact.revision() <= 1 ? "angelegt" : "geändert"));
    }

    @Override
    public String focus() {
        DeckArtifactTabs tabs = chatId == null ? null : tabsOf.apply(area.get());
        DeckArtifactTabs.Tab front = tabs == null ? null : tabs.front();
        if (front == null) {
            return null;
        }
        Path owner = store.owner(folder, chatId);
        return owner != null && owner.equals(store.projectOwner(front.projectId)) ? front.artifactId : null;
    }
}
