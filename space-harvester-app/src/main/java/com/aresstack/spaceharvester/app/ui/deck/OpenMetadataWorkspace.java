package com.aresstack.spaceharvester.app.ui.deck;

import com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton;
import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.View;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.StatusLabel;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.deck.metadata.MetadataSession;
import com.aresstack.spaceharvester.deck.metadata.MetadataSessions;
import com.aresstack.spaceharvester.deck.metadata.MetadataState;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridBagLayout;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Arbeitsbereich „OpenMetadata“ des Command Deck (ADR 0052): oben die Verbindungen als Reiter ({@link ClosableTab},
 * das Kreuz trennt und schließt) und „Neue Verbindung“, darunter das Formular oder die Ansicht der gewählten
 * Verbindung ({@link OpenMetadataView}: Objektbrowser und Beschreibung). Wie SQL Lab: verbunden wird erst beim ersten
 * Zeigen, mit der gemerkten Adresse ohne Formular; das Formular kommt ohne gemerkte Adresse oder wenn es scheitert.
 *
 * <p>Der Bereich spricht nur über die Ports des Fachmodells ({@code deck.metadata}); das SDK von OpenMetadata kennt
 * er nicht. Er liest nur.
 */
public final class OpenMetadataWorkspace extends JPanel implements DeckBars.FootTools, DeckBars.HeadTabs {

    private static final String FORM = "form";

    /** Wo die gemerkte Adresse des Servers steht (für die Kachel auf der Startseite). */
    public static final String SERVER_KEY = OpenMetadataConnectForm.SERVER_KEY;

    private final StatusLabel statusInfo = new StatusLabel();
    private final MetadataSessions sessions;
    private final JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final ButtonGroup pillGroup = new ButtonGroup();
    private final Map<MetadataSession, ComposerToggleButton> pillOf = new LinkedHashMap<>();
    private final Map<MetadataSession, OpenMetadataView> viewOf = new LinkedHashMap<>();
    private final ComposerToggleButton newPill;
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final CardLayout toolCards = new CardLayout();
    private final JPanel footTools = new JPanel(toolCards);
    private final OpenMetadataConnectForm form;
    /** Sitzungen, die noch nie verbunden waren: Scheitern sie, verschwinden sie und das Formular zeigt den Grund. */
    private final Set<MetadataSession> fresh = new HashSet<>();
    private boolean autoTried;
    private MetadataSession selected;

