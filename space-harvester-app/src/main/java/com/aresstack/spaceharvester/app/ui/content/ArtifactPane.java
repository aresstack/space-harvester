package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore;
import com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle;

import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Ein Artefakt außerhalb der Leseansicht (ADR 0056 §3), etwa als Reiter im Command Deck: dieselben Karten wie in der
 * Leseansicht aus {@link ArtifactPage} (Lesen, Anhänge, Info) und dieselbe Podcast-Ansicht ({@link ArtifactPodcast},
 * ADR 0056 Schritt 4), nicht nachgebaut. Umgeschaltet wird über einen Umschalter in der Leiste unter dem Inhalt, wie
 * die E-Akte „Vorschau | Text | Extraktion | Exporte“ umschaltet; daneben steht die Leiste der gewählten Sicht
 * (Rückgängig, Löschen, Ausgabeformate in der Leseansicht; Abschrift und Steuerung in der Podcast-Ansicht). Eine Grafik
 * hat keine Podcast-Ansicht.
 * <p>
 * Es gibt je Ort höchstens eine solche Ansicht; sie zeigt immer das Artefakt des vorderen Reiters.
 */
public final class ArtifactPane {

    public static final String READING = "Leseansicht";
    public static final String PODCAST = "Podcast-Ansicht";
    public static final String ATTACHMENTS = "Anhänge";
    public static final String INFO = "Info";

    private final ArtifactPage page;
    /** Die Podcast-Ansicht; {@code null} ohne Chat der App (Tests). */
    private final ArtifactPodcast podcast;
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final SegmentedToggle toggle = new SegmentedToggle();
    private final JPanel foot = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));

    /**
     * @param chat   der Chat der App: sein Artefaktspeicher; die Info-Karte nennt und öffnet den erzeugenden Chat
     * @param status Statusmeldungen (Export, Rückgängig)
     * @param output der Ausgabeordner für „Exportieren als …“
     */
    public ArtifactPane(ChatPanel chat, Consumer<String> status, Supplier<Path> output) {
        this(chat.artifactStore(), status, output, new ArtifactPodcast(chat.context()));
        page.chats(chat::chatTitle, chat::openChat);
    }

    /** Ohne Chat und ohne Podcast-Ansicht: die Info-Karte nennt keinen erzeugenden Chat (Tests). */
    public ArtifactPane(ChatArtifactStore store, Consumer<String> status, Supplier<Path> output) {
        this(store, status, output, null);
    }

    ArtifactPane(ChatArtifactStore store, Consumer<String> status, Supplier<Path> output, ArtifactPodcast podcast) {
        page = new ArtifactPage(store, status, output);
        this.podcast = podcast;
        body.setOpaque(false);
        foot.setOpaque(false);
        body.add(page.reading(), READING);
        toggle.segment(READING);
        foot.add(page.footBar());
        if (podcast != null) {
            body.add(podcast.view(), PODCAST);
            toggle.segment(PODCAST);
            foot.add(podcast.foot());
        }
        body.add(page.attachments(), ATTACHMENTS);
        body.add(page.info(), INFO);
        toggle.segment(ATTACHMENTS).segment(INFO);
        toggle.setToolTipText(podcast == null
                ? "Sicht auf das Artefakt: lesen und bearbeiten, eingebettete Grafiken oder Angaben"
                : "Sicht auf das Artefakt: lesen und bearbeiten, als Podcast, eingebettete Grafiken oder Angaben");
        toggle.getAccessibleContext().setAccessibleName(String.join(", ", toggle.names()));
        toggle.onSelect(this::view);
        toggle.select(READING);
        // Ein neuer Stand (die KI oder der Benutzer hat geändert) baut die Podcast-Ansicht neu, solange sie vorn ist.
        page.onChanged(this::podcastShown);
    }

    /** Die Art in Worten (Statuszeile): Buch, Grafik oder Dokument. */
    public static String kind(ChatArtifact artifact) {
        return ArtifactPage.kind(artifact);
    }

    /** Die Karten des Artefakts, gestapelt; zu sehen ist die gewählte Sicht. */
    public JComponent component() {
        return body;
    }

    /** Der Umschalter „Leseansicht | Podcast-Ansicht | Anhänge | Info“ für die Leiste unter dem Inhalt. */
    public JComponent toggle() {
        return toggle;
    }

    /**
     * Die Leiste der gewählten Sicht, neben dem Umschalter: Rückgängig, Löschen und Ausgabeformate in der Leseansicht,
     * Abschrift und Steuerung in der Podcast-Ansicht.
     */
    public JComponent footBar() {
        return foot;
    }

    /** Die gewählte Sicht. */
    public String view() {
        return toggle.selected();
    }

    /** Wählt eine Sicht ({@link #READING}, {@link #PODCAST}, {@link #ATTACHMENTS} oder {@link #INFO}). */
    public void view(String name) {
        if (!name.equals(toggle.selected())) {
            toggle.select(name);
            return;
        }
        cards.show(body, name);
        page.footBar().setVisible(READING.equals(name));
        if (podcast != null) {
            podcast.foot().setVisible(PODCAST.equals(name));
        }
        podcastShown();
    }

    /** Zeigt das Artefakt; {@code null}, wenn es das Artefakt nicht (mehr) gibt (dann steht ein Hinweis da). */
    public ChatArtifact show(String projectId, String artifactId) {
        // Ein anderes Artefakt beendet den Podcast sofort; dasselbe noch einmal lässt ihn weiterlaufen.
        if (podcast != null && !page.shows(projectId, artifactId)) {
            podcast.leave();
        }
        ChatArtifact shown = page.show(projectId, artifactId);
        if (podcast != null) {
            boolean speakable = ArtifactPodcast.speakable(shown);
            toggle.button(PODCAST).setVisible(speakable);
            toggle.revalidate();
            if (!speakable && PODCAST.equals(toggle.selected())) {
                toggle.select(READING);
            }
        }
        podcastShown();
        return shown;
    }

    /** Leert die Karten; die Ansicht meldet sich beim Speicher ab (ein Reiter im Hintergrund hält keine Ansicht). */
    public void clear() {
        if (podcast != null) {
            podcast.leave();
        }
        page.clear();
    }

    /** Baut die Podcast-Ansicht für das gezeigte Artefakt, solange sie gewählt ist. */
    private void podcastShown() {
        if (podcast != null && PODCAST.equals(toggle.selected()) && page.artifact() != null) {
            podcast.show(page.projectId(), page.artifact());
        }
    }

    /** Ob gerade genau dieses Artefakt gezeigt wird. */
    public boolean shows(String projectId, String artifactId) {
        return page.shows(projectId, artifactId);
    }

    /** Öffnet ein anderes Artefakt desselben Projekts (Klick auf einen Anhang): Projekt, Kennung. */
    public void onOpen(BiConsumer<String, String> listener) {
        page.onOpen(listener);
    }

    /** Für Tests: die Rückfrage vor dem Löschen beantworten. */
    void confirm(java.util.function.BiPredicate<String, String> answer) {
        page.confirm = answer;
    }

    /** Für Tests: die Seite dahinter. */
    ArtifactPage page() {
        return page;
    }

    /** Für Tests: die Podcast-Ansicht; {@code null} ohne. */
    ArtifactPodcast podcast() {
        return podcast;
    }
}
