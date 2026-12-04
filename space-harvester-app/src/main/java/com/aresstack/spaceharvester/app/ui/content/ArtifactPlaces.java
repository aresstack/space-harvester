package com.aresstack.spaceharvester.app.ui.content;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Der Verteiler hinter {@link ChatPanel.ArtifactHost} (ADR 0056 §1): Ein Artefakt öffnet dort, wo der Nutzer gerade
 * ist, nicht fest in der Leseansicht.
 * <ul>
 *   <li>{@link #open} und {@link #focus} gehen an den Ort der Perspektive, die gerade offen ist.</li>
 *   <li>{@link #chat} (anderer Chat offen) und {@link #changed} (die KI hat ein Artefakt angelegt oder geändert) gehen
 *       an alle Orte.</li>
 *   <li>Eine Perspektive ohne eigenen Ort nimmt den der Perspektive Space Harvester (die Leseansicht), wie bisher.</li>
 * </ul>
 */
public final class ArtifactPlaces implements ChatPanel.ArtifactHost {

    /** Ein Ort, der nicht immer einen Platz hat (etwa ein Bereich ohne Reiterzeile); ohne gilt die Leseansicht. */
    public interface Place extends ChatPanel.ArtifactHost {

        /** Ob der Ort gerade ein Artefakt zeigen kann. */
        boolean available();
    }

    private final ChatPanel.ArtifactHost harvester;
    private final Supplier<String> perspective;
    private final Map<String, ChatPanel.ArtifactHost> places = new LinkedHashMap<>();
    private Path folder;
    private String chatId;
    private boolean announced;

    /**
     * @param harvester   der Ort der Perspektive Space Harvester (die Reiter der Leseansicht)
     * @param perspective die Kennung der Perspektive, die gerade offen ist
     */
    public ArtifactPlaces(ChatPanel.ArtifactHost harvester, Supplier<String> perspective) {
        this.harvester = Objects.requireNonNull(harvester, "harvester");
        this.perspective = Objects.requireNonNull(perspective, "perspective");
    }

    /** Setzt den Ort der Perspektive {@code perspectiveId}; er erfährt sofort den offenen Chat. */
    public void place(String perspectiveId, ChatPanel.ArtifactHost host) {
        places.put(Objects.requireNonNull(perspectiveId, "perspectiveId"), Objects.requireNonNull(host, "host"));
        if (announced) {
            host.chat(folder, chatId);
        }
    }

    private ChatPanel.ArtifactHost current() {
        String id = perspective.get();
        ChatPanel.ArtifactHost place = id == null ? null : places.get(id);
        return place == null || place instanceof Place limited && !limited.available() ? harvester : place;
    }

    @Override
    public void chat(Path folder, String chatId) {
        this.folder = folder;
        this.chatId = chatId;
        announced = true;
        harvester.chat(folder, chatId);
        places.values().forEach(place -> place.chat(folder, chatId));
    }

    @Override
    public void open(String artifactId) {
        current().open(artifactId);
    }

    @Override
    public void changed(String artifactId) {
        harvester.changed(artifactId);
        places.values().forEach(place -> place.changed(artifactId));
    }

    @Override
    public String focus() {
        return current().focus();
    }
}
