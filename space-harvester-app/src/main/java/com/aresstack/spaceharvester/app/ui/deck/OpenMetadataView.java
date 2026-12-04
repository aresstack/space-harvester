package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.metadata.MetadataSession;
import com.aresstack.spaceharvester.deck.metadata.MetadataState;
import java.awt.BorderLayout;
import java.util.function.Consumer;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Eine OpenMetadata-Verbindung: links der Objektbrowser ({@link OpenMetadataObjectBrowser}), rechts das gewählte
 * Objekt mit Beschreibung und Spalten ({@link OpenMetadataDetails}). Stand und Fehler stehen in der Statuszeile der
 * App; solange die Anmeldung fehlt oder das Verbinden gescheitert ist, mit dem Weg zurück als Link.
 */
final class OpenMetadataView extends JPanel {

    static final String LOGIN_AGAIN = "Erneut anmelden";
    static final String CONNECT_AGAIN = "Erneut verbinden";
    private static final int SIDEBAR_WIDTH = 320;

    private final MetadataSession session;
    private final OpenMetadataObjectBrowser browser;
    private final OpenMetadataDetails details = new OpenMetadataDetails();
    private final JPanel footTools = DeckBars.tools();
    private Consumer<StatusNote> status = note -> { };
    private StatusNote current = StatusNote.plain(" ");
    private MetadataState lastState;

    OpenMetadataView(MetadataSession session) {
        super(new BorderLayout());
        this.session = session;
        setOpaque(false);
        browser = new OpenMetadataObjectBrowser(session, this::report);
        browser.onShow(details::show);
        var split = new LeftSidebarPane(browser.component(), DeckBars.withFind(Comic.scroll(details)), SIDEBAR_WIDTH)
                .withDividerToggle();
        add(split, BorderLayout.CENTER);
        session.observe(changed -> SwingUtilities.invokeLater(this::sessionChanged));
        sessionChanged();
    }

    JComponent footTools() {
        return footTools;
    }

    void onStatus(Consumer<StatusNote> observer) {
        status = observer;
    }

    StatusNote status() {
        return current;
    }

    void dispose() {
        browser.dispose();
    }

    OpenMetadataObjectBrowser browser() {
        return browser;
    }

    OpenMetadataDetails details() {
        return details;
    }

    /** Folgt der Sitzung. Auf dem EDT. */
    void sessionChanged() {
        MetadataState state = session.state();
        if (state == lastState && state != MetadataState.CONNECTING) {
            return;
        }
        lastState = state;
        switch (state) {
            case CONNECTING -> report(StatusNote.plain("Verbinde mit " + session.profile().label() + " …"
                    + session.step().map(step -> " · " + step).orElse("")));
            case CONNECTED -> {
                String version = session.serverVersion();
                report(StatusNote.plain(session.profile().label() + " · verbunden"
                        + (version.isEmpty() ? "" : " · OpenMetadata " + version)));
                browser.connected();
            }
            case LOGIN_REQUIRED, FAILED -> report(new StatusNote(session.failure().orElse(state.label()),
                    StatusNote.Tone.ERROR, null, null));
            case DISCONNECTED -> report(StatusNote.plain(state.label()));
        }
    }

    void reconnect() {
        session.reconnect();
    }

    private void report(StatusNote note) {
        current = withWayBack(note);
        status.accept(current);
    }

    /** Wie in SQL Lab: Solange Anmeldung oder Verbindung fehlen, trägt jede Meldung den Weg zurück als Link. */
    private StatusNote withWayBack(StatusNote note) {
        String again = switch (session.state()) {
            case LOGIN_REQUIRED -> LOGIN_AGAIN;
            case FAILED -> CONNECT_AGAIN;
            case CONNECTING, CONNECTED, DISCONNECTED -> null;
        };
        if (again == null || note.action() != null) {
            return note;
        }
        return new StatusNote(note.text() + " · " + again, note.tone(), again, this::reconnect, note.marks(),
                note.icon());
    }
}