    public OpenMetadataWorkspace(MetadataSessions sessions) {
        super(new BorderLayout());
        this.sessions = sessions;
        setBackground(Comic.SURFACE);
        form = new OpenMetadataConnectForm(sessions::logins, sessions::open);
        pills.setOpaque(false);
        newPill = new ComposerToggleButton(ComposerIcons.plus(12), "Neue Verbindung", "Mit OpenMetadata verbinden");
        newPill.setAccent(ResearchUiPalette.SECONDARY_SURFACE);
        newPill.addActionListener(e -> select(null));
        pillGroup.add(newPill);
        pills.add(newPill);
        JPanel formHolder = new JPanel(new GridBagLayout());
        formHolder.setOpaque(false);
        formHolder.add(form);
        center.setOpaque(false);
        center.add(formHolder, FORM);
        footTools.setOpaque(false);
        footTools.putClientProperty(View.TOOLS_FILL, Boolean.TRUE);
        JPanel none = new JPanel();
        none.setOpaque(false);
        footTools.add(none, FORM);
        add(DeckBars.head(pills, null), BorderLayout.NORTH);
        add(center, BorderLayout.CENTER);
        sessions.onOpened(session -> SwingUtilities.invokeLater(() -> added(session)));
        sessions.all().forEach(this::added);
        select(null);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()
                    && !autoTried) {
                autoTried = true;
                if (pillOf.isEmpty()) {
                    connect();
                }
            }
        });
    }

    /** Ob OpenMetadata den Proxy der App nimmt (Erweitert im Formular; Vorgabe ja). */
    public static boolean proxyWanted() {
        return OpenMetadataConnectForm.proxyWanted();
    }

    /** Die Karte dieses Bereichs in der Statuszeile der App. */
    public JComponent statusInfo() {
        return statusInfo;
    }

    @Override
    public JComponent footTools() {
        return footTools;
    }

    /** Wie viele Verbindungen offen sind. */
    public long connectedCount() {
        return sessions.all().stream().filter(s -> s.state() == MetadataState.CONNECTED).count();
    }

    /** Zeilen der Kachel auf der Startseite: Stand der Verbindungen und der gemerkte Server; nie Zugangsdaten. */
    List<String> homeLines() {
        List<String> lines = new ArrayList<>();
        lines.add(CommandDeck.connections(connectedCount()));
        String server = AppState.shared().get(SERVER_KEY);
        if (server != null && !server.isBlank()) {
            lines.add("Server: " + server.strip());
        }
        return lines;
    }

    /** Das erste Zeigen: mit gemerkter Adresse sofort verbinden, sonst das Formular. */
    void connect() {
        if (!OpenMetadataConnectForm.isConfigured()) {
            select(null);
            return;
        }
        form.connectDirectly(reason -> select(null));
    }

    private void added(MetadataSession session) {
        if (pillOf.containsKey(session)) {
            return;
        }
        if (session.state() != MetadataState.CONNECTED) {
            fresh.add(session);
        }
        ComposerToggleButton pill = new ClosableTab(dot(session.state()), session.profile().label(),
                session.state().label(), "Trennen und schließen (auch Mittelklick auf den Reiter)",
                () -> close(session));
        pill.addActionListener(e -> select(session));
        pillGroup.add(pill);
        pills.add(pill, DeckBars.connectionIndex(pills));
        pillOf.put(session, pill);
        OpenMetadataView view = new OpenMetadataView(session);
        view.onStatus(note -> {
            if (selected == session) {
                statusInfo.show(note);
            }
        });
        viewOf.put(session, view);
        center.add(view, session.id());
        footTools.add(view.footTools(), session.id());
        session.observe(changed -> SwingUtilities.invokeLater(() -> changed(changed)));
        select(session);
        pills.revalidate();
        pills.repaint();
        changed(session);
    }

    private void changed(MetadataSession session) {
        ComposerToggleButton pill = pillOf.get(session);
        if (pill == null) {
            return;
        }
        pill.setIcon(dot(session.state()));
        pill.setToolTipText(session.failure().map(reason -> session.state().label() + ": " + reason)
                .orElse(session.state().label()));
        if (session.state() == MetadataState.CONNECTED) {
            fresh.remove(session);
        } else if (session.state() == MetadataState.FAILED && fresh.remove(session)) {
            // Nie verbunden gewesen: keine tote Sitzung, sondern das Formular mit dem Grund (Adresse ändern).
            String reason = session.failure().orElse("Verbinden gescheitert");
            close(session);
            select(null);
            form.failed(reason);
        }
    }

    /** Zeigt die Sitzung oder mit {@code null} das Formular. */
    void select(MetadataSession session) {
        selected = session;
        ComposerToggleButton pill = session == null ? newPill : pillOf.get(session);
        if (pill != null) {
            pill.setSelected(true);
        }
        cards.show(center, session == null ? FORM : session.id());
        toolCards.show(footTools, session == null ? FORM : session.id());
        OpenMetadataView view = session == null ? null : viewOf.get(session);
        statusInfo.show(view == null ? StatusNote.plain(" ") : view.status());
        if (session == null) {
            SwingUtilities.invokeLater(form::focusFirst);
        }
    }

    /** Das Kreuz am Reiter: trennen, schließen und aus der Liste nehmen. */
    void close(MetadataSession session) {
        sessions.close(session);
        ComposerToggleButton pill = pillOf.remove(session);
        if (pill != null) {
            pillGroup.remove(pill);
            pills.remove(pill);
            pills.revalidate();
            pills.repaint();
        }
        OpenMetadataView view = viewOf.remove(session);
        if (view != null) {
            view.dispose();
            center.remove(view);
            footTools.remove(view.footTools());
        }
        fresh.remove(session);
        select(pillOf.isEmpty() ? null : pillOf.keySet().iterator().next());
    }

    /** Alle trennen (Programmende). */
    public void shutdown() {
        viewOf.values().forEach(OpenMetadataView::dispose);
        sessions.closeAll();
    }

    MetadataSession selected() {
        return selected;
    }

    /**
     * Maustaste Zurück: schließt in der gewählten Verbindung einen gerade per „In neuem Reiter öffnen“ geöffneten
     * Reiter.
     */
    void navigateBack() {
        OpenMetadataView view = selected == null ? null : viewOf.get(selected);
        if (view != null) {
            view.back();
        }
    }

    OpenMetadataView view(MetadataSession session) {
        return viewOf.get(session);
    }

    OpenMetadataConnectForm form() {
        return form;
    }

    int sessionCount() {
        return pillOf.size();
    }

    /** Zustandspunkt wie in den anderen Bereichen. */
    static Icon dot(MetadataState state) {
        Color color = switch (state) {
            case CONNECTED -> Comic.GREEN;
            case CONNECTING -> Comic.BLUE;
            case FAILED, LOGIN_REQUIRED -> Comic.RED;
            case DISCONNECTED -> Comic.MUTED;
        };
        return FilesIcons.dot(color);
    }

    /** Die Reiterzeile der Kopfleiste (ADR 0056 §2): hier stehen auch die Artefakt-Reiter. */
    @Override
    public JPanel headTabs() {
        return pills;
    }

    @Override
    public javax.swing.ButtonGroup headTabGroup() {
        return pillGroup;
    }
}
