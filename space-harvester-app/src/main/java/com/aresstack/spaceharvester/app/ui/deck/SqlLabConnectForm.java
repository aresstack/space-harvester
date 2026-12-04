package com.aresstack.spaceharvester.app.ui.deck;

import static com.aresstack.spaceharvester.app.ui.deck.DeckForms.row;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagLayout;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

/**
 * „Neue Verbindung“ zu SQL Lab: nur die Adresse des Superset-Servers. Zugangsdaten gibt es hier nicht; wie
 * angemeldet wird, bestimmt das Anmeldeverfahren des Adapters. Bietet er mehrere an, steht die Auswahl „Anmeldung“
 * im Formular, sonst nicht. Der Proxy steht unter „Erweitert“. Gemerkt werden Adresse, Verfahren und Proxy.
 */
final class SqlLabConnectForm extends JPanel {

    static final String SERVER_KEY = "deck.sqllab.server";
    static final String LOGIN_KEY = "deck.sqllab.login";
    static final String USE_PROXY_KEY = "deck.sqllab.use-proxy";
    static final String ADDRESS_TIP = "<html>Adresse des Superset-Servers, wie im Browser.<br>"
            + "Ohne http:// oder https:// gilt https.</html>";
    private static final String TITLE = "Neue Verbindung zu SQL Lab";

    final PlaceholderField address = new PlaceholderField(30, "Adresse des Superset-Servers");
    final JComboBox<SqlLabLogin> login =
            Comic.combo(value -> value instanceof SqlLabLogin known ? known.label() : "");
    final JCheckBox useProxy = Comic.checkBox("Proxy der App verwenden");
    private final JLabel loginLabel;
    /** Die Zeilen des gewählten Anmeldeverfahrens ({@link SqlLabLoginField}); leer, wenn es keine braucht. */
    private final JPanel loginRows = new JPanel(new GridBagLayout());
    /** Der Grund eines gescheiterten Verbindens, umbrechend: Eine lange Meldung steht vollständig im Formular. */
    private final WrappedText problem = Comic.wrapped(" ", Comic.RED, 12.5f);
    private final JPanel advanced = new JPanel(new GridBagLayout());
    private final JButton disclosure = Comic.disclosure("Erweitert", "Proxy");
    private final Supplier<List<SqlLabLogin>> logins;
    private final Supplier<List<SqlLabLoginField>> fields;
    private final Consumer<SqlLabProfile> connect;
    private Consumer<String> direct;
    private List<SqlLabLoginField> shownFields = List.of();
    private boolean offering;

