package com.aresstack.spaceharvester.app.ui.content;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Der Verteiler hinter dem Ort der Artefakte (ADR 0056 §1): Öffnen und Fokus gehen an die Perspektive, die gerade offen
 * ist; Chatwechsel und Änderungen der KI an alle; ohne eigenen Ort gilt die Leseansicht wie bisher.
 */
class ArtifactPlacesTest {

    /** Merkt sich jeden Aufruf als Text. */
    private static final class Recorder implements ChatPanel.ArtifactHost {
        final List<String> calls = new ArrayList<>();
        final String focus;

        Recorder(String focus) {
            this.focus = focus;
        }

        @Override
        public void chat(Path folder, String chatId) {
            calls.add("chat " + chatId);
        }

        @Override
        public void open(String artifactId) {
            calls.add("open " + artifactId);
        }

        @Override
        public void changed(String artifactId) {
            calls.add("changed " + artifactId);
        }

        @Override
        public String focus() {
            return focus;
        }
    }

    @Test
    void openAndFocusGoToTheCurrentPerspectiveChatAndChangesToAll() {
        Recorder reader = new Recorder("D1");
        Recorder deck = new Recorder("D2");
        AtomicReference<String> perspective = new AtomicReference<>("harvester");
        ArtifactPlaces places = new ArtifactPlaces(reader, perspective::get);
        places.chat(null, "gartenchat");
        places.place("command-deck", deck);
        assertThat(deck.calls).as("ein später gesetzter Ort erfährt den offenen Chat").containsExactly(
                "chat gartenchat");

        places.open("D1");
        assertThat(places.focus()).isEqualTo("D1");
        perspective.set("command-deck");
        places.open("D2");
        assertThat(places.focus()).isEqualTo("D2");
        places.changed("D3");
        places.chat(null, "umzugschat");
        perspective.set("proving-ground");
        places.open("D4");

        assertThat(reader.calls).containsExactly("chat gartenchat", "open D1", "changed D3", "chat umzugschat",
                "open D4");
        assertThat(deck.calls).containsExactly("chat gartenchat", "open D2", "changed D3", "chat umzugschat");
    }

    @Test
    void aPlaceWithoutRoomLeavesTheLinkToTheReadingView() {
        Recorder reader = new Recorder("D1");
        java.util.concurrent.atomic.AtomicBoolean room = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.List<String> deckCalls = new java.util.ArrayList<>();
        ArtifactPlaces.Place deck = new ArtifactPlaces.Place() {
            @Override
            public boolean available() {
                return room.get();
            }

            @Override
            public void chat(Path folder, String chatId) {
            }

            @Override
            public void open(String artifactId) {
                deckCalls.add("open " + artifactId);
            }

            @Override
            public String focus() {
                return "D9";
            }
        };
        ArtifactPlaces places = new ArtifactPlaces(reader, () -> "command-deck");
        places.place("command-deck", deck);
        places.open("D1");
        assertThat(places.focus()).isEqualTo("D1");
        room.set(true);
        places.open("D2");
        assertThat(places.focus()).isEqualTo("D9");
        assertThat(reader.calls).containsExactly("open D1");
        assertThat(deckCalls).containsExactly("open D2");
    }
}
