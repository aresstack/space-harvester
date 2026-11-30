package com.aresstack.spaceharvester.app.ui.controls;

import org.junit.jupiter.api.Test;

import javax.swing.JScrollBar;
import javax.swing.SwingUtilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Mitrollen nur ganz unten (Angelo 26.11.2026): hochrollen hält es an, ganz nach unten rollen setzt es fort. */
class BottomFollowTest {

    private static final int VIEW = 100;

    @Test
    void growingContentIsFollowedWhileTheViewStandsAtTheEnd() throws Exception {
        JScrollBar bar = bar();
        BottomFollow bottom = BottomFollow.install(bar);
        grow(bar, 300);
        follow(bottom);
        assertEquals(300 - VIEW, bar.getValue());
        grow(bar, 500);
        follow(bottom);
        assertEquals(500 - VIEW, bar.getValue());
        assertTrue(bottom.following());
    }

    @Test
    void scrollingUpStopsFollowingWhileTheAnswerKeepsGrowing() throws Exception {
        JScrollBar bar = bar();
        BottomFollow bottom = BottomFollow.install(bar);
        grow(bar, 300);
        follow(bottom);
        // Der Nutzer rollt hoch (Mausrad, Leiste oder Tastatur – alle setzen den Wert der Leiste).
        SwingUtilities.invokeAndWait(() -> bar.setValue(120));
        assertFalse(bottom.following());
        for (int height = 400; height <= 900; height += 100) {
            grow(bar, height);
            follow(bottom);
            assertEquals(120, bar.getValue(), "der Verlauf bleibt stehen, wo der Nutzer liest");
        }
        // Schon eine Zeile hoch reicht: nur ganz unten wird mitgerollt.
        SwingUtilities.invokeAndWait(() -> bar.setValue(900 - VIEW));
        SwingUtilities.invokeAndWait(() -> bar.setValue(900 - VIEW - bar.getUnitIncrement(-1)));
        assertFalse(bottom.following());
    }

    @Test
    void scrollingBackToTheEndResumesFollowing() throws Exception {
        JScrollBar bar = bar();
        BottomFollow bottom = BottomFollow.install(bar);
        grow(bar, 300);
        follow(bottom);
        SwingUtilities.invokeAndWait(() -> bar.setValue(0));
        grow(bar, 400);
        follow(bottom);
        assertEquals(0, bar.getValue());
        SwingUtilities.invokeAndWait(() -> bar.setValue(bar.getMaximum()));
        assertTrue(bottom.following());
        grow(bar, 600);
        follow(bottom);
        assertEquals(600 - VIEW, bar.getValue());
    }

    @Test
    void shrinkingContentKeepsFollowing() throws Exception {
        JScrollBar bar = bar();
        BottomFollow bottom = BottomFollow.install(bar);
        grow(bar, 600);
        follow(bottom);
        // Die Markdown-Ansicht rendert neu und wird kürzer: das Modell setzt den Wert zurück, das ist kein Hochrollen.
        grow(bar, 400);
        assertTrue(bottom.following());
        grow(bar, 700);
        follow(bottom);
        assertEquals(700 - VIEW, bar.getValue());
    }

    @Test
    void jumpResumesFollowingAfterTheUserScrolledUp() throws Exception {
        JScrollBar bar = bar();
        BottomFollow bottom = BottomFollow.install(bar);
        grow(bar, 300);
        follow(bottom);
        SwingUtilities.invokeAndWait(() -> bar.setValue(10));
        grow(bar, 500);
        bottom.jump();
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(500 - VIEW, bar.getValue());
        assertTrue(bottom.following());
    }