    /**
     * @param logins  die Anmeldeverfahren, die der Server-Adapter anbietet; das erste ist die Vorgabe
     * @param fields  zusätzliche Zeilen je Anmeldeverfahren
     * @param connect verbindet mit dem Profil (auf dem EDT)
     */
    SqlLabConnectForm(Supplier<List<SqlLabLogin>> logins, Supplier<List<SqlLabLoginField>> fields,
                      Consumer<SqlLabProfile> connect) {
        super(new BorderLayout());
        this.logins = logins;
        this.fields = fields;
        this.connect = connect;
        setOpaque(false);

        JPanel top = new JPanel(new GridBagLayout());
        top.setOpaque(false);
        address.setToolTipText(ADDRESS_TIP);
        row(top, 0, "Server", address);
        row(top, 1, "Anmeldung", login);
        // Die Bezeichnung der Zeile „Anmeldung“: Sie verschwindet mit der Auswahl, solange es nur ein Verfahren gibt.
        loginLabel = (JLabel) top.getComponent(top.getComponentCount() - 2);
        loginRows.setOpaque(false);
        login.addActionListener(e -> {
            if (!offering) {
                showLoginRows();
            }
        });
        advanced.setOpaque(false);
        row(advanced, 0, "", useProxy);
        advanced.setVisible(false);
        disclosure.addActionListener(e -> {
            boolean open = !Comic.disclosed(disclosure);
            Comic.disclose(disclosure, open);
            advanced.setVisible(open);
            revalidate();
        });
        problem.setBorder(BorderFactory.createEmptyBorder(4, 0, 6, 0));
        var submit = Comic.primary("Verbinden", "Mit dem Superset-Server verbinden (Eingabe)");
        submit.addActionListener(e -> submit());
        address.addActionListener(e -> submit());

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[] {top, loginRows, disclosure, advanced, asHighAsItsText(problem),
                Comic.row(submit)}) {
            part.setAlignmentX(LEFT_ALIGNMENT);
            body.add(part);
        }
        add(Comic.plate(TITLE, Comic.YELLOW, body), BorderLayout.CENTER);
        recall();
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) {
                offerLogins();
            }
        });
        getAccessibleContext().setAccessibleName(TITLE);
    }

    /**
     * Die Meldung in einer Zeile, die nie höher wird als ihr Text: Im Stapel des Formulars bekäme der Text sonst
     * einen Teil der freien Höhe, und der Knopf darunter rückte weg.
     */
    private static JPanel asHighAsItsText(WrappedText text) {
        JPanel row = new JPanel(new BorderLayout()) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        row.setOpaque(false);
        row.add(text, BorderLayout.CENTER);
        return row;
    }

    /** Ob ohne Formular verbunden werden darf: Es gibt eine gemerkte Adresse. */
    static boolean isConfigured() {
        return !savedAddress().isEmpty();
    }

    static String savedAddress() {
        String saved = AppState.shared().get(SERVER_KEY);
        return saved == null ? "" : saved.strip();
    }

    /** Ob SQL Lab den Proxy der App nimmt (Vorgabe ja, wie BetaView und E-Akte). */
    static boolean proxyWanted() {
        return AppState.shared().getBoolean(USE_PROXY_KEY, true);
    }

    /** Prüft die Adresse und verbindet. */
    void submit() {
        problem.setText(" ");
        SqlLabProfile profile;
        try {
            profile = SqlLabProfile.fromAddress(address.getText());
        } catch (IllegalArgumentException e) {
            failed(e.getMessage());
            return;
        }
        for (SqlLabLoginField field : shownFields) {
            String refused = field.accept().orElse(null);
            if (refused != null) {
                failed(refused);
                return;
            }
        }
        // Mit nur einem Verfahren gilt die Vorgabe des Servers (leere Kennung), auch wenn sie später eine andere ist.
        SqlLabLogin chosen = login.isVisible() && login.getSelectedItem() instanceof SqlLabLogin picked ? picked : null;
        String loginId = chosen == null ? "" : chosen.id();
        AppState.shared().putAll(Map.of(SERVER_KEY, address.getText().strip(), LOGIN_KEY, loginId));
        AppState.shared().put(USE_PROXY_KEY, useProxy.isSelected());
        direct = null;
        connect.accept(profile.withLogin(loginId));
    }

    /** Verbinden ohne Formular mit der gemerkten Adresse; ist sie keine, meldet {@code failed} den Grund. */
    void connectDirectly(Consumer<String> failed) {
        recall();
        offerLogins();
        direct = failed;
        submit();
    }

    /** Zeigt den Grund; eine direkte Verbindung erfährt ihn, damit das Formular erscheint. */
    void failed(String reason) {
        problem.setText(reason);
        Consumer<String> waiting = direct;
        direct = null;
        if (waiting != null) {
            waiting.accept(reason);
        }
    }

    String problemText() {
        return problem.getText();
    }

    void focusFirst() {
        address.requestFocusInWindow();
    }

    /** Liest die Verfahren neu; die Zeile „Anmeldung“ gibt es nur mit mehr als einem. */
    void offerLogins() {
        List<SqlLabLogin> offered = logins.get();
        String keep = login.getSelectedItem() instanceof SqlLabLogin picked ? picked.id()
                : value(AppState.shared().get(LOGIN_KEY));
        offering = true;
        try {
            login.removeAllItems();
            offered.forEach(login::addItem);
            offered.stream().filter(candidate -> candidate.id().equals(keep)).findFirst()
                    .ifPresent(login::setSelectedItem);
        } finally {
            offering = false;
        }
        boolean choice = offered.size() > 1;
        login.setVisible(choice);
        loginLabel.setVisible(choice);
        showLoginRows();
    }

    /** Zeigt die Zeilen des gewählten Verfahrens; ohne Auswahl (nur ein Verfahren) die der Vorgabe. */
    private void showLoginRows() {
        String chosen = login.getSelectedItem() instanceof SqlLabLogin picked ? picked.id() : "";
        List<SqlLabLoginField> next = fields.get().stream().filter(field -> field.login().equals(chosen)).toList();
        loginRows.removeAll();
        int y = 0;
        for (SqlLabLoginField field : next) {
            row(loginRows, y++, field.label(), field.field());
        }
        shownFields = next;
        next.forEach(SqlLabLoginField::shown);
        revalidate();
        repaint();
    }

    /** Die Zeilen, die das Formular gerade für das gewählte Verfahren zeigt (für Tests). */
    List<SqlLabLoginField> shownFields() {
        return shownFields;
    }

    private void recall() {
        address.setText(savedAddress());
        useProxy.setSelected(proxyWanted());
    }

    private static String value(String stored) {
        return stored == null ? "" : stored;
    }
}
