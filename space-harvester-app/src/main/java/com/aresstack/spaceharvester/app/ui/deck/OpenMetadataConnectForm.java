package com.aresstack.spaceharvester.app.ui.deck;

import static com.aresstack.spaceharvester.app.ui.deck.DeckForms.row;

import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.PlaceholderField;
import com.aresstack.spaceharvester.app.ui.controls.WrappedText;
import com.aresstack.spaceharvester.deck.metadata.MetadataLogin;
import com.aresstack.spaceharvester.deck.metadata.MetadataProfile;
import java.awt.BorderLayout;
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
 * „Neue Verbindung“ zu OpenMetadata: nur die Adresse des Servers, wie im Browser. Zugangsdaten gibt es hier nicht;
 * wie angemeldet wird, bestimmt das Anmeldeverfahren des Adapters. Bietet er mehrere an, steht die Auswahl
 * „Anmeldung“ im Formular, sonst nicht. Der Proxy steht unter „Erweitert“. Aufbau wie das Formular von SQL Lab.
 */
final class OpenMetadataConnectForm extends JPanel {

    static final String SERVER_KEY = "deck.openmetadata.server";
    static final String LOGIN_KEY = "deck.openmetadata.login";
    static final String USE_PROXY_KEY = "deck.openmetadata.use-proxy";
    static final String ADDRESS_TIP = "<html>Adresse des OpenMetadata-Servers, wie im Browser (ohne /api).<br>"
            + "Ohne http:// oder https:// gilt https.</html>";
    private static final String TITLE = "Neue Verbindung zu OpenMetadata";

    final PlaceholderField address = new PlaceholderField(30, "Adresse des OpenMetadata-Servers");
    final JComboBox<MetadataLogin> login =
            Comic.combo(value -> value instanceof MetadataLogin known ? known.label() : "");
    final JCheckBox useProxy = Comic.checkBox("Proxy der App verwenden");
    private final JLabel loginLabel;
    /** Bricht am Rand des Formulars um, statt rechts abgeschnitten zu werden. */
    private final WrappedText problem = new WrappedText(" ");
    private final JPanel advanced = new JPanel(new GridBagLayout());
    private final JButton disclosure = Comic.disclosure("Erweitert", "Proxy");
    private final Supplier<List<MetadataLogin>> logins;
    private final Consumer<MetadataProfile> connect;
    private Consumer<String> direct;

    /**
     * @param logins  die Anmeldeverfahren, die der Adapter anbietet; das erste ist die Vorgabe
     * @param connect verbindet mit dem Profil (auf dem EDT)
     */
    OpenMetadataConnectForm(Supplier<List<MetadataLogin>> logins, Consumer<MetadataProfile> connect) {
        super(new BorderLayout());
        this.logins = logins;
        this.connect = connect;
        setOpaque(false);

        JPanel top = new JPanel(new GridBagLayout());
        top.setOpaque(false);
        address.setToolTipText(ADDRESS_TIP);
        row(top, 0, "Server", address);
        row(top, 1, "Anmeldung", login);
        loginLabel = (JLabel) top.getComponent(top.getComponentCount() - 2);
        advanced.setOpaque(false);
        row(advanced, 0, "", useProxy);
        advanced.setVisible(false);
        disclosure.addActionListener(e -> {
            boolean open = !Comic.disclosed(disclosure);
            Comic.disclose(disclosure, open);
            advanced.setVisible(open);
            revalidate();
        });
        problem.setFont(Comic.regular(12.5f));
        problem.setForeground(Comic.RED);
        problem.setBorder(BorderFactory.createEmptyBorder(4, 0, 6, 0));
        var submit = Comic.primary("Verbinden", "Mit dem OpenMetadata-Server verbinden (Eingabe)");
        submit.addActionListener(e -> submit());
        address.addActionListener(e -> submit());

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        for (JComponent part : new JComponent[] {top, disclosure, advanced, problem, Comic.row(submit)}) {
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

    /** Ob ohne Formular verbunden werden darf: Es gibt eine gemerkte Adresse. */
    static boolean isConfigured() {
        return !savedAddress().isEmpty();
    }

    static String savedAddress() {
        String saved = AppState.shared().get(SERVER_KEY);
        return saved == null ? "" : saved.strip();
    }

    /** Ob OpenMetadata den Proxy der App nimmt (Vorgabe ja, wie SQL Lab und die E-Akte). */
    static boolean proxyWanted() {
        return AppState.shared().getBoolean(USE_PROXY_KEY, true);
    }

    /** Prüft die Adresse und verbindet. */
    void submit() {
        problem.setText(" ");
        MetadataProfile profile;
        try {
            profile = MetadataProfile.fromAddress(address.getText());
        } catch (IllegalArgumentException e) {
            failed(e.getMessage());
            return;
        }
        MetadataLogin chosen = login.isVisible() && login.getSelectedItem() instanceof MetadataLogin picked
                ? picked : null;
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
        List<MetadataLogin> offered = logins.get();
        String keep = login.getSelectedItem() instanceof MetadataLogin picked ? picked.id()
                : value(AppState.shared().get(LOGIN_KEY));
        login.removeAllItems();
        offered.forEach(login::addItem);
        offered.stream().filter(candidate -> candidate.id().equals(keep)).findFirst()
                .ifPresent(login::setSelectedItem);
        boolean choice = offered.size() > 1;
        login.setVisible(choice);
        loginLabel.setVisible(choice);
        revalidate();
    }

    private void recall() {
        address.setText(savedAddress());
        useProxy.setSelected(proxyWanted());
    }

    private static String value(String stored) {
        return stored == null ? "" : stored;
    }
}