    @Test
    void theMouseWheelUpInARealScrollPaneStopsFollowingAndScrollingDownResumesIt() throws Exception {
        javax.swing.JPanel content = new javax.swing.JPanel();
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(content,
                javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        BottomFollow[] bottom = new BottomFollow[1];
        SwingUtilities.invokeAndWait(() -> {
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            bottom[0] = BottomFollow.install(scroll.getVerticalScrollBar());
            scroll.setSize(300, 200);
        });
        stream(scroll, content, bottom[0], 600);
        JScrollBar bar = scroll.getVerticalScrollBar();
        int end = bar.getMaximum() - bar.getVisibleAmount();
        assertEquals(end, bar.getValue());
        SwingUtilities.invokeAndWait(() -> scroll.dispatchEvent(wheel(scroll, -1)));
        int reading = bar.getValue();
        assertTrue(reading < end);
        assertFalse(bottom[0].following());
        stream(scroll, content, bottom[0], 900);
        assertEquals(reading, bar.getValue(), "die Antwort schreibt weiter, der Verlauf bleibt stehen");
        for (int notch = 0; notch < 100 && bar.getValue() < bar.getMaximum() - bar.getVisibleAmount(); notch++) {
            SwingUtilities.invokeAndWait(() -> scroll.dispatchEvent(wheel(scroll, 1)));
        }
        assertTrue(bottom[0].following());
        stream(scroll, content, bottom[0], 1200);
        assertEquals(bar.getMaximum() - bar.getVisibleAmount(), bar.getValue());
    }

    /**
     * Angelo 30.11.2026: „bei jeder Tool-Usage scrollt er jedes Mal wieder runter“. Neuer Text in einer Werkzeug- oder
     * Gedankenblase setzt in Swing die Schreibmarke ans Textende, und {@code DefaultCaret} rollt das Sichtfenster per
     * {@code scrollRectToVisible} dorthin. Im gehaltenen Verlauf bleibt der Nutzer, wo er liest.
     */
    @Test
    void aToolBubbleUpdatingBelowDoesNotPullTheReaderDown() throws Exception {
        Transcript chat = transcript(true);
        try {
            SwingUtilities.invokeAndWait(() -> chat.scroll.dispatchEvent(wheel(chat.scroll, -5)));
            int reading = chat.bar().getValue();
            assertTrue(reading < chat.end());
            assertFalse(chat.bottom.following());
            StringBuilder body = new StringBuilder("Schritt 1");
            for (int step = 2; step <= 8; step++) {
                body.append("\nSchritt ").append(step);
                String text = body.toString();
                // wie im Chat: Werkzeugfortschritt und Gedankentext kommen per invokeLater, nicht aus einer Eingabe
                SwingUtilities.invokeAndWait(() -> {
                    chat.tool.updateActivity("Werkzeug", text);
                    chat.tool.appendBodyText(" …");
                    chat.status.setText(text);
                    chat.status.setCaretPosition(chat.status.getDocument().getLength());
                    chat.layOut();
                });
                follow(chat.bottom);
                assertEquals(reading, chat.bar().getValue(), "Schritt " + step + ": der Verlauf bleibt stehen");
                assertFalse(chat.bottom.following());
            }
            // Wieder ganz unten: der Chat folgt erneut.
            for (int notch = 0; notch < 200 && chat.bar().getValue() < chat.end(); notch++) {
                SwingUtilities.invokeAndWait(() -> chat.scroll.dispatchEvent(wheel(chat.scroll, 1)));
            }
            assertTrue(chat.bottom.following());
            SwingUtilities.invokeAndWait(() -> {
                chat.filler.setPreferredSize(new java.awt.Dimension(560, 4000));
                chat.layOut();
            });
            follow(chat.bottom);
            assertEquals(chat.end(), chat.bar().getValue());
        } finally {
            SwingUtilities.invokeAndWait(chat.tool::stopAnimation);
        }
    }

    /** Ohne Halt zieht dieselbe Blase den Leser nach unten: so sah der Fehler aus. */
    @Test
    void withoutTheGuardTheToolBubblePullsTheReaderDown() throws Exception {
        Transcript chat = transcript(false);
        try {
            SwingUtilities.invokeAndWait(() -> chat.scroll.getViewport().setViewPosition(new java.awt.Point(0, 0)));
            SwingUtilities.invokeAndWait(() -> {
                chat.status.setText("Werkzeug läuft\nnoch eine Zeile");
                chat.layOut();
            });
            SwingUtilities.invokeAndWait(() -> { }); // DefaultCaret rollt erst im nächsten Durchlauf
            assertTrue(chat.bar().getValue() > 0, "die Schreibmarke rollt den ungeschützten Verlauf");
        } finally {
            SwingUtilities.invokeAndWait(chat.tool::stopAnimation);
        }
    }

    /** Gewollte Sprünge (Vorlesemarke, Suche) bewegen auch den gehaltenen Verlauf. */
    @Test
    void deliberateJumpsStillMoveTheTranscript() throws Exception {
        Transcript chat = transcript(true);
        try {
            SwingUtilities.invokeAndWait(() -> chat.scroll.getViewport().setViewPosition(new java.awt.Point(0, 0)));
            SwingUtilities.invokeAndWait(() -> chat.status.scrollRectToVisible(
                    new java.awt.Rectangle(0, 0, 1, chat.status.getHeight())));
            assertEquals(0, chat.bar().getValue(), "ohne Absicht bleibt der Verlauf stehen");
            SwingUtilities.invokeAndWait(() -> BottomFollow.deliberately(() -> chat.status.scrollRectToVisible(
                    new java.awt.Rectangle(0, 0, 1, chat.status.getHeight()))));
            assertTrue(chat.bar().getValue() > 0);
        } finally {
            SwingUtilities.invokeAndWait(chat.tool::stopAnimation);
        }
    }

    /**
     * Bewegt der Nutzer selbst die Schreibmarke in einer Blase (Strg+Ende, Markieren), rollt der Verlauf mit, obwohl
     * {@code DefaultCaret} erst im nächsten Durchlauf des EDT rollt (Codex-Befund zu #1905).
     */
    @Test
    void theUsersOwnCaretMovesStillScrollTheTranscript() throws Exception {
        Transcript chat = transcript(true);
        try {
            SwingUtilities.invokeAndWait(() -> {
                chat.status.setText("Zeile\n".repeat(40));
                chat.status.setCaretPosition(0);
                chat.layOut();
                chat.scroll.getViewport().setViewPosition(new java.awt.Point(0, 0));
                chat.status.addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override
                    public void mouseClicked(java.awt.event.MouseEvent event) {
                        chat.status.setCaretPosition(chat.status.getDocument().getLength());
                    }
                });
            });
            java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new java.awt.event.MouseEvent(
                    chat.status, java.awt.event.MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, 1, 1, 1,
                    false, java.awt.event.MouseEvent.BUTTON1));
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue(chat.bar().getValue() > 0, "die Schreibmarke des Nutzers rollt den Verlauf");
            // Danach gilt die Merkmarke nicht mehr: Text, der per invokeLater kommt, rollt wieder nicht.
            SwingUtilities.invokeAndWait(() -> chat.scroll.getViewport().setViewPosition(new java.awt.Point(0, 0)));
            SwingUtilities.invokeAndWait(() -> chat.status.setText("Zeile\n".repeat(41)));
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(0, chat.bar().getValue(), "Streaming rollt nicht");
        } finally {
            SwingUtilities.invokeAndWait(chat.tool::stopAnimation);
        }
    }

    /** Ein Verlauf wie im Chat: früherer Text oben, darunter Werkzeugblase und Statuszeile mit Standard-Schreibmarke. */
    private static Transcript transcript(boolean guarded) throws Exception {
        Transcript[] made = new Transcript[1];
        SwingUtilities.invokeAndWait(() -> {
            javax.swing.JPanel content = new javax.swing.JPanel();
            content.setLayout(new javax.swing.BoxLayout(content, javax.swing.BoxLayout.Y_AXIS));
            javax.swing.JPanel filler = new javax.swing.JPanel();
            filler.setPreferredSize(new java.awt.Dimension(560, 2000));
            content.add(filler);
            var tool = new com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel(
                    com.aresstack.enterpriseai.ui.comic.bubble.BubbleSide.LEFT,
                    com.aresstack.enterpriseai.ui.comic.bubble.BubblePalette.windowsPhoneInspired(), "Werkzeug",
                    "Sucht …");
            content.add(new com.aresstack.enterpriseai.ui.comic.bubble.BubbleMessageRow(tool,
                    com.aresstack.enterpriseai.ui.comic.bubble.BubbleSide.LEFT));
            javax.swing.JTextArea status = new javax.swing.JTextArea("Werkzeug läuft");
            status.setEditable(false);
            content.add(status);
            javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(content,
                    javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS,
                    javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.getVerticalScrollBar().setUnitIncrement(16);
            BottomFollow bottom = guarded ? BottomFollow.install(scroll)
                    : BottomFollow.install(scroll.getVerticalScrollBar());
            scroll.setSize(600, 300);
            made[0] = new Transcript(scroll, filler, tool, status, bottom);
            made[0].layOut();
            scroll.getVerticalScrollBar().setValue(made[0].end());
        });
        return made[0];
    }

    private record Transcript(javax.swing.JScrollPane scroll, javax.swing.JPanel filler,
                              com.aresstack.enterpriseai.ui.comic.bubble.AgentActivityBubblePanel tool,
                              javax.swing.JTextArea status, BottomFollow bottom) {

        JScrollBar bar() {
            return scroll.getVerticalScrollBar();
        }

        int end() {
            return bar().getMaximum() - bar().getVisibleAmount();
        }

        void layOut() {
            layOut(scroll);
        }

        private static void layOut(java.awt.Component component) {
            component.doLayout();
            if (component instanceof java.awt.Container container) {
                for (java.awt.Component child : container.getComponents()) {
                    layOut(child);
                }
            }
        }
    }

    /** Die Antwort wächst auf {@code height}; wie im Chat rollt danach {@link BottomFollow#follow()}. */
    private static void stream(javax.swing.JScrollPane scroll, javax.swing.JPanel content, BottomFollow bottom,
                               int height) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            content.setPreferredSize(new java.awt.Dimension(280, height));
            content.revalidate();
            scroll.doLayout();
            scroll.getViewport().doLayout();
        });
        follow(bottom);
    }

    private static java.awt.event.MouseWheelEvent wheel(javax.swing.JScrollPane target, int clicks) {
        return new java.awt.event.MouseWheelEvent(target, java.awt.event.MouseWheelEvent.MOUSE_WHEEL,
                System.currentTimeMillis(), 0, 10, 10, 10, 10, 0, false,
                java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, clicks, clicks);
    }

    private static JScrollBar bar() {
        JScrollBar bar = new JScrollBar(JScrollBar.VERTICAL);
        bar.setValues(0, VIEW, 0, VIEW);
        return bar;
    }

    /** Der Inhalt wächst (oder schrumpft) auf {@code height}; der Wert bleibt, soweit das Modell ihn lässt. */
    private static void grow(JScrollBar bar, int height) throws Exception {
        SwingUtilities.invokeAndWait(() -> bar.setValues(Math.min(bar.getValue(), height - VIEW), VIEW, 0, height));
    }

    private static void follow(BottomFollow bottom) throws Exception {
        bottom.follow();
        SwingUtilities.invokeAndWait(() -> { });
    }
}
