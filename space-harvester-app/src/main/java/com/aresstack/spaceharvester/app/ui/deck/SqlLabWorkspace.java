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
import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlDrafts;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSession;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabSessions;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabState;
import com.aresstack.spaceharvester.deck.sqllab.SqlRunReport;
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
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import javax.swing.ButtonGroup;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Arbeitsbereich „SQL Lab“ des Command Deck: oben die Verbindungen zu Superset als Reiter ({@link ClosableTab}, das
 * Kreuz trennt und schließt) und „Neue Verbindung“, darunter das Formular oder die Ansicht der gewählten Verbindung
 * ({@link SqlLabView}: Objektbrowser, SQL-Editor, Ergebnis). Wie alle Bereiche: verbunden wird erst beim ersten
 * Zeigen, mit der gemerkten Adresse ohne Formular; das Formular kommt ohne gemerkte Adresse oder wenn es scheitert.
 *
 * <p>Der Bereich spricht nur über die Ports des Fachmodells ({@code deck.sqllab}); Superset, seine REST-API und das
 * Anmeldeverfahren kennt er nicht.
 */
public final class SqlLabWorkspace extends JPanel implements DeckBars.FootTools, DeckBars.HeadTabs {

    private static final String FORM = "form";

    /** Wo die gemerkte Adresse des Servers steht (für die Kachel auf der Startseite). */
    public static final String SERVER_KEY = SqlLabConnectForm.SERVER_KEY;

    private final StatusLabel statusInfo = new StatusLabel();
    private final SqlLabSessions sessions;
    private final JPanel pills = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
    private final ButtonGroup pillGroup = new ButtonGroup();
    private final Map<SqlLabSession, ComposerToggleButton> pillOf = new LinkedHashMap<>();
    private final Map<SqlLabSession, SqlLabView> viewOf = new LinkedHashMap<>();
    private final ComposerToggleButton newPill;
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final CardLayout toolCards = new CardLayout();
    private final JPanel footTools = new JPanel(toolCards);
    private final SqlLabConnectForm form;
    /** Sitzungen, die noch nie verbunden waren: Scheitern sie, verschwinden sie und das Formular zeigt den Grund. */
    private final Set<SqlLabSession> fresh = new HashSet<>();
    private boolean autoTried;
    /** Auch vom Chat gelesen (ob noch dieselbe Verbindung gewählt ist), deshalb volatile. */
    private volatile SqlLabSession selected;

