package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.spaceharvester.app.chat.artifact.ChatArtifact;
import com.aresstack.spaceharvester.app.ui.controls.SegmentedToggle;

import java.awt.CardLayout;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Ein Artefakt außerhalb der Leseansicht (ADR 0056 §3), etwa als Reiter im Command Deck: dieselben Karten wie in der
 * Leseansicht aus {@link ArtifactPage} (Lesen, Anhänge, Info), nicht nachgebaut. Umgeschaltet wird über einen
 * Umschalter in der Leiste unter dem Inhalt, wie die E-Akte „Vorschau | Text | Extraktion | Exporte“ umschaltet; die
 * untere Leiste der Leseansicht (Rückgängig, Löschen, Ausgabeformate) steht daneben, solange „Leseansicht“ gewählt ist.
 * <p>
 * Es gibt je Ort höchstens eine solche Ansicht; sie zeigt immer das Artefakt des vorderen Reiters.
 */
public final class ArtifactPane {

    public static final String READING = "Leseansicht";
    public static final String ATTACHMENTS = "Anhänge";
    public static final String INFO = "Info";

    private final ArtifactPage page;
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private final SegmentedToggle toggle = new SegmentedToggle();

    /**
     * @param chat   der Chat der App: sein Artefaktspeicher; die Info-Karte nennt und öffnet den erzeugenden Chat
     * @param status Statusmeldungen (Export, Rückgängig)
     * @param output der Ausgabeordner für „Exportieren als …“
     */
    public ArtifactPane(ChatPanel chat, Consumer<String> status, Supplier<Path> output) {
        this(chat.artifactStore(), status, output);
        page.chats(chat::chatTitle, chat::openChat);
    }

    /** Ohne Chat: die Info-Karte nennt keinen erzeugenden Chat (Tests). */
    public ArtifactPane(com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore store,
                        Consumer<String> status, Supplier<Path> output) {
        page = new ArtifactPage(store, status, output);
        body.setOpaque(false);
        body.add(page.reading(), READING);
        body.add(page.attachments(), ATTACHMENTS);
        body.add(page.info(), INFO);
        toggle.segment(READING).segment(ATTACHMENTS).segment(INFO);
        toggle.setToolTipText("Sicht auf das Artefakt: lesen und bearbeiten, eingebettete Grafiken oder Angaben");
        toggle.getAccessibleContext().setAccessibleName("Leseansicht, Anhänge oder Info");
        toggle.onSelect(this::view);
        toggle.select(READING);
    }

    /** Die Art in Worten (Statuszeile): Buch, Grafik oder Dokument. */
    public static String kind(ChatArtifact artifact) {
        return ArtifactPage.kind(artifact);
    }

    /** Die Karten des Artefakts, gestapelt; zu sehen ist die gewählte Sicht. */
    public JComponent component() {
        return body;
    }

    /** Der Umschalter „Leseansicht | Anhänge | Info“ für die Leiste unter dem Inhalt. */
    public JComponent toggle() {
        return toggle;
    }

    /** Rückgängig, Löschen und Ausgabeformate; nur sichtbar, solange die Leseansicht gewählt ist. */
    public JComponent footBar() {
        return page.footBar();
    }

    /** Die gewählte Sicht. */
    public String view() {
        return toggle.selected();
    }

    /** Wählt eine Sicht ({@link #READING}, {@link #ATTACHMENTS} oder {@link #INFO}). */
    public void view(String name) {
        if (!name.equals(toggle.selected())) {
            toggle.select(name);
            return;
        }
        cards.show(body, name);
        page.footBar().setVisible(READING.equals(name));
    }

    /** Zeigt das Artefakt; {@code null}, wenn es das Artefakt nicht (mehr) gibt (dann steht ein Hinweis da). */
    public ChatArtifact show(String projectId, String artifactId) {
        return page.show(projectId, artifactId);
    }

    /** Leert die Karten; die Ansicht meldet sich beim Speicher ab (ein Reiter im Hintergrund hält keine Ansicht). */
    public void clear() {
        page.clear();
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
}