    /**
     * @param loginFields zusätzliche Zeilen des Formulars je Anmeldeverfahren
     */
    public SqlLabWorkspace(SqlLabSessions sessions, Supplier<List<SqlLabLoginField>> loginFields) {
        super(new BorderLayout());
        this.sessions = sessions;
        setBackground(Comic.SURFACE);
        form = new SqlLabConnectForm(sessions::logins, loginFields, sessions::open);
        pills.setOpaque(false);
        newPill = new ComposerToggleButton(ComposerIcons.plus(12), "Neue Verbindung", "Mit SQL Lab verbinden");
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

    /** Ob SQL Lab den Proxy der App nimmt (Erweitert im Formular; Vorgabe ja). */
    public static boolean proxyWanted() {
        return SqlLabConnectForm.proxyWanted();
    }

    /** Die Karte dieses Bereichs in der Statuszeile der App. */
    public JComponent statusInfo() {
        return statusInfo;
    }

    @Override
    public JComponent footTools() {
        return footTools;
    }

    /** Wie viele Verbindungen offen sind (Kachel auf der Startseite). */
    public long connectedCount() {
        return sessions.all().stream().filter(s -> s.state() == SqlLabState.CONNECTED).count();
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
        if (!SqlLabConnectForm.isConfigured()) {
            select(null);
            return;
        }
        form.connectDirectly(reason -> select(null));
    }

    private void added(SqlLabSession session) {
        if (pillOf.containsKey(session)) {
            return;
        }
        if (session.state() != SqlLabState.CONNECTED) {
            fresh.add(session);
        }
        ComposerToggleButton pill = new ClosableTab(dot(session.state()), session.profile().label(),
                session.state().label(), "Trennen und schließen (auch Mittelklick auf den Reiter)",
                () -> close(session));
        pill.addActionListener(e -> select(session));
        pillGroup.add(pill);
        pills.add(pill, DeckBars.connectionIndex(pills));
        pillOf.put(session, pill);
        SqlLabView view = new SqlLabView(session);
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

    private void changed(SqlLabSession session) {
        ComposerToggleButton pill = pillOf.get(session);
        if (pill == null) {
            return;
        }
        pill.setIcon(dot(session.state()));
        pill.setToolTipText(session.failure().map(reason -> session.state().label() + ": " + reason)
                .orElse(session.state().label()));
        if (session.state() == SqlLabState.CONNECTED) {
            fresh.remove(session);
        } else if (session.state() == SqlLabState.FAILED && fresh.remove(session)) {
            // Nie verbunden gewesen: keine tote Sitzung, sondern das Formular mit dem Grund (Adresse ändern).
            String reason = session.failure().orElse("Verbinden gescheitert");
            close(session);
            select(null);
            form.failed(reason);
        }
    }

    /** Zeigt die Sitzung oder mit {@code null} das Formular. */
    void select(SqlLabSession session) {
        selected = session;
        ComposerToggleButton pill = session == null ? newPill : pillOf.get(session);
        if (pill != null) {
            pill.setSelected(true);
        }
        cards.show(center, session == null ? FORM : session.id());
        toolCards.show(footTools, session == null ? FORM : session.id());
        SqlLabView view = session == null ? null : viewOf.get(session);
        statusInfo.show(view == null ? StatusNote.plain(" ") : view.status());
        if (session == null) {
            SwingUtilities.invokeLater(form::focusFirst);
        }
    }

    /** Das Kreuz am Reiter: trennen, schließen und aus der Liste nehmen. */
    void close(SqlLabSession session) {
        sessions.close(session);
        ComposerToggleButton pill = pillOf.remove(session);
        if (pill != null) {
            pillGroup.remove(pill);
            pills.remove(pill);
            pills.revalidate();
            pills.repaint();
        }
        SqlLabView view = viewOf.remove(session);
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
        viewOf.values().forEach(SqlLabView::dispose);
        sessions.closeAll();
    }

    // ---- Für den Chat: nur lesen und Entwürfe, nie ausführen ---------------------------------------------------------

    /** Der Katalog der gewählten Verbindung (Metadaten lesen); leer ohne verbundene Sitzung. */
    public Optional<SqlCatalog> shownCatalog() {
        return selected == null ? Optional.empty() : selected.catalog();
    }

    /** Die Entwürfe der gewählten Verbindung; leer, solange das Formular gezeigt wird. */
    public Optional<SqlDrafts> shownDrafts() {
        SqlLabView view = selected == null ? null : viewOf.get(selected);
        return view == null ? Optional.empty() : Optional.of(view.drafts());
    }

    /**
     * Liest, was aus der letzten Abfrage geworden ist, die der Nutzer in der jetzt gewählten Verbindung ausgeführt
     * hat; bleibt an dieser Verbindung, auch wenn danach eine andere gewählt wird.
     */
    public Supplier<Optional<SqlRunReport>> shownLastRun() {
        SqlLabSession session = selected;
        return session == null ? Optional::empty : session::lastRun;
    }

    /** Kennung der gewählten Verbindung, {@code null} beim Formular: Der Chat erkennt daran einen Wechsel. */
    public String shownId() {
        return selected == null ? null : selected.id();
    }

    /** Kurzname der gewählten Verbindung, sonst leer. */
    public String shownLabel() {
        return selected == null ? "" : selected.profile().label();
    }

    SqlLabSession selected() {
        return selected;
    }

    SqlLabView view(SqlLabSession session) {
        return viewOf.get(session);
    }

    SqlLabConnectForm form() {
        return form;
    }

    int sessionCount() {
        return pillOf.size();
    }

    /** Zustandspunkt wie in den anderen Bereichen. */
    static Icon dot(SqlLabState state) {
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
