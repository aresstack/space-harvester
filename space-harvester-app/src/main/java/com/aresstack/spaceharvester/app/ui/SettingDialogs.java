package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.controls.DurationField;
import com.aresstack.spaceharvester.app.ui.controls.PasswordReveal;
import com.aresstack.spaceharvester.app.ui.controls.ScrollColumn;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.ui.controls.FileField;
import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.app.settings.ConfigFileEditor;
import com.aresstack.spaceharvester.app.settings.ProxyDraft;
import com.aresstack.spaceharvester.app.settings.SecretVault;
import com.aresstack.spaceharvester.app.settings.SourceDraft;
import com.aresstack.spaceharvester.app.settings.TrustStores;
import com.aresstack.spaceharvester.application.configuration.RefreshStrategy;
import com.aresstack.spaceharvester.application.configuration.SourceSyncOverride;
import com.aresstack.spaceharvester.application.configuration.SyncPreset;
import com.aresstack.spaceharvester.application.configuration.SearchSettings;
import com.aresstack.spaceharvester.application.jobs.RetrySettings;
import com.aresstack.spaceharvester.application.sync.SyncMode;
import com.aresstack.spaceharvester.application.configuration.SyncSettings;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;
import com.aresstack.spaceharvester.source.SourceSettingsConfig.AuthType;
import com.aresstack.spaceharvester.source.SourceSettingsConfig.CertificateStoreType;
import com.aresstack.spaceharvester.source.network.InvalidNetworkConfigurationException;
import com.aresstack.spaceharvester.source.network.ProxyRoutes;
import com.aresstack.spaceharvester.source.network.ProxySettings;
import com.aresstack.spaceharvester.source.network.TrustPolicy;
import com.aresstack.spaceharvester.source.network.TrustSettings;

import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Kleine Dialoge für je eine Einstellung einer Quelle, geöffnet vom Stift an der Einstellung: Anmeldung,
 * Client-Zertifikat, Serverzertifikate prüfen und Proxy. Sie zeigen nur das Wesentliche; gespeichert wird wie im
 * Quellenformular ({@link SourceSaving}, {@link ConfigFileEditor}, Tresor), geprüft mit denselben Regeln
 * ({@link SourceDraft#problems()}, {@link ProxyDraft#problems()}). Das {@link SourceForm} bleibt für neue Quellen und
 * „Bearbeiten …“.
 *
 * <p>Übernehmen startet die Quellen neu. Laufen Aufträge, fragt {@link Dialogs#restartAllowed} vorher nach.
 */
public final class SettingDialogs {

    static final String TRUST_TITLE = "Serverzertifikate prüfen";
    static final String TRUST_NETWORK = "Wie für alle Quellen";
    static final String TRUST_NOTE = "Damit prüft die App, ob sie wirklich mit dem richtigen Server spricht (HTTPS). "
            + "Das ist unabhängig vom Client-Zertifikat, mit dem sich die App beim Server ausweist.";

    private static final String PAT = "Personal Access Token";
    private static final String BASIC = "Benutzer und Passwort";
    private static final String NONE = "Ohne Anmeldung";
    private static final String NO_CERTIFICATE = "Kein Client-Zertifikat";
    private static final String WINDOWS_MY = "Windows-Zertifikatsspeicher";
    private static final String FILE = "Datei (PKCS#12, .p12/.pfx)";

    private SettingDialogs() {
    }

    /** Beschriftung der Einstellung „Serverzertifikate prüfen“ für ein SSL-Bundle der Quelle. */
    static String trustLabel(String bundle, AppSettings settings) {
        return TrustStores.followsNetwork(bundle, settings == null ? Map.of() : settings.trustStores())
                ? TRUST_NETWORK : "Konfiguriertes Bundle „" + bundle + "“";
    }

    // ------------------------------------------------------------------ Anmeldung

    /**
     * Wie im Quellen-Dialog und im Assistenten, in derselben Reihenfolge: woher die Zugangsdaten kommen (KeePass oder
     * Manuell), bei KeePass der Eintrag (Knopf im Feld), dann Anmeldeart, Benutzer und Token bzw. Passwort. Aus KeePass
     * gelesene Werte bleiben nur in der Sitzung; in die Datei kommt nur der Name des Eintrags
     * ({@code space-harvester-app.source-keepass-entries}). Eingetippte Werte gehen verschlüsselt in den Tresor.
     */
    static Shell auth(Component parent, AppContext context, SourceDraft.Editable editing, Consumer<String> saved) {
        SourceDraft current = editing.draft();
        AppSettings settings = context.settings();
        String knownEntry = settings == null ? null : settings.keePassEntry(current.id());
        JComboBox<String> origin = Comic.combo();
        origin.addItem(AiSettingsPanel.KEEPASS);
        origin.addItem(AiSettingsPanel.MANUAL);
        origin.setSelectedItem(knownEntry != null ? AiSettingsPanel.KEEPASS : AiSettingsPanel.MANUAL);
        JComboBox<String> entry = Comic.combo();
        entry.setEditable(true);
        if (knownEntry != null) {
            entry.addItem(knownEntry);
            entry.setSelectedItem(knownEntry);
        }
        ComposerButton load = Comic.button(context.keePass().paired() ? KEEPASS_RELOAD : KEEPASS_PAIR,
                "Einträge aus KeePass lesen; ohne Kopplung zeigt KeePass erst einen Code, den du hier einträgst");
        JPanel entryRow = Comic.fieldWithButton(entry, load);
        JComboBox<String> auth = Comic.combo();
        auth.addItem(PAT);
        auth.addItem(BASIC);
        auth.addItem(NONE);
        auth.setSelectedItem(switch (current.authType()) {
            case PAT -> PAT;
            case BASIC -> BASIC;
            case NONE -> NONE;
        });
        JTextField username = Comic.field(24);
        username.setText(current.username() == null ? "" : current.username());
        JPasswordField secret = new JPasswordField(24);
        Comic.style(secret);
        PasswordReveal.install(secret);
        Rows rows = new Rows();
        rows.add("Zugangsdaten beziehen über", origin, "KeePass liefert Benutzer und Passwort bzw. Token aus einem "
                + "Eintrag; Manuell legt sie im Tresor ab");
        rows.add("KeePass-Eintrag", entryRow, KEEPASS_HINT);
        rows.add("Anmeldung", auth, null);
        rows.add("Benutzer", username, null);
        rows.add("Token", secret, null);
        KeePassRead read = new KeePassRead();
        Supplier<Boolean> keePass = () -> AiSettingsPanel.KEEPASS.equals(origin.getSelectedItem());
        Supplier<String> title = () -> {
            Object typed = entry.getEditor().getItem();
            return typed == null ? "" : typed.toString().strip();
        };
        Supplier<AuthType> type = () -> PAT.equals(auth.getSelectedItem()) ? AuthType.PAT
                : BASIC.equals(auth.getSelectedItem()) ? AuthType.BASIC : AuthType.NONE;
        Supplier<Boolean> keePassLogin = () -> keePass.get() && type.get() != AuthType.NONE;
        Supplier<SourceDraft> draft = () -> {
            AuthType chosen = type.get();
            String variable = chosen == AuthType.NONE ? null : variable(current, chosen);
            return copy(current, chosen, chosen == AuthType.BASIC ? username.getText() : null, variable,
                    current.certificateType(), current.certificatePath(), current.certificatePasswordVariable(),
                    current.certificateAlias(), current.thumbprint(), current.trustBundle());
        };
        // Der Sitzungswert gilt weiter, solange Eintrag und Anmeldung dieselben sind wie in der Datei.
        Supplier<Boolean> sessionMatchesEntry = () -> {
            SourceDraft source = draft.get();
            return title.get().equals(knownEntry) && !SourceSaving.loginChanged(editing, source)
                    && context.secrets().has(source.id(), SourceSaving.login(source));
        };
        Runnable visibility = () -> {
            AuthType chosen = type.get();
            boolean fromKeePass = keePassLogin.get();
            rows.visible(entryRow, keePass.get());
            rows.visible(username, chosen == AuthType.BASIC);
            rows.visible(secret, chosen != AuthType.NONE);
            rows.label(secret, chosen == AuthType.BASIC ? "Passwort" : "Token");
            boolean show = fromKeePass && read.secret != null && read.secret.length > 0;
            if (show && !read.shown) {
                read.shown = true;
                secret.setText(new String(read.secret));
                secret.setEditable(false);
            } else if (!show && read.shown) {
                read.shown = false;
                secret.setText("");
                secret.setEditable(true);
            }
            if (fromKeePass) {
                rows.hint(secret, read.shown ? "Aus KeePass gelesen; bleibt nur im Speicher"
                        : read.secret != null ? "Der Eintrag hat kein Passwort."
                        : sessionMatchesEntry.get() ? "Aus KeePass gelesen, gilt für diese Sitzung"
                        : "Kommt aus dem KeePass-Eintrag");
            } else {
                SourceDraft source = draft.get();
                boolean stored = !SourceSaving.loginChanged(editing, source)
                        && (context.vault().has(source.id(), SourceSaving.login(source))
                        || context.secrets().has(source.id(), SourceSaving.login(source)));
                rows.hint(secret, (stored ? "Schon hinterlegt; leer lassen zum Behalten. " : "")
                        + (context.vault().available() ? "Wird verschlüsselt für dein Windows-Konto gespeichert, "
                        + "nie in der Datei." : "Gilt bis zum Schließen der App, nie in der Datei."));
            }
            rows.revalidate();
        };
        Runnable forget = () -> {
            read.forget();
            visibility.run();
        };
        // Liest Benutzer und Passwort bzw. Token des Eintrags; belegt die Anmeldeart vor, solange sie nicht von Hand
        // gewählt ist (mit Benutzer Benutzer und Passwort, sonst Token).
        Runnable readEntry = () -> {
            String wanted = title.get();
            forget.run();
            if (!keePass.get() || wanted.isEmpty() || !context.keePass().paired()) {
                return;
            }
            Background.run(() -> {
                try (var draftEntry = context.keePass().read(wanted)) {
                    return new Object[] {draftEntry.userName(), draftEntry.copyPassword(),
                            draftEntry.fields() == null ? Map.of() : new java.util.HashMap<>(draftEntry.fields())};
                }
            }, values -> {
                if (!keePass.get() || !wanted.equals(title.get())) {
                    Arrays.fill((char[]) values[1], '\0');
                    return;
                }
                String user = values[0] == null ? "" : ((String) values[0]).strip();
                read.secret = (char[]) values[1];
                @SuppressWarnings("unchecked")
                Map<String, String> fields = (Map<String, String>) values[2];
                read.fields = fields;
                if (!read.authPicked) {
                    read.deriving = true;
                    try {
                        auth.setSelectedItem(user.isEmpty() ? PAT : BASIC);
                    } finally {
                        read.deriving = false;
                    }
                }
                if (!user.isEmpty() && BASIC.equals(auth.getSelectedItem())) {
                    username.setText(user);
                }
                rows.hint(entryRow, read.secret.length == 0 ? "Der Eintrag hat kein Passwort."
                        : BASIC.equals(auth.getSelectedItem()) ? "Benutzer und Passwort kommen aus KeePass"
                        : "Das Token kommt aus KeePass");
                visibility.run();
            }, error -> rows.hint(entryRow, AiSettingsPanel.keePassReason(error)));
        };
        Runnable loadEntries = () -> {
            load.setEnabled(false);
            rows.hint(entryRow, "Verbinde mit KeePass …");
            String keep = title.get();
            Background.run(() -> context.keePass().entries(), entries -> {
                load.setEnabled(true);
                load.setText(KEEPASS_RELOAD);
                List<String> titles = entries.stream().map(com.aresstack.enterpriseai.adyton.VaultEntry::title)
                        .filter(t -> t != null && !t.isBlank()).distinct().toList();
                read.rebuilding = true;
                try {
                    entry.removeAllItems();
                    titles.forEach(entry::addItem);
                    if (!keep.isEmpty() && !titles.contains(keep)) {
                        entry.addItem(keep);
                    }
                    entry.setSelectedItem(keep.isEmpty() ? null : keep);
                    entry.getEditor().setItem(keep);
                } finally {
                    read.rebuilding = false;
                }
                rows.hint(entryRow, "Gekoppelt · " + Texts.count(titles.size(), "Eintrag", "Einträge")
                        + "; Eintrag wählen oder Namen eintippen");
                readEntry.run();
            }, error -> {
                load.setEnabled(true);
                rows.hint(entryRow, "Nicht gekoppelt: " + AiSettingsPanel.keePassReason(error));
            });
        };
        load.addActionListener(e -> loadEntries.run());
        entry.addActionListener(e -> {
            if (read.rebuilding) {
                return;
            }
            read.authPicked = false; // ein anderer Eintrag belegt die Anmeldeart wieder vor
            readEntry.run();
        });
        origin.addActionListener(e -> {
            visibility.run(); // Eintragszeile sofort zeigen bzw. verbergen, auch wenn das Laden scheitert
            if (keePass.get() && context.keePass().paired()) {
                loadEntries.run();
            } else {
                forget.run();
            }
        });
        auth.addActionListener(e -> {
            if (!read.deriving && keePass.get()) {
                read.authPicked = true;
            }
            visibility.run();
        });
        visibility.run();
        if (keePass.get() && context.keePass().paired()) {
            loadEntries.run();
        }
        Shell shell = new Shell(parent, "Anmeldung · " + title(current), rows);
        shell.onSave(() -> {
            SourceDraft source = draft.get();
            boolean fromKeePass = keePassLogin.get();
            List<String> problems = new ArrayList<>(source.problems());
            boolean keePassRead = read.secret != null && read.secret.length > 0;
            if (fromKeePass && !context.keePass().paired()) {
                problems.add("Noch nicht mit KeePass gekoppelt: bitte auf „" + KEEPASS_PAIR + "“ klicken.");
            } else if (fromKeePass && title.get().isEmpty()) {
                problems.add("Kein KeePass-Eintrag gewählt.");
            } else if (fromKeePass && !keePassRead && !sessionMatchesEntry.get()) {
                problems.add(read.secret != null ? "Der KeePass-Eintrag hat kein Passwort."
                        : "Der KeePass-Eintrag ist noch nicht gelesen; KeePass starten und koppeln.");
            } else if (!fromKeePass && !SourceSaving.secretAvailable(context, editing, source,
                    secret.getPassword().length > 0)) {
                problems.add(source.authType() == AuthType.PAT ? "Das Token fehlt." : "Das Passwort fehlt.");
            }
            if (!problems.isEmpty()) {
                return Change.rejected(problems);
            }
            if (fromKeePass) {
                return new Change(source, new char[0], List.of(), new KeePassUse(title.get(),
                        keePassRead ? read.secret.clone() : new char[0], read.fields));
            }
            return new Change(source, secret.getPassword(), List.of(), new KeePassUse(null, new char[0], null));
        }, context, editing, saved);
        shell.onClose(() -> {
            read.forget();
            secret.setText("");
        });
        return shell;
    }

    static final String KEEPASS_PAIR = "Mit KeePass koppeln …";
    static final String KEEPASS_RELOAD = "Einträge neu laden";
    static final String KEEPASS_HINT = "KeePass muss laufen, mit dem Plugin KeePassRPC";

    /** Was aus dem KeePass-Eintrag gelesen ist; das Geheimnis bleibt nur im Speicher und wird beim Schließen gelöscht. */
    private static final class KeePassRead {
        char[] secret;
        Map<String, String> fields;
        /** Ob das Feld Token/Passwort gerade den Wert aus KeePass zeigt (maskiert, schreibgeschützt). */
        boolean shown;
        /** Ob die Anmeldeart von Hand gewählt wurde; dann belegt ein gelesener Eintrag sie nicht mehr vor. */
        boolean authPicked;
        boolean deriving;
        boolean rebuilding;

        void forget() {
            if (secret != null) {
                Arrays.fill(secret, '\0');
                secret = null;
            }
            fields = null;
        }
    }

    /**
     * KeePass-Eintrag einer Quelle beim Speichern: {@code entry} {@code null} entfernt ihn aus der Datei; der aus
     * KeePass gelesene Wert geht nur in die Sitzung, die Zusatzfelder des Eintrags gelten sofort.
     */
    record KeePassUse(String entry, char[] session, Map<String, String> fields) {
    }

    /** Die Variable in der Datei: bleibt, außer sie war der Vorschlag der bisherigen Anmeldeart. */
    private static String variable(SourceDraft current, AuthType chosen) {
        String existing = current.secretVariable();
        if (existing == null || current.authType() != chosen
                && existing.equals(SourceDraft.suggestedVariable(current.id(), current.authType()))) {
            return SourceDraft.suggestedVariable(current.id(), chosen);
        }
        return existing;
    }

    // ------------------------------------------------------------------ Client-Zertifikat

    /**
     * Oben die Herkunft (keins, Windows-Zertifikatsspeicher, Datei), darunter die Auswahl. Aus dem Windows-Speicher
     * kommen Alias und Fingerabdruck aus dem gewählten Zertifikat; getippt wird nichts.
     */
    static Shell certificate(Component parent, AppContext context, SourceDraft.Editable editing,
                             Consumer<String> saved) {
        return certificate(parent, context, editing, saved, CertificateChooser.load());
    }

    static Shell certificate(Component parent, AppContext context, SourceDraft.Editable editing,
                             Consumer<String> saved, List<CertificateChooser.Entry> store) {
        SourceDraft current = editing.draft();
        JComboBox<String> origin = Comic.combo();
        origin.addItem(NO_CERTIFICATE);
        origin.addItem(WINDOWS_MY);
        origin.addItem(FILE);
        origin.setSelectedItem(current.certificateType() == null ? NO_CERTIFICATE
                : current.certificateType() == CertificateStoreType.WINDOWS_MY ? WINDOWS_MY : FILE);
        boolean windowsBefore = current.certificateType() == CertificateStoreType.WINDOWS_MY;
        CertificateChooser.Picker picker = new CertificateChooser.Picker(
                windowsBefore ? current.certificateAlias() : null, store);
        JLabel fingerprint = Comic.muted(" ");
        JLabel kept = Comic.muted(" ");
        JTextField path = Comic.field(32);
        path.setText(current.certificatePath() == null ? "" : current.certificatePath());
        JTextField alias = Comic.field(24);
        alias.setText(!windowsBefore && current.certificateAlias() != null ? current.certificateAlias() : "");
        JTextField password = Comic.field(24);
        password.setText(current.certificatePasswordVariable() == null
                ? SourceDraft.suggestedVariable(current.id(), AuthType.PAT).replaceAll("_TOKEN$", "")
                + "_CLIENT_PASSWORD" : current.certificatePasswordVariable());

        // Windows: Auswahl und daraus der Fingerabdruck. Ein eingetragenes Zertifikat, das dieser Rechner nicht
        // kennt (z. B. außerhalb von Windows), bleibt stehen, solange nichts anderes gewählt wird.
        JPanel windows = new JPanel(new BorderLayout(0, 6));
        windows.setOpaque(false);
        windows.add(picker.component(), BorderLayout.CENTER);
        JPanel facts = new JPanel(new BorderLayout(0, 2));
        facts.setOpaque(false);
        facts.add(fingerprint, BorderLayout.NORTH);
        facts.add(kept, BorderLayout.SOUTH);
        windows.add(facts, BorderLayout.SOUTH);
        Runnable showFingerprint = () -> {
            CertificateChooser.Entry chosen = picker.selected();
            fingerprint.setText(chosen == null ? "Kein Zertifikat gewählt."
                    : "Fingerabdruck (SHA-1): " + chosen.sha1() + " · gültig bis "
                    + new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.GERMANY)
                    .format(chosen.validUntil()));
            boolean unknown = windowsBefore && current.certificateAlias() != null && chosen == null
                    && store.stream().noneMatch(entry -> entry.alias().equals(current.certificateAlias()));
            kept.setText(unknown ? "Eingetragen ist " + current.certificateAlias() + (current.thumbprint() == null
                    ? "" : " (" + Texts.shortHash(current.thumbprint()) + ")")
                    + "; im Speicher dieses Rechners nicht gefunden, bleibt ohne neue Auswahl erhalten." : " ");
        };
        picker.onSelect(showFingerprint);
        showFingerprint.run();

        Rows file = new Rows();
        file.add("Datei", row(path, browse(path)), null);
        file.add("Alias", alias, "Name des Zertifikats in der Datei");
        file.add("Passwort-Platzhalter", password, "Java-Property oder Umgebungsvariable mit dem Dateipasswort");

        // Nur der Teil zur gewählten Herkunft steht im Dialog; das Fenster passt seine Größe beim Wechsel an.
        JPanel detail = new JPanel(new BorderLayout());
        detail.setOpaque(false);
        Map<String, JComponent> parts = Map.of(
                NO_CERTIFICATE, Comic.muted("Die App meldet sich ohne Client-Zertifikat (kein mTLS)."),
                WINDOWS_MY, windows, FILE, file);
        Runnable switchOrigin = () -> {
            detail.removeAll();
            detail.add(parts.get(String.valueOf(origin.getSelectedItem())), BorderLayout.NORTH);
            detail.revalidate();
            detail.repaint();
            java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(detail);
            if (window != null) {
                window.pack();
            }
        };
        origin.addActionListener(e -> switchOrigin.run());
        switchOrigin.run();

        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        Rows top = new Rows();
        top.add("Client-Zertifikat", origin, "mTLS: zusätzlich zur Anmeldung oder ohne sie");
        body.add(top, BorderLayout.NORTH);
        body.add(detail, BorderLayout.CENTER);

        Shell shell = new Shell(parent, "Client-Zertifikat · " + title(current), body);
        shell.onSave(() -> {
            Object chosenOrigin = origin.getSelectedItem();
            SourceDraft source;
            if (WINDOWS_MY.equals(chosenOrigin)) {
                CertificateChooser.Entry chosen = picker.selected();
                if (chosen == null && !(windowsBefore && current.certificateAlias() != null)) {
                    return Change.rejected(List.of(picker.empty()
                            ? "Im Windows-Zertifikatsspeicher dieses Kontos gibt es kein Zertifikat mit Schlüssel."
                            : "Bitte ein Zertifikat aus der Liste wählen."));
                }
                String chosenAlias = chosen == null ? current.certificateAlias() : chosen.alias();
                String thumbprint = chosen == null ? current.thumbprint() : chosen.sha1();
                source = copy(current, current.authType(), current.username(), current.secretVariable(),
                        CertificateStoreType.WINDOWS_MY, null, null, chosenAlias, thumbprint, current.trustBundle());
            } else if (FILE.equals(chosenOrigin)) {
                boolean same = current.certificateType() == CertificateStoreType.PKCS12
                        && Objects.equals(current.certificatePath(), path.getText().trim())
                        && Objects.equals(current.certificateAlias(), alias.getText().trim());
                source = copy(current, current.authType(), current.username(), current.secretVariable(),
                        CertificateStoreType.PKCS12, path.getText(), password.getText(), alias.getText(),
                        same ? current.thumbprint() : null, current.trustBundle());
            } else {
                source = copy(current, current.authType(), current.username(), current.secretVariable(),
                        null, null, null, null, null, current.trustBundle());
            }
            List<String> problems = source.problems();
            return problems.isEmpty() ? new Change(source, new char[0]) : Change.rejected(problems);
        }, context, editing, saved);
        return shell;
    }

    // ------------------------------------------------------------------ Serverzertifikate prüfen

    /**
     * Wem die App bei Serverzertifikaten dieser Quelle glaubt: wie alle Quellen ({@code space-harvester.network.tls},
     * #189) oder ein konfiguriertes Bundle. Die bisherige Einstellung bleibt gewählt; das frühere Bundle „windows“
     * gilt als „wie alle Quellen“.
     */
    static Shell trust(Component parent, AppContext context, SourceDraft.Editable editing, Consumer<String> saved) {
        SourceDraft current = editing.draft();
        AppSettings settings = context.settings();
        Map<String, AppSettings.TrustStoreSettings> stores = settings == null ? Map.of() : settings.trustStores();
        String selected = TrustStores.followsNetwork(current.trustBundle(), stores) ? null : current.trustBundle();
        List<String> bundles = new ArrayList<>();
        bundles.add(null);
        stores.keySet().stream().sorted().forEach(bundles::add);
        if (!bundles.contains(selected)) {
            bundles.add(selected);
        }
        Map<JRadioButton, String> choices = new LinkedHashMap<>();
        ButtonGroup group = new ButtonGroup();
        JPanel options = new JPanel();
        options.setOpaque(false);
        options.setLayout(new BoxLayout(options, BoxLayout.Y_AXIS));
        for (String bundle : bundles) {
            JRadioButton button = new JRadioButton(trustLabel(bundle, settings) + (bundle == null
                    ? " · " + (settings == null ? context.loader().defaultTls() : settings.tls()).describe()
                    + " (Einstellungen › Serverzertifikate)" : " · Truststore aus spring.ssl.bundle"));
            button.setOpaque(false);
            button.setFont(Comic.regular(13f));
            button.setSelected(Objects.equals(bundle, selected));
            group.add(button);
            options.add(button);
            choices.put(button, bundle);
        }
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(wrapped(TRUST_NOTE), BorderLayout.NORTH);
        body.add(options, BorderLayout.CENTER);
        Shell shell = new Shell(parent, TRUST_TITLE + " · " + title(current), body);
        shell.onSave(() -> {
            // Kein Stream: „wie alle Quellen“ ist null, und findFirst verträgt kein null.
            String bundle = selected;
            for (Map.Entry<JRadioButton, String> entry : choices.entrySet()) {
                if (entry.getKey().isSelected()) {
                    bundle = entry.getValue();
                }
            }
            SourceDraft source = copy(current, current.authType(), current.username(), current.secretVariable(),
                    current.certificateType(), current.certificatePath(), current.certificatePasswordVariable(),
                    current.certificateAlias(), current.thumbprint(), bundle);
            return new Change(source, new char[0]);
        }, context, editing, saved);
        return shell;
    }

    static final String CACHE_TITLE = "Cache und Aufbewahrung";
    static final String CACHE_MAX_AGE = "Frist";
    static final String REFRESH_TITLE = "Aktualisierung gespeicherter Seiten";
    static final String ALWAYS_CHECK = "Immer Version prüfen";
    static final String TIMED_WITHOUT_CHECK = "Zeitbasiert ohne Versionsprüfung";
    static final String TIMED_WITH_CHECK = "Zeitbasiert mit Versionsprüfung";
    static final List<String> REFRESH_STRATEGIES = List.of(ALWAYS_CHECK, TIMED_WITHOUT_CHECK, TIMED_WITH_CHECK);

    /**
     * Die Strategie zu {@code CacheFreshness(maxAge, versionCheck)}: Frist 0 heißt immer Version prüfen (ohne Frist
     * und ohne Versionsprüfung gibt es nicht, der Core prüft dann ebenfalls bei jeder Anzeige).
     */
    static String refreshStrategy(AppSettings.Cache cache) {
        if (cache.maxAge().isZero()) {
            return ALWAYS_CHECK;
        }
        return cache.versionCheck() ? TIMED_WITH_CHECK : TIMED_WITHOUT_CHECK;
    }
    static final String WITHHELD_RETENTION = "Gesperrte Seiten entfernen nach";
    static final String TLS_TITLE = "Serverzertifikate für alle Quellen";

    /**
     * Vertrauen für alle Quellen und den KI-Dienst ohne eigenes Bundle ({@code space-harvester.network.tls}, #189),
     * wie {@code network.tls} im Enterprise AI Client: drei Schalter und eine CA-Datei. Geprüft und angewandt vom Core
     * ({@code TrustPolicy}); die App liest keinen Zertifikatspeicher selbst.
     */
    static Shell tls(Component parent, AppContext context, Runnable saved) {
        TrustSettings current = context.settings() != null ? context.settings().tls() : context.loader().defaultTls();
        JCheckBox jvm = checkbox("Zertifizierungsstellen der Java-Laufzeit", current.useJvmDefault());
        JCheckBox root = checkbox("Windows-Stammzertifikate (wie im Browser)", current.useWindowsRoot());
        JCheckBox stores = checkbox("Windows-Speicher Root und CA samt Zwischenzertifikaten",
                current.useWindowsCaStores());
        JTextField file = Comic.field(32);
        file.setText(current.caCertificatesFile() == null ? "" : current.caCertificatesFile().toString());
        // Durchsuchen und „Zertifikat aus QR-Bild lesen …“ (Strang ZX) als Knöpfe im Feld; leer = ohne CA-Datei.
        FileField caFile = new FileField(file).clearable("CA-Datei entfernen");
        caFile.path(current.caCertificatesFile());
        caFile.extensions("Zertifikate (PEM, DER)", "pem", "crt", "cer", "der");
        caFile.dialogTitle("CA-Datei wählen");
        caFile.onChange(path -> file.setText(path == null ? "" : path.toString()));
        IconButton qr = new IconButton(Glyph.QR, CertificateQrImport.TOOLTIP);
        qr.getAccessibleContext().setAccessibleName(CertificateQrImport.TOOLTIP);
        qr.setEnabled(context.settings() != null);
        caFile.addButton(qr);
        JPanel switches = new JPanel();
        switches.setOpaque(false);
        switches.setLayout(new BoxLayout(switches, BoxLayout.Y_AXIS));
        switches.add(jvm);
        switches.add(root);
        switches.add(stores);
        Rows rows = new Rows();
        rows.add("Vertrauen", switches, "Ein Zertifikat gilt, sobald eine eingeschaltete Quelle es akzeptiert. "
                + "Die Windows-Speicher gibt es nur unter Windows.");
        rows.add("CA-Datei", caFile, "PEM oder DER, z. B. die CA eines TLS-prüfenden Firmen-Proxys; "
                + "leer ohne");
        Supplier<TrustSettings> draft = () -> new TrustSettings(jvm.isSelected(), root.isSelected(),
                stores.isSelected(), file.getText().isBlank() ? null : java.nio.file.Path.of(file.getText().strip()));
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(wrapped(TRUST_NOTE + " Diese Einstellung gilt für alle Quellen ohne eigenes Bundle und den "
                + "KI-Dienst (space-harvester.network.tls)."), BorderLayout.NORTH);
        body.add(rows, BorderLayout.CENTER);
        Shell shell = new Shell(parent, TLS_TITLE, body);
        qr.addActionListener(e -> CertificateQrImport.choose(qr, file,
                context.settings().storage().dataDirectory(), shell.feedback::problem,
                message -> {
                    caFile.path(java.nio.file.Path.of(file.getText()));
                    shell.feedback.info(message, null);
                }));
        shell.onSaveFile(() -> {
            try {
                return TrustPolicy.problems(draft.get());
            } catch (java.nio.file.InvalidPathException e) {
                return List.of("Der Pfad der CA-Datei ist ungültig.");
            }
        }, () -> {
            ConfigFileEditor editor = new ConfigFileEditor(context.loader());
            String text = Files.isRegularFile(context.configFile())
                    ? Files.readString(context.configFile(), StandardCharsets.UTF_8) : "";
            ConfigFileEditor.Draft written = editor.withTls(context.configFile(),
                    new ConfigFileEditor.Draft(text, null), draft.get());
            editor.save(context.configFile(), written, !editor.fileHasPlaintextSecret(context.configFile()));
        }, () -> {
            try {
                return draft.get().equals(current);
            } catch (java.nio.file.InvalidPathException e) {
                return false;
            }
        }, context, saved);
        return shell;
    }

    /**
     * Cache und Aufbewahrung für alle Quellen: seit die gemeinsamen Regeln in einem Dialog stehen, ist das
     * {@link #syncRules(Component, AppContext, String, Runnable)} ohne Quelle.
     */
    static Shell cache(Component parent, AppContext context, Runnable saved) {
        return syncRules(parent, context, null, saved);
    }

    static final String PAGE_SIZE_TITLE = "Größte Datei im Cache";
    static final String TEXT_SIZE_TITLE = "Große Dateien ganz laden bis";
    static final String LARGE_FOLDER_TITLE = "Hinweis auf große Ordner ab";
    static final String CHECK_TIMEOUT_TITLE = "Frist der Prüfung gegen die Quelle";
    static final String LARGE_TIMEOUT_TITLE = "Frist für große Dateien";

    /** Eine Frist wie 30s, 2m oder 1h; sonst {@code null}. */
    static java.time.Duration timeout(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,6})\\s*(s|m|h)?")
                .matcher(text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT));
        if (!m.matches() || Long.parseLong(m.group(1)) == 0) {
            return null;
        }
        long amount = Long.parseLong(m.group(1));
        return switch (m.group(2) == null ? "s" : m.group(2)) {
            case "m" -> java.time.Duration.ofMinutes(amount);
            case "h" -> java.time.Duration.ofHours(amount);
            default -> java.time.Duration.ofSeconds(amount);
        };
    }

    /** Eine Größe zum Bearbeiten: in GB oder MB, wenn sie sich darin ausdrücken lässt, sonst in Bytes. */
    static String sizeText(long bytes) {
        return bytes > 0 && bytes % (1L << 30) == 0 ? (bytes >> 30) + "GB"
                : bytes > 0 && bytes % (1L << 20) == 0 ? (bytes >> 20) + "MB" : String.valueOf(bytes);
    }

    /** Eine Größe wie 20MB, 512KB oder Bytes ohne Einheit; sonst {@code -1}. */
    static long pageSize(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,10})\\s*(b|kb|mb|gb)?")
                .matcher(text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT));
        if (!m.matches()) {
            return -1;
        }
        long amount = Long.parseLong(m.group(1));
        String unit = m.group(2) == null ? "b" : m.group(2);
        return amount << switch (unit) {
            case "kb" -> 10;
            case "mb" -> 20;
            case "gb" -> 30;
            default -> 0;
        };
    }

    /**
     * Größte Datei im Cache ({@code space-harvester.cache.max-page-size}, Angelo 20.11.2026) und bis zu welcher Größe
     * von größeren Dateien der Textauszug abgelegt wird ({@code max-text-file-size}): Suche und Text-Ansicht brauchen
     * nur ihn; darüber und ohne lesbaren Text nur die Kopfdaten, die Lese-Ansicht öffnet das Original in der Quelle.
     * Gilt ab dem Neustart der Laufzeit; schon abgelegte zu große Dateien lädt das nächste Öffnen nach, wenn sie passen.
     */
    static Shell pageSize(Component parent, AppContext context, Runnable saved) {
        long current = context.settings() != null ? context.settings().storage().maxPageBytes()
                : AppSettings.Storage.DEFAULT_MAX_PAGE_BYTES;
        JTextField size = Comic.field(10);
        size.setText(current % (1L << 20) == 0 ? (current >> 20) + "MB" : String.valueOf(current));
        long currentText = context.settings() != null ? context.settings().storage().maxTextFileBytes()
                : AppSettings.Storage.DEFAULT_MAX_TEXT_FILE_BYTES;
        JTextField textSize = Comic.field(10);
        textSize.setText(currentText % (1L << 20) == 0 ? (currentText >> 20) + "MB" : String.valueOf(currentText));
        Rows rows = new Rows();
        rows.add(PAGE_SIZE_TITLE, size, "Das Original größerer Dateien legt die App nicht ab; die Lese-Ansicht öffnet "
                + "es in der Quelle. Eine Größe wie 20MB oder 100MB, höchstens 2047MB; Vorgabe "
                + Texts.bytes(AppSettings.Storage.DEFAULT_MAX_PAGE_BYTES));
        AppSettings.Storage storage = context.settings() != null ? context.settings().storage() : null;
        java.time.Duration currentCheck = storage != null ? storage.checkTimeout()
                : AppSettings.Storage.DEFAULT_CHECK_TIMEOUT;
        java.time.Duration currentLarge = storage != null ? storage.largeFileTimeout()
                : AppSettings.Storage.DEFAULT_LARGE_FILE_TIMEOUT;
        JTextField check = Comic.field(10);
        check.setText(ConfigFileEditor.duration(currentCheck));
        JTextField large = Comic.field(10);
        large.setText(ConfigFileEditor.duration(currentLarge));
        rows.add(TEXT_SIZE_TITLE, textSize, "Bis zu dieser Größe lädt die App größere Dateien ganz: mit lesbarem Text "
                + "(PDF, Office, Text) einmal für den Textauszug, den Suche und Text-Ansicht nutzen, und zum Anzeigen "
                + "von Bildern, PDF und Office direkt aus der Quelle, ohne sie abzulegen. Darüber und für Archive, "
                + "Figma oder Videos nur die Kopfdaten. 0 nie; Vorgabe "
                + Texts.bytes(AppSettings.Storage.DEFAULT_MAX_TEXT_FILE_BYTES));
        long currentFolder = storage != null ? storage.largeFolderBytes()
                : AppSettings.Storage.DEFAULT_LARGE_FOLDER_BYTES;
        JTextField folderSize = Comic.field(10);
        folderSize.setText(sizeText(currentFolder));
        rows.add(LARGE_FOLDER_TITLE, folderSize, "Ist ein lokaler Ordner größer, weist die App vor dem Abgleich darauf hin, "
                + "dass das Indexieren lange dauern kann, und fragt „wirklich?“; blockiert wird nichts. Eine Größe "
                + "wie 5GB oder 500MB, 0 nie; Vorgabe "
                + Texts.bytes(AppSettings.Storage.DEFAULT_LARGE_FOLDER_BYTES));
        rows.add(CHECK_TIMEOUT_TITLE, check, "So lange wartet das Öffnen oder Beschaffen einer Seite auf die Quelle, "
                + "z. B. 30s oder 2m; Vorgabe " + ConfigFileEditor.duration(AppSettings.Storage.DEFAULT_CHECK_TIMEOUT));
        rows.add(LARGE_TIMEOUT_TITLE, large, "Dieselbe Frist für eine Datei über der Grenze, deren Textauszug das "
                + "ganze Original braucht, z. B. 10m; Vorgabe "
                + ConfigFileEditor.duration(AppSettings.Storage.DEFAULT_LARGE_FILE_TIMEOUT));
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(wrapped("Gilt für alle Quellen. Große Dateien belegen den Cache und laden lange; ihr Text ist für die "
                + "Suche oft ohnehin wenig ergiebig."), BorderLayout.NORTH);
        body.add(rows, BorderLayout.CENTER);
        Shell shell = new Shell(parent, PAGE_SIZE_TITLE, body);
        shell.onSaveFile(() -> {
            List<String> problems = new ArrayList<>();
            long bytes = pageSize(size.getText());
            if (bytes <= 0 || bytes > AppSettings.Storage.MAX_PAGE_BYTES_LIMIT) {
                problems.add("Die größte Datei ist eine Größe wie 20MB oder 100MB, höchstens 2047MB.");
            }
            if (pageSize(textSize.getText()) < 0) {
                problems.add("Der Textauszug gilt bis zu einer Größe wie 200MB; 0 heißt nie.");
            }
            if (pageSize(folderSize.getText()) < 0) {
                problems.add("Die Grenze großer Ordner ist eine Größe wie 5GB; 0 heißt nie.");
            }
            if (timeout(check.getText()) == null || timeout(large.getText()) == null) {
                problems.add("Die Fristen sind Dauern wie 30s, 2m oder 1h, größer als 0.");
            }
            return problems;
        }, () -> {
            ConfigFileEditor editor = new ConfigFileEditor(context.loader());
            String text = Files.isRegularFile(context.configFile())
                    ? Files.readString(context.configFile(), StandardCharsets.UTF_8) : "";
            ConfigFileEditor.Draft written = editor.withLargeFiles(context.configFile(),
                    new ConfigFileEditor.Draft(text, null), pageSize(size.getText()), pageSize(textSize.getText()),
                    timeout(check.getText()), timeout(large.getText()));
            written = editor.withLargeFolder(context.configFile(), written, pageSize(folderSize.getText()));
            editor.save(context.configFile(), written, !editor.fileHasPlaintextSecret(context.configFile()));
        }, () -> pageSize(size.getText()) == current && pageSize(textSize.getText()) == currentText
                && pageSize(folderSize.getText()) == currentFolder
                && currentCheck.equals(timeout(check.getText())) && currentLarge.equals(timeout(large.getText())),
                context, saved);
        return shell;
    }

    static final String RETRY_TITLE = "Wiederholungen";
    static final String RETRY_ATTEMPTS = "Weitere Versuche";
    static final String RETRY_INITIAL = "Erste Wartezeit";
    static final String RETRY_MAX = "Längste Wartezeit";
    static final String RETRY_PAUSE = "Anhalten nach Fehlern";

    /** Eine Zeile für Einstellungen › Netzwerk und die Abschlussseite des Assistenten. */
    static String retrySummary(RetrySettings retry) {
        String attempts = retry.maxAttempts() == 0 ? "keine Wiederholung"
                : Texts.count(retry.maxAttempts(), "weiterer Versuch", "weitere Versuche") + " (Wartezeit "
                + ConfigFileEditor.delay(retry.initialDelay()) + " bis " + ConfigFileEditor.delay(retry.maxDelay()) + ")";
        return attempts + " · anhalten nach " + Texts.count(retry.pauseAfterFailures(), "Fehler", "Fehlern")
                + " nacheinander";
    }

    /**
     * Wiederholungen bei vorübergehenden Fehlern für alle Quellen ({@code space-harvester.jobs.retry.*}, ADR 0025),
     * dieselben Schlüssel wie im Dienst: weitere Versuche nach einem Netzfehler, einer Zeitüberschreitung, 429 oder
     * 5xx, die Wartezeiten dazwischen und nach wie vielen Fehlern nacheinander sich ein Auftrag selbst anhält.
     */
    static Shell retry(Component parent, AppContext context, Runnable saved) {
        RetrySettings current = context.settings() != null ? context.settings().jobLimits().retry()
                : RetrySettings.DEFAULT;
        javax.swing.JSpinner attempts = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
                current.maxAttempts(), 0, RetrySettings.MAX_ATTEMPTS_LIMIT, 1));
        JTextField initial = Comic.field(8);
        initial.setText(ConfigFileEditor.delay(current.initialDelay()));
        JTextField max = Comic.field(8);
        max.setText(ConfigFileEditor.delay(current.maxDelay()));
        javax.swing.JSpinner pause = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
                current.pauseAfterFailures(), 1, RetrySettings.PAUSE_AFTER_LIMIT, 1));
        Rows rows = new Rows();
        rows.add(RETRY_ATTEMPTS, attempts, "So oft holt die App eine Seite nach einem Netzfehler, einer "
                + "Zeitüberschreitung, 429 oder 5xx erneut (0 bis " + RetrySettings.MAX_ATTEMPTS_LIMIT + "; 0 aus). "
                + "Datei-Downloads und Einmalcodes wiederholt sie nie, es käme sonst eine neue Mail");
        rows.add(RETRY_INITIAL, initial, "Wartezeit vor dem ersten weiteren Versuch, jede weitere verdoppelt sie, "
                + "z. B. 500ms oder 1s; höchstens 60s");
        rows.add(RETRY_MAX, max, "Länger wartet die App nie zwischen zwei Versuchen, z. B. 30s; mindestens die erste "
                + "Wartezeit, höchstens 300s");
        rows.add(RETRY_PAUSE, pause, "Nach so vielen Seiten nacheinander ohne Verbindung hält sich ein Auftrag an "
                + "(„Angehalten – Verbindung unterbrochen“); Fortsetzen holt dann nur, was fehlt");
        Supplier<RetrySettings> draft = () -> {
            java.time.Duration first = retryDelay(initial.getText());
            java.time.Duration longest = retryDelay(max.getText());
            if (first == null || longest == null) {
                return null;
            }
            try {
                // Die Wartezeiten des Wiederanlaufs bleiben, wie sie sind.
                return new RetrySettings((Integer) attempts.getValue(), first, longest, (Integer) pause.getValue(),
                        current.resumeInitialDelay(), current.resumeMaxDelay());
            } catch (IllegalArgumentException e) {
                return null;
            }
        };
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(wrapped("Gilt für alle Quellen; eigene Optionen einer Quelle (maxRetries) gehen vor."),
                BorderLayout.NORTH);
        body.add(rows, BorderLayout.CENTER);
        // Kein live(): Die Wiederholungen liest die Laufzeit beim Start; laufen Aufträge, fragt Übernehmen vorher nach.
        Shell shell = new Shell(parent, RETRY_TITLE, body);
        shell.onSaveFile(() -> {
            List<String> problems = new ArrayList<>();
            java.time.Duration first = retryDelay(initial.getText());
            java.time.Duration longest = retryDelay(max.getText());
            if (first == null || first.compareTo(java.time.Duration.ofSeconds(60)) > 0) {
                problems.add("Die erste Wartezeit ist eine Dauer wie 500ms oder 1s, höchstens 60s.");
            }
            if (longest == null || longest.compareTo(java.time.Duration.ofSeconds(300)) > 0
                    || (first != null && longest.compareTo(first) < 0)) {
                problems.add("Die längste Wartezeit ist eine Dauer wie 30s, mindestens die erste Wartezeit und "
                        + "höchstens 300s.");
            }
            return problems;
        }, () -> {
            ConfigFileEditor editor = new ConfigFileEditor(context.loader());
            String text = Files.isRegularFile(context.configFile())
                    ? Files.readString(context.configFile(), StandardCharsets.UTF_8) : "";
            ConfigFileEditor.Draft written = editor.withRetry(context.configFile(),
                    new ConfigFileEditor.Draft(text, null), draft.get());
            editor.save(context.configFile(), written, !editor.fileHasPlaintextSecret(context.configFile()));
        }, () -> current.equals(draft.get()), context, saved);
        return shell;
    }

    /** Eine Wartezeit: Zahl in Sekunden oder mit Einheit ms, s oder m; sonst {@code null}. */
    static java.time.Duration retryDelay(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,6})\\s*(ms|s|m)?")
                .matcher(text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT));
        if (!m.matches()) {
            return null;
        }
        long amount = Long.parseLong(m.group(1));
        String unit = m.group(2) == null ? "s" : m.group(2);
        return switch (unit) {
            case "ms" -> java.time.Duration.ofMillis(amount);
            case "m" -> java.time.Duration.ofMinutes(amount);
            default -> java.time.Duration.ofSeconds(amount);
        };
    }

    static final String SYNC_RULES_TITLE = "Synchronisierung dieser Quelle";
    static final String SYNC_ALL_TITLE = "Synchronisierung aller Quellen";
    static final String BACKGROUND_TITLE = "Hintergrundbefüllung im Leerlauf";
    static final String BACKGROUND_PARALLELISM_TITLE = "Gleichzeitig im Hintergrund";
    static final String CHANGE_SEARCH_TITLE = "Automatische Änderungssuche";
    static final String INVENTORY_TITLE = "Regelmäßige Bestandsinventur";
    static final String MODE_TITLE = "Betriebsart";
    static final String CATCH_UP_TITLE = "Nachholen beim Start";
    static final String BEFORE_SEARCH_TITLE = "Abgleich vor jeder Suche";
    static final String AS_GLOBAL = "Wie global";
    static final String ON = "An";
    static final String OFF = "Aus";
    static final String CATALOG_ONLY = "Nur katalogisieren";
    static final String SYNC_CACHE = "Cache synchronisieren";
    static final String FULL = "Vollständig synchronisieren";
    /** Höchste Zahl je Einheit in den Dauer-Feldern. */
    static final int MAX_AMOUNT = 9_999;
    static final String CHANGE_LOG_RETENTION = "Änderungsprotokoll aufbewahren";
    static final String UNLIMITED = "Unbegrenzt";
    /** ADR 0030, Abschnitt 6: öffnet nach einem Update dessen Änderungen, fasst nie von selbst zusammen. */
    static final String SHOW_AFTER_UPDATE = "Nach dem Update Änderungen anzeigen";

    /** „1 Jahr“, „90 Tage“ oder „unbegrenzt“ für die Übersicht unter Einstellungen › Cache. */
    static String changeLogRetention(com.aresstack.spaceharvester.application.configuration.ChangeLogSettings log) {
        if (log.unlimited()) {
            return "unbegrenzt";
        }
        java.time.Duration kept = log.retention();
        long days = kept.toDays();
        if (!kept.equals(java.time.Duration.ofDays(days))) {
            return ConfigFileEditor.duration(kept);
        }
        return days % 365 == 0 ? Texts.count(days / 365, "Jahr", "Jahre") : Texts.count(days, "Tag", "Tage");
    }

    /** Beschriftung der Betriebsart. */
    static String modeLabel(SyncMode mode) {
        return switch (mode) {
            case CATALOG_ONLY -> CATALOG_ONLY;
            case SYNC_CACHE -> SYNC_CACHE;
            case FULL -> FULL;
        };
    }

    /** Beschriftung der Aktualisierungsstrategie, wie unter Einstellungen › Cache. */
    static String strategyLabel(RefreshStrategy strategy) {
        return switch (strategy) {
            case ALWAYS_CHECK_VERSION -> ALWAYS_CHECK;
            case TIME_BASED -> TIMED_WITHOUT_CHECK;
            case TIME_BASED_WITH_VERSION_CHECK -> TIMED_WITH_CHECK;
        };
    }

    /** „aus“ oder „alle 6h“, für Hinweise und Übersichten. */
    static String every(java.time.Duration interval) {
        return interval == null ? "aus" : "alle " + ConfigFileEditor.duration(interval);
    }

    /**
     * Erkennung, Aktualisierung und Bereinigung in einem Dialog. Ohne {@code sourceId} sind es die gemeinsamen Werte
     * aller Quellen ({@code space-harvester.sync.*}, {@code cache.max-age}, {@code cache.version-check}); mit Quelle
     * ihre Regeln ({@code sync.sources.<Quelle>}, {@code SourceSyncOverride}), bei denen jedes Feld „wie global“ bleiben
     * kann. Dauern sind Zahl plus Einheit ({@link DurationField}), kein Text wie „1d“.
     */
    static Shell syncRules(Component parent, AppContext context, String sourceId, Runnable saved) {
        boolean global = sourceId == null;
        AppSettings settings = context.settings();
        SourceSyncOverride current = global || settings == null ? SourceSyncOverride.NONE : settings.syncRule(sourceId);
        SyncSettings sync = settings != null ? settings.sync() : SyncSettings.DEFAULT;
        AppSettings.Cache cache = settings != null ? settings.cache() : AppSettings.Cache.DEFAULT;
        String none = global ? OFF : AS_GLOBAL;
        DurationField changeSearch = new DurationField(none, MAX_AMOUNT);
        changeSearch.value(global ? sync.interval() : current.changeSearchInterval());
        DurationField inventory = new DurationField(none, MAX_AMOUNT);
        inventory.value(global ? sync.inventoryInterval() : current.inventoryInterval());
        JComboBox<String> mode = global ? choice(modeLabel(sync.mode()), CATALOG_ONLY, SYNC_CACHE, FULL)
                : choice(current.mode() == null ? AS_GLOBAL : modeLabel(current.mode()), AS_GLOBAL, CATALOG_ONLY,
                SYNC_CACHE, FULL);
        JComboBox<String> catchUp = global ? onOff(sync.catchUpOnStart()) : tri(current.catchUpOnStart());
        JComboBox<String> beforeSearch = global ? onOff(sync.beforeSearch()) : tri(current.beforeSearch());
        JComboBox<String> events = global ? onOff(sync.events()) : tri(current.events());
        JComboBox<String> background = global ? onOff(sync.backgroundFill()) : tri(current.backgroundFill());
        JComboBox<String> prefetch = tri(current.prefetchHits());
        javax.swing.JSpinner parallel = new javax.swing.JSpinner(new javax.swing.SpinnerNumberModel(
                sync.backgroundParallelism(), 1, SyncSettings.MAX_BACKGROUND_PARALLELISM, 1));
        JComboBox<String> refresh = global ? choice(refreshStrategy(cache), ALWAYS_CHECK, TIMED_WITHOUT_CHECK,
                TIMED_WITH_CHECK) : choice(current.refreshStrategy() == null ? AS_GLOBAL
                : strategyLabel(current.refreshStrategy()), AS_GLOBAL, ALWAYS_CHECK, TIMED_WITHOUT_CHECK,
                TIMED_WITH_CHECK);
        DurationField maxAge = new DurationField(global ? null : AS_GLOBAL, MAX_AMOUNT);
        maxAge.value(global ? cache.maxAge().isZero() ? java.time.Duration.ofDays(1) : cache.maxAge()
                : current.maxAge());
        DurationField retention = new DurationField(global ? null : AS_GLOBAL, MAX_AMOUNT);
        retention.value(global ? cache.withheldRetention() : current.withheldRetention());
        // Aufbewahrung des Änderungsprotokolls (ADR 0030): Zahl plus Einheit, Standard ein Jahr, auch unbegrenzt.
        DurationField changeLog = DurationField.withYears(UNLIMITED, MAX_AMOUNT);
        changeLog.value(cache.changeLog().retention());
        JComboBox<String> showAfterUpdate = onOff(cache.changeLog().showAfterUpdate());

        String globally = global ? "" : "; wie global: ";
        Rows rows = new Rows();
        if (!global) {
            // Voreinstellungen über die vorhandenen Regeln (ADR 0037, Punkt 6, F37-2); die Schalter bleiben einzeln.
            JComboBox<String> preset = presetChoice(mode, background, prefetch, sync);
            rows.add(PRESET_TITLE, preset, "Vollständig: alle Inhalte des Umfangs, Hintergrundfüllung und Suchtreffer "
                    + "nachladen an. Selektiv: nur gecachte Inhalte aktuell halten, nichts automatisch nachladen; in "
                    + "den Bestand kommt nur, was ausdrücklich indexiert oder geöffnet wird. Abweichende Regeln heißen "
                    + "„" + CUSTOM_PRESET + "“");
        }
        rows.add("Erkennung", Comic.muted("Wie erfährt die App von neuen und geänderten Seiten?"), " ");
        rows.add(CHANGE_SEARCH_TITLE, changeSearch, "Abstand der CQL-Abfrage nach Änderungen, ohne "
                + "Administratorrechte; mindestens eine Minute" + (global ? "" : globally + every(sync.interval())));
        rows.add(INVENTORY_TITLE, inventory, "Abstand des Vergleichs aller Seitenmetadaten; mindestens eine Minute"
                + (global ? "" : globally + every(sync.inventoryInterval())));
        rows.add(MODE_TITLE, mode, "Was Zeitplan und Nachholen laden: nur den Katalog, dazu gecachte Inhalte "
                + "aktuell halten, oder alle Inhalte" + (global ? "" : globally + modeLabel(sync.mode())));
        rows.add(CATCH_UP_TITLE, catchUp, "Änderungen seit dem letzten Lauf beim Start der App abfragen"
                + (global ? "" : globally + onOffLabel(sync.catchUpOnStart())));
        rows.add(BEFORE_SEARCH_TITLE, beforeSearch, "Vor jeder Suche die Änderungen "
                + (global ? "der Quellen" : "dieser Quelle") + " abfragen"
                + (global ? "" : globally + onOffLabel(sync.beforeSearch())));
        rows.add("Webhooks", events, "Nur im Server; Confluence-Administratoren richten sie dort ein"
                + (global ? "" : globally + onOffLabel(sync.events())));
        if (!global) {
            rows.add("Suchtreffer nachladen", prefetch, "Gefundene Inhalte automatisch in den Cache übernehmen; "
                    + "Aus lässt native Funde vorläufig. Die Hintergrundfüllung bleibt davon unabhängig.");
        }
        rows.add(BACKGROUND_TITLE, background, "Seiten des Katalogs ohne oder mit veraltetem Inhalt laden, solange "
                + "nichts anderes läuft; jede Aktion hat Vorrang" + (global ? "" : globally
                + onOffLabel(sync.backgroundFill())));
        rows.add(BACKGROUND_PARALLELISM_TITLE, parallel, "Seiten, die der Hintergrund höchstens gleichzeitig lädt (1 bis "
                + SyncSettings.MAX_BACKGROUND_PARALLELISM + "); je Quelle höchstens 3");
        rows.add("Aktualisierung", Comic.muted("Wann prüft die App gespeicherte Seiten?"), " ");
        rows.add(REFRESH_TITLE, refresh, global ? "Immer Version prüfen: jede Anzeige fragt die Version bei der Quelle "
                + "ab und lädt nur Geänderte neu. Zeitbasiert: innerhalb der Frist gilt die gespeicherte Seite ohne "
                + "Rückfrage, danach ohne Versionsprüfung neu laden bzw. erst die Version vergleichen"
                : "Wie global: " + refreshStrategy(cache));
        rows.add(CACHE_MAX_AGE, maxAge, "Frist der zeitbasierten Strategien; höchstens 365 Tage"
                + (global ? "" : globally + (cache.maxAge().isZero() ? "keine" : ConfigFileEditor.duration(cache.maxAge()))));
        rows.add("Bereinigung", Comic.muted("Was geschieht mit Seiten, die nicht mehr gefunden werden?"), " ");
        rows.add(WITHHELD_RETENTION, retention, "Seiten ohne Leserecht verschwinden sofort aus der Suche; so lange "
                + "bleiben die Rohdaten, 0 entfernt sie sofort" + (global ? "" : globally
                + ConfigFileEditor.duration(cache.withheldRetention())));
        if (global) {
            rows.add(CHANGE_LOG_RETENTION, changeLog, "So lange bleiben die Zeilen des Änderungsprotokolls (Einsicht "
                    + "unter Einstellungen › Cache); „" + UNLIMITED + "“ behält alles. Die gespeicherten Seiten "
                    + "betrifft das nicht");
            rows.add(SHOW_AFTER_UPDATE, showAfterUpdate, "Öffnet nach jeder manuellen Synchronisierung die "
                    + "Updates der Quelle; zusammengefasst wird nur auf Wunsch");
        }
        rows.visible(parallel, global);
        if (global) {
            Runnable toggle = () -> maxAge.setEnabled(!ALWAYS_CHECK.equals(refresh.getSelectedItem()));
            refresh.addActionListener(e -> toggle.run());
            toggle.run();
            background.addActionListener(e -> parallel.setEnabled(ON.equals(background.getSelectedItem())));
            parallel.setEnabled(sync.backgroundFill());
        }
        Supplier<SyncMode> chosenMode = () -> switch ((String) mode.getSelectedItem()) {
            case CATALOG_ONLY -> SyncMode.CATALOG_ONLY;
            case SYNC_CACHE -> SyncMode.SYNC_CACHE;
            case FULL -> SyncMode.FULL;
            default -> null;
        };
        Supplier<RefreshStrategy> chosenStrategy = () -> switch ((String) refresh.getSelectedItem()) {
            case ALWAYS_CHECK -> RefreshStrategy.ALWAYS_CHECK_VERSION;
            case TIMED_WITHOUT_CHECK -> RefreshStrategy.TIME_BASED;
            case TIMED_WITH_CHECK -> RefreshStrategy.TIME_BASED_WITH_VERSION_CHECK;
            default -> null;
        };
        Supplier<SourceSyncOverride> draft = () -> new SourceSyncOverride(changeSearch.value(), inventory.value(),
                triValue(events), triValue(catchUp), triValue(beforeSearch), chosenMode.get(), chosenStrategy.get(),
                maxAge.value(), retention.value(), triValue(background), triValue(prefetch));
        Supplier<AppSettings.Cache> cacheDraft = () -> {
            boolean always = chosenStrategy.get() == RefreshStrategy.ALWAYS_CHECK_VERSION;
            return new AppSettings.Cache(always ? java.time.Duration.ZERO : maxAge.value(),
                    always || chosenStrategy.get() == RefreshStrategy.TIME_BASED_WITH_VERSION_CHECK, retention.value(),
                    new com.aresstack.spaceharvester.application.configuration.ChangeLogSettings(changeLog.value(),
                            ON.equals(showAfterUpdate.getSelectedItem())));
        };
        Supplier<SyncSettings> syncDraft = () -> new SyncSettings(ON.equals(events.getSelectedItem()),
                changeSearch.value(), sync.spaces(), ON.equals(beforeSearch.getSelectedItem()), retention.value(),
                ON.equals(catchUp.getSelectedItem()), chosenMode.get(), inventory.value(), sync.sources(),
                ON.equals(background.getSelectedItem()), (Integer) parallel.getValue());
        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(wrapped(global ? "Gilt für alle Quellen, soweit eine Quelle unter Wissensquellen › Synchronisierung "
                + "nichts anderes festlegt. Die Suchbeschaffung folgt den Suchoptionen; Leserechte prüft der "
                + "Core bei jedem Abruf. Ein vollständiger Abgleich von Hand ist der Kreispfeil am Space."
                : "Gilt nur für diese Quelle; „Wie global“ nimmt den gemeinsamen Wert aller Quellen (Knopf „Alle "
                + "Quellen …“ bzw. Einstellungen › Cache). Suchbeschaffung und Hintergrundfüllung sind unabhängig. Ein "
                + "vollständiger Abgleich von Hand ist der Kreispfeil am Space."), BorderLayout.NORTH);
        body.add(rows, BorderLayout.CENTER);
        Shell shell = new Shell(parent, global ? SYNC_ALL_TITLE : SYNC_RULES_TITLE, body);
        shell.live();
        shell.onSaveFile(() -> {
            List<String> problems = new ArrayList<>();
            for (DurationField field : List.of(changeSearch, inventory)) {
                java.time.Duration value = field.value();
                if (value != null && value.compareTo(SyncSettings.MIN_INTERVAL) < 0) {
                    problems.add("Abstände betragen mindestens eine Minute; „" + none + "“ schaltet die Suche ab.");
                    break;
                }
            }
            if (global) {
                java.time.Duration age = maxAge.value();
                if (chosenStrategy.get() != RefreshStrategy.ALWAYS_CHECK_VERSION
                        && (age.isZero() || age.compareTo(java.time.Duration.ofDays(365)) > 0)) {
                    problems.add("Die Frist ist mehr als 0 und höchstens 365 Tage.");
                }
                if (changeLog.value() != null && changeLog.value().isZero()) {
                    problems.add("Die Aufbewahrung des Änderungsprotokolls ist mehr als 0; „" + UNLIMITED
                            + "“ behält alles.");
                }
            } else {
                RefreshStrategy strategy = chosenStrategy.get();
                boolean timed = strategy != null ? strategy != RefreshStrategy.ALWAYS_CHECK_VERSION
                        : !cache.maxAge().isZero();
                java.time.Duration age = maxAge.value() != null ? maxAge.value() : cache.maxAge();
                if (timed && age.isZero()) {
                    problems.add("Die zeitbasierte Aktualisierung braucht eine Frist.");
                } else if (age.compareTo(java.time.Duration.ofDays(365)) > 0) {
                    problems.add("Die Frist ist höchstens 365 Tage.");
                }
            }
            return problems;
        }, () -> {
            ConfigFileEditor editor = new ConfigFileEditor(context.loader());
            String text = Files.isRegularFile(context.configFile())
                    ? Files.readString(context.configFile(), StandardCharsets.UTF_8) : "";
            ConfigFileEditor.Draft written;
            if (global) {
                SyncSettings next = syncDraft.get();
                written = editor.withCache(context.configFile(), new ConfigFileEditor.Draft(text, null),
                        cacheDraft.get());
                written = editor.withBackground(context.configFile(), new ConfigFileEditor.Draft(written.text(), null),
                        next.backgroundFill(), next.backgroundParallelism());
                written = editor.withSync(context.configFile(), new ConfigFileEditor.Draft(written.text(), null), next);
            } else {
                written = editor.withSyncRule(context.configFile(), new ConfigFileEditor.Draft(text, null), sourceId,
                        draft.get());
            }
            editor.save(context.configFile(), written, !editor.fileHasPlaintextSecret(context.configFile()));
        }, () -> global ? cache.equals(cacheDraft.get()) && sync.equals(syncDraft.get()) : current.equals(draft.get()),
                context, saved);
        return shell;
    }

    static final String PRESET_TITLE = "Voreinstellung";
    static final String CUSTOM_PRESET = "Benutzerdefiniert";

    /**
     * Auswahl „Vollständig“, „Selektiv“ oder „Benutzerdefiniert“: Eine Voreinstellung setzt Betriebsart,
     * Hintergrundfüllung und „Suchtreffer nachladen“ ausdrücklich; jede Änderung an diesen Schaltern zeigt wieder, welcher
     * Voreinstellung die wirksamen Werte entsprechen.
     */
    private static JComboBox<String> presetChoice(JComboBox<String> mode, JComboBox<String> background,
                                                  JComboBox<String> prefetch, SyncSettings global) {
        JComboBox<String> preset = Comic.combo();
        preset.setName(PRESET_TITLE);
        for (SyncPreset value : SyncPreset.values()) {
            preset.addItem(value.label());
        }
        preset.addItem(CUSTOM_PRESET);
        boolean[] adjusting = {false};
        Runnable show = () -> {
            SyncMode effectiveMode = switch ((String) mode.getSelectedItem()) {
                case CATALOG_ONLY -> SyncMode.CATALOG_ONLY;
                case SYNC_CACHE -> SyncMode.SYNC_CACHE;
                case FULL -> SyncMode.FULL;
                default -> global.mode();
            };
            Boolean fill = triValue(background);
            Boolean hits = triValue(prefetch);
            String label = SyncPreset.of(effectiveMode, fill == null ? global.backgroundFill() : fill,
                    hits == null ? SearchSettings.DEFAULT.prefetchHits() : hits)
                    .map(SyncPreset::label).orElse(CUSTOM_PRESET);
            adjusting[0] = true;
            try {
                preset.setSelectedItem(label);
            } finally {
                adjusting[0] = false;
            }
        };
        preset.addActionListener(e -> {
            if (adjusting[0]) {
                return;
            }
            for (SyncPreset value : SyncPreset.values()) {
                if (value.label().equals(preset.getSelectedItem())) {
                    SourceSyncOverride applied = value.applyTo(SourceSyncOverride.NONE);
                    mode.setSelectedItem(modeLabel(applied.mode()));
                    background.setSelectedItem(applied.backgroundFill() ? ON : OFF);
                    prefetch.setSelectedItem(applied.prefetchHits() ? ON : OFF);
                }
            }
            show.run();
        });
        for (JComboBox<String> box : List.of(mode, background, prefetch)) {
            box.addActionListener(e -> show.run());
        }
        show.run();
        return preset;
    }

    private static JComboBox<String> onOff(boolean value) {
        return choice(value ? ON : OFF, ON, OFF);
    }

    private static String onOffLabel(boolean value) {
        return value ? ON : OFF;
    }

    private static JComboBox<String> choice(String selected, String... items) {
        JComboBox<String> box = Comic.combo();
        for (String item : items) {
            box.addItem(item);
        }
        box.setSelectedItem(selected);
        return box;
    }

    private static JComboBox<String> tri(Boolean value) {
        return choice(value == null ? AS_GLOBAL : value ? ON : OFF, AS_GLOBAL, ON, OFF);
    }

    private static Boolean triValue(JComboBox<String> box) {
        Object chosen = box.getSelectedItem();
        return ON.equals(chosen) ? Boolean.TRUE : OFF.equals(chosen) ? Boolean.FALSE : null;
    }

    /** Leer heißt „wie global“; sonst eine Dauer wie in {@link #duration}. */
    private static java.time.Duration optional(String text) {
        return text == null || text.isBlank() ? null : duration(text);
    }

    /** Eine Dauer wie 0, 45s, 30m, 6h oder 1d; {@code null}, wenn sie so nicht lesbar ist. */
    static java.time.Duration duration(String text) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,6})\\s*([smhd]?)")
                .matcher(text == null ? "" : text.strip().toLowerCase(java.util.Locale.ROOT));
        if (!m.matches()) {
            return null;
        }
        long amount = Long.parseLong(m.group(1));
        return switch (m.group(2)) {
            case "m" -> java.time.Duration.ofMinutes(amount);
            case "h" -> java.time.Duration.ofHours(amount);
            case "d" -> java.time.Duration.ofDays(amount);
            default -> java.time.Duration.ofSeconds(amount);
        };
    }

    /** Eine Zahl sind Tage; sonst eine Dauer wie 12h oder 36h. */
    static java.time.Duration days(String text) {
        String value = text == null ? "" : text.strip();
        return value.matches("\\d{1,5}") ? java.time.Duration.ofDays(Long.parseLong(value)) : duration(value);
    }

    private static JCheckBox checkbox(String text, boolean selected) {
        JCheckBox box = Comic.checkBox(text);
        box.setSelected(selected);
        return box;
    }

    // ------------------------------------------------------------------ Proxy

    /**
     * Proxy für alle Quellen ({@code space-harvester.network.proxy}): Modus, Felder, „Proxy auflösen“ und die
     * Ausnahmen unter „Erweitert“. Geöffnet von einer Quelle aus wird zu ihrer Adresse aufgelöst, sonst zur ersten
     * Confluence-Quelle.
     */
    static Shell proxy(Component parent, AppContext context, String target, Runnable saved) {
        ProxySettings currentProxy = context.settings() != null ? context.settings().proxy()
                : context.loader().defaultProxy();
        ProxyDraft current = ProxyDraft.of(currentProxy);
        JComboBox<String> mode = Comic.combo();
        PROXY_MODES.forEach(m -> mode.addItem(proxyLabel(m)));
        mode.setSelectedItem(proxyLabel(current.mode()));
        JTextField pacUrl = Comic.field(32);
        pacUrl.setText(current.pacUrl() == null ? "" : current.pacUrl());
        JTextField host = Comic.field(24);
        host.setText(current.proxyHost() == null ? "" : current.proxyHost());
        JTextField port = Comic.field(6);
        port.setText(current.proxyPort() == null ? "" : current.proxyPort());
        JTextField address = Comic.field(32);
        address.setText(target != null ? target : defaultTarget(context));
        JTextField user = Comic.field(24);
        user.setText(current.proxyUser() == null ? "" : current.proxyUser());
        JPasswordField password = new JPasswordField(24);
        Comic.style(password);
        PasswordReveal.install(password);
        JTextArea script = Comic.code();
        script.setEditable(true);
        script.setRows(5);
        script.setText(current.pacDiscoveryScript() == null ? "" : current.pacDiscoveryScript());
        HostListEditor exceptions = new HostListEditor();
        exceptions.hosts(current.nonProxyHosts());
        ComposerButton advanced = Comic.button(Glyph.EXPAND, "Erweitert", "Proxy-Ausnahmen anzeigen");
        boolean[] open = {false};
        ComposerButton resolve = Comic.button("Proxy auflösen",
                "Route zur Adresse mit diesen Einstellungen bestimmen, ohne etwas zu speichern");
        JTextArea log = Comic.code();
        log.setRows(5);
        Supplier<ProxySettings.Mode> chosen = () -> PROXY_MODES.get(Math.max(0, mode.getSelectedIndex()));
        Supplier<ProxyDraft> draft = () -> new ProxyDraft(chosen.get(), pacUrl.getText(), host.getText(),
                port.getText(), exceptions.hosts(), currentProxy.resolveTimeout(), currentProxy.cacheTtl(),
                currentProxy.failureTtl(), user.getText(), script.getText());

        Rows rows = new Rows();
        rows.add("Proxy", mode, "Standard unter Windows: PAC-Adresse der Interneteinstellungen per PowerShell");
        rows.add("PAC-Adresse", pacUrl, "z. B. http://proxy.example.org/proxy.pac");
        rows.add("Proxy-Host", host, null);
        rows.add("Proxy-Port", port, "1 bis 65535, z. B. 8080");
        JPanel advancedRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        advancedRow.setOpaque(false);
        advancedRow.add(advanced);
        rows.add("", advancedRow, null);
        rows.add("Proxy-Benutzer", user, "Nur wenn der Proxy eine Anmeldung verlangt (BASIC); sonst leer lassen");
        rows.add("Proxy-Passwort", password, null);
        rows.add("Proxy-Ausnahmen", exceptions, "Diese Hosts werden direkt und nicht über den Proxy angesprochen.");
        JComponent scriptScroll = Comic.scroll(script);
        scriptScroll.setPreferredSize(new Dimension(480, 100));
        rows.add("PAC-Skript", scriptScroll, "Eigenes Skript, das die PAC-Adresse ausgibt; leer für das eingebaute");
        rows.add("Testadresse", row(address, resolve), "Nur für „Proxy auflösen“; wird nicht gespeichert");
        JComponent logScroll = Comic.scroll(log);
        logScroll.setPreferredSize(new Dimension(480, 100));
        rows.add("Diagnose", logScroll, null);
        Runnable visibility = () -> {
            ProxySettings.Mode m = chosen.get();
            rows.visible(pacUrl, m == ProxySettings.Mode.PAC_URL_MANUAL);
            rows.visible(host, m == ProxySettings.Mode.MANUAL_PROXY);
            rows.visible(port, m == ProxySettings.Mode.MANUAL_PROXY);
            rows.visible(advancedRow, m != ProxySettings.Mode.DISABLED);
            rows.visible(exceptions, open[0] && m != ProxySettings.Mode.DISABLED);
            rows.visible(scriptScroll, open[0] && ProxyDraft.scriptable(m));
            rows.label(scriptScroll, m == ProxySettings.Mode.PAC_URL_WSCRIPT ? "VBScript" : "PowerShell-Skript");
            rows.visible(user, m != ProxySettings.Mode.DISABLED);
            String name = user.getText().strip();
            rows.visible(password, m != ProxySettings.Mode.DISABLED && !name.isEmpty());
            rows.hint(password, context.proxyPasswordAvailable(name)
                    ? "Gespeichert; leer lassen, um es zu behalten" : context.proxyVault().available()
                    ? "Wird verschlüsselt im Tresor abgelegt, nie in der Datei" : "Gilt bis zum Schließen der App");
            int count = exceptions.count();
            advanced.setIcon(open[0] ? Glyph.COLLAPSE : Glyph.EXPAND);
            advanced.setText("Erweitert" + (count == 0 ? ""
                    : " (" + Texts.count(count, "Proxy-Ausnahme", "Proxy-Ausnahmen") + ")"));
            rows.revalidate();
            rows.repaint();
        };
        mode.addActionListener(e -> visibility.run());
        user.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                visibility.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                visibility.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                visibility.run();
            }
        });
        exceptions.onChange(visibility);
        advanced.addActionListener(e -> {
            open[0] = !open[0];
            visibility.run();
        });
        visibility.run();
        resolve.addActionListener(e -> {
            ProxyDraft proxy = draft.get();
            if (!proxy.problems().isEmpty()) {
                log.setText(String.join("\n", proxy.problems()));
                return;
            }
            URI uri;
            try {
                uri = URI.create(address.getText().trim());
            } catch (IllegalArgumentException invalid) {
                log.setText("Die Testadresse ist ungültig: " + invalid.getMessage());
                return;
            }
            log.setText("Route zu " + uri + " wird bestimmt …");
            resolve.setEnabled(false);
            Background.run(() -> ProxyRoutes.from(proxy.settings()).diagnose(uri), lines -> {
                resolve.setEnabled(true);
                log.setText(String.join("\n", lines));
                log.setCaretPosition(0);
            }, error -> {
                resolve.setEnabled(true);
                log.setText("Der Proxy lässt sich so nicht verwenden: " + (error instanceof
                        InvalidNetworkConfigurationException invalid ? String.join("; ", invalid.problems())
                        : error.getMessage()));
            });
        });

        JPanel body = new JPanel(new BorderLayout(0, 10));
        body.setOpaque(false);
        body.add(Comic.note("Diese Einstellungen gelten für alle Quellen (space-harvester.network.proxy)."),
                BorderLayout.NORTH);
        body.add(rows, BorderLayout.CENTER);
        Shell shell = new Shell(parent, "Proxy für alle Quellen", body);
        shell.onSaveFile(() -> draft.get().problems(), () -> {
            ProxyDraft proxy = draft.get();
            ConfigFileEditor editor = new ConfigFileEditor(context.loader());
            String text = Files.isRegularFile(context.configFile())
                    ? Files.readString(context.configFile(), StandardCharsets.UTF_8) : "";
            ConfigFileEditor.Draft written = editor.withProxy(context.configFile(),
                    new ConfigFileEditor.Draft(text, null), proxy);
            storeProxy(context, editor, written, proxy.proxyUser(), password.getPassword());
        }, () -> draft.get().settings().equals(currentProxy) && password.getPassword().length == 0, context, saved);
        return shell;
    }

    /**
     * Schreibt den Proxy in die Datei und das Passwort in den Tresor (ohne Tresor nur in die Sitzung). Scheitert die
     * Datei, kommt der alte Tresoreintrag zurück. Ohne Benutzer fällt ein gespeichertes Passwort weg.
     */
    static void storeProxy(AppContext context, ConfigFileEditor editor, ConfigFileEditor.Draft written,
                           String username, char[] password) throws IOException {
        boolean backup = !editor.fileHasPlaintextSecret(context.configFile());
        SecretVault vault = context.proxyVault();
        try {
            if (username == null) {
                editor.save(context.configFile(), written, backup);
                if (vault.available()) {
                    vault.remove(AppContext.PROXY_KEY);
                }
                context.sessionProxyPassword(null, null);
                return;
            }
            if (password.length == 0) {
                editor.save(context.configFile(), written, backup);
                return;
            }
            if (!vault.available()) {
                editor.save(context.configFile(), written, backup);
                context.sessionProxyPassword(username, password.clone());
                return;
            }
            String stored = vault.raw(AppContext.PROXY_KEY);
            vault.store(AppContext.PROXY_KEY, username, password.clone());
            try {
                editor.save(context.configFile(), written, backup);
            } catch (IOException | RuntimeException e) {
                try {
                    if (stored == null) {
                        vault.remove(AppContext.PROXY_KEY);
                    } else {
                        vault.restore(AppContext.PROXY_KEY, stored);
                    }
                } catch (IOException | RuntimeException restore) {
                    e.addSuppressed(restore);
                }
                throw e;
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    /** Adresse der ersten Confluence-Quelle, sonst die öffentliche Confluence-Hilfe. */
    private static String defaultTarget(AppContext context) {
        if (context.settings() != null) {
            for (AppSettings.SourceEntry entry : context.settings().sources()) {
                if (entry.config().baseUrl() != null) {
                    return entry.config().baseUrl().toString();
                }
            }
        }
        return SourceForm.DEFAULT_URL;
    }

    /** Die wählbaren Modi des Cores in dieser Reihenfolge; die Vorgabe unter Windows zuerst. */
    static final List<ProxySettings.Mode> PROXY_MODES = List.of(ProxySettings.Mode.PAC_URL_POWERSHELL,
            ProxySettings.Mode.PAC_URL_WINDOWS_SETTINGS, ProxySettings.Mode.PAC_URL_WSCRIPT,
            ProxySettings.Mode.WINDOWS_STATIC_PROXY, ProxySettings.Mode.PAC_URL_MANUAL,
            ProxySettings.Mode.MANUAL_PROXY, ProxySettings.Mode.DISABLED);

    static String proxyLabel(ProxySettings.Mode mode) {
        String text = switch (mode) {
            case PAC_URL_POWERSHELL -> "PAC aus den Windows-Einstellungen per PowerShell";
            case PAC_URL_WINDOWS_SETTINGS -> "PAC aus den Windows-Einstellungen per reg.exe";
            case PAC_URL_WSCRIPT -> "PAC aus den Windows-Einstellungen per VBScript";
            case WINDOWS_STATIC_PROXY -> "Fester Proxy aus den Windows-Einstellungen";
            case PAC_URL_MANUAL -> "PAC-Datei von fester Adresse";
            case MANUAL_PROXY -> "Fester Proxy (Host und Port)";
            case DISABLED -> "Ohne Proxy (direkt)";
        };
        return text + " · " + ProxyDraft.name(mode);
    }

    // ------------------------------------------------------------------ Gemeinsames

    /** Die Dialoge zur ersten Confluence-Quelle als Bilder (Sichtprüfung ohne Bildschirm). */
    static void screenshots(AppContext context, java.nio.file.Path directory) {
        if (context.settings() == null) {
            return;
        }
        context.settings().sources().stream().filter(entry -> entry.config().baseUrl() != null).findFirst()
                .ifPresent(entry -> {
                    SourceDraft.Editable editable;
                    try {
                        editable = new ConfigFileEditor(context.loader()).editable(context.configFile(), entry.id());
                    } catch (IOException | RuntimeException e) {
                        return;
                    }
                    Map<String, Shell> shells = new LinkedHashMap<>();
                    shells.put("anmeldung", auth(null, context, editable, id -> { }));
                    shells.put("client-zertifikat", certificate(null, context, editable, id -> { }, List.of()));
                    Shell windows = certificate(null, context, editable, id -> { }, List.of(
                            new CertificateChooser.Entry("angelo", "CN=Angelo Beispiel, O=Firma",
                                    new java.util.Date(4102444800000L), "AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:"
                                    + "89:AB:CD:EF:01", true)));
                    select(windows.body(), WINDOWS_MY);
                    shells.put("client-zertifikat-windows", windows);
                    shells.put("serverzertifikate", trust(null, context, editable, id -> { }));
                    shells.put("serverzertifikate-alle", tls(null, context, () -> { }));
                    shells.put("proxy", proxy(null, context, entry.config().baseUrl().toString(), () -> { }));
                    int n = 1;
                    for (Map.Entry<String, Shell> shell : shells.entrySet()) {
                        JPanel surface = shell.getValue().surface();
                        Dimension size = surface.getPreferredSize();
                        surface.setSize(Math.max(560, size.width), size.height);
                        Screenshots.write(surface, directory.resolve("dialog-" + n++ + "-" + shell.getKey() + ".png"));
                    }
                });
    }

    private static boolean select(java.awt.Container container, String item) {
        for (Component child : container.getComponents()) {
            if (child instanceof JComboBox<?> combo) {
                combo.setSelectedItem(item);
                return true;
            }
            if (child instanceof java.awt.Container nested && select(nested, item)) {
                return true;
            }
        }
        return false;
    }

    /** Ein Hinweis, der in fester Breite umbricht und so auch vor dem ersten Layout seine Höhe kennt. */
    private static JLabel wrapped(String text) {
        JLabel label = new JLabel("<html><div style='width:470px'>" + text + "</div></html>");
        label.setFont(Comic.regular(12.5f));
        label.setForeground(Comic.TEXT);
        return label;
    }

    private static String title(SourceDraft source) {
        return source.title() == null || source.title().isBlank() ? source.id() : source.title();
    }

    private static SourceDraft copy(SourceDraft d, AuthType authType, String username, String variable,
                                    CertificateStoreType certificateType, String certificatePath,
                                    String certificatePasswordVariable, String alias, String thumbprint,
                                    String trustBundle) {
        return new SourceDraft(d.id(), d.type(), d.title(), d.baseUrl(), d.directory(), d.include(), authType,
                username, variable, certificateType, certificatePath, certificatePasswordVariable, alias, thumbprint,
                trustBundle, d.extraOptions(), d.baseUrlType(), d.showInExplorer(), d.includeInGlobalSearch(),
                d.color(), d.legalSource());
    }

    private static JPanel row(JTextField field, ComposerButton button) {
        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        row.add(field, BorderLayout.CENTER);
        row.add(button, BorderLayout.EAST);
        return row;
    }

    private static ComposerButton browse(JTextField target) {
        ComposerButton button = Comic.button("Durchsuchen …", null);
        button.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(target.getText().isBlank() ? null : target.getText());
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            if (chooser.showOpenDialog(button) == JFileChooser.APPROVE_OPTION) {
                target.setText(chooser.getSelectedFile().toPath().toAbsolutePath().toString());
            }
        });
        return button;
    }

    /** Ergebnis von „Speichern“: die geänderte Quelle oder, was fehlt. */
    record Change(SourceDraft source, char[] secret, List<String> problems, KeePassUse keePass) {

        Change(SourceDraft source, char[] secret) {
            this(source, secret, List.of(), null);
        }

        static Change rejected(List<String> problems) {
            return new Change(null, new char[0], List.copyOf(problems), null);
        }
    }

    /** Schreibt den Dateitext im Hintergrund. */
    interface FileChange {
        void write() throws IOException;
    }

    /**
     * Rahmen eines Einstellungsdialogs: Inhalt, Rückmeldung, Abbrechen und Speichern. Ohne Bildschirm prüfbar
     * ({@link #body()}, {@link #save()}); {@link #open()} zeigt ihn modal.
     */
    static final class Shell {

        private final Component parent;
        private final String title;
        private final JPanel body = new JPanel(new BorderLayout(0, 10));
        final Feedback feedback = new Feedback();
        final ComposerButton save = Comic.primary("Speichern", "Übernehmen und die Quellen neu starten");
        final ComposerButton cancel = Comic.button("Abbrechen", null);
        private Runnable action = () -> { };
        private Runnable close = () -> { };
        private Runnable onClose = () -> { };
        /** Siehe {@link #live()}. */
        private boolean live;

        Shell(Component parent, String title, JComponent content) {
            this.parent = parent;
            this.title = title;
            body.setOpaque(false);
            // Der Inhalt scrollt senkrecht, wenn der Bildschirm niedriger ist als das Formular (Dialogs.present kappt
            // das Fenster auf den nutzbaren Bildschirm); Meldung und Knöpfe bleiben außerhalb stehen.
            ScrollColumn column = new ScrollColumn(new BorderLayout());
            column.add(content, BorderLayout.NORTH);
            javax.swing.JScrollPane scroll = Comic.scroll(column);
            scroll.setBorder(javax.swing.BorderFactory.createEmptyBorder());
            scroll.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.getViewport().setOpaque(false);
            scroll.setOpaque(false);
            body.add(scroll, BorderLayout.CENTER);
            body.add(feedback, BorderLayout.SOUTH);
            save.addActionListener(e -> action.run());
            cancel.addActionListener(e -> close.run());
        }

        String title() {
            return title;
        }

        JComponent body() {
            return body;
        }

        void save() {
            action.run();
        }

        void onClose(Runnable listener) {
            this.onClose = listener;
        }

        /** Speichern einer Quelle wie im Assistenten: Datei, Tresor, Sitzung, dann Neu laden. */
        void onSave(Supplier<Change> change, AppContext context, SourceDraft.Editable editing,
                    Consumer<String> saved) {
            action = () -> {
                Change result = change.get();
                if (result.source() == null) {
                    feedback.warning("Bitte prüfen", String.join(" ", result.problems()));
                    return;
                }
                SourceDraft source = result.source();
                char[] value = result.secret();
                KeePassUse keePass = result.keePass();
                char[] session = keePass == null ? new char[0] : keePass.session();
                AppSettings before = context.settings();
                String entryBefore = before == null ? null : before.keePassEntry(source.id());
                boolean entryChanged = keePass != null && !Objects.equals(keePass.entry(), entryBefore);
                // Ein frisch aus KeePass gelesener Wert gilt immer als neu: Er kann rotiert sein, ebenso die Zusatzfelder.
                boolean sessionNew = session.length > 0;
                if (source.equals(editing.draft()) && value.length == 0 && !entryChanged && !sessionNew) {
                    Arrays.fill(session, '\0');
                    finish();
                    return;
                }
                if (!Dialogs.restartAllowed(body, context)) {
                    Arrays.fill(value, '\0');
                    Arrays.fill(session, '\0');
                    return;
                }
                ConfigFileEditor editor = new ConfigFileEditor(context.loader());
                feedback.working("Wird gespeichert …");
                save.setEnabled(false);
                Background.run(() -> {
                    if (!editor.editable(context.configFile(), source.id()).plaintextSecrets().isEmpty()) {
                        throw new IllegalStateException("Der Eintrag enthält ein Geheimnis im Klartext. Bitte über "
                                + "… › „Bearbeiten …“ an der Karte ändern; das Formular legt es sicher ab.");
                    }
                    ConfigFileEditor.Draft written = editor.replace(context.configFile(), source);
                    if (keePass != null && (keePass.entry() != null
                            || written.settings().keePassEntry(source.id()) != null)) {
                        written = editor.withSourceKeePass(context.configFile(), written, source.id(),
                                keePass.entry());
                    }
                    SourceSaving.store(context, editor, editing, source, written, value);
                    return source.id();
                }, id -> {
                    SourceSaving.remember(context, editing, source, session.length > 0 ? session : value);
                    if (keePass != null && keePass.entry() != null && keePass.fields() != null) {
                        // Wie beim Start (AppContext.unlockFromKeePass): Zusatzfelder des Eintrags gelten sofort.
                        context.secrets().keePassFields(id, keePass.fields());
                    } else if (keePass != null && keePass.entry() == null) {
                        // Ohne KeePass gelten auch dessen Zusatzfelder nicht mehr (etwa MM_RequiresLogin=false).
                        context.secrets().keePassFields(id, Map.of());
                    }
                    Arrays.fill(value, '\0');
                    Arrays.fill(session, '\0');
                    finish();
                    context.reload(() -> saved.accept(id));
                }, error -> {
                    Arrays.fill(value, '\0');
                    Arrays.fill(session, '\0');
                    save.setEnabled(true);
                    feedback.problem(error);
                });
            };
        }

        /**
         * Die Einstellung übernimmt der Core zur Laufzeit (ADR 0015, {@link
         * com.aresstack.spaceharvester.app.runtime.AppRuntime#liveChange}): kein Neustart, also keine Rückfrage wegen
         * laufender Aufträge.
         */
        void live() {
            live = true;
        }

        /**
         * Speichern einer Einstellung außerhalb der Quelle (Proxy): erst prüfen, dann schreiben; {@code unchanged}
         * schließt ohne Neustart.
         */
        void onSaveFile(Supplier<List<String>> problems, FileChange change, Supplier<Boolean> unchanged,
                        AppContext context, Runnable saved) {
            action = () -> {
                List<String> missing = problems.get();
                if (!missing.isEmpty()) {
                    feedback.warning("Bitte prüfen", String.join(" ", missing));
                    return;
                }
                if (unchanged.get()) {
                    finish();
                    return;
                }
                if (!live && !Dialogs.restartAllowed(body, context)) {
                    return;
                }
                feedback.working("Wird gespeichert …");
                save.setEnabled(false);
                Background.execute(change::write, () -> {
                    finish();
                    context.reload(saved);
                }, error -> {
                    save.setEnabled(true);
                    feedback.problem(error);
                });
            };
        }

        private void finish() {
            onClose.run();
            close.run();
        }

        /** Inhalt mit Knöpfen, wie er im Fenster steht. */
        private JPanel stack() {
            JPanel stack = new JPanel(new BorderLayout(0, 12));
            stack.setOpaque(false);
            stack.add(body, BorderLayout.CENTER);
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            buttons.setOpaque(false);
            buttons.add(cancel);
            buttons.add(save);
            stack.add(buttons, BorderLayout.SOUTH);
            return stack;
        }

        /** Das ganze Fenster ohne Bildschirm, z. B. für Screenshots. */
        JPanel surface() {
            return Dialogs.surface(title, stack(), () -> { });
        }

        /** Zeigt den Dialog modal (rahmenlos wie die übrigen Dialoge). */
        void open() {
            JDialog dialog = Dialogs.dialog(parent, title);
            close = dialog::dispose;
            Dialogs.frame(dialog, title, stack(), dialog::dispose);
            dialog.getRootPane().setDefaultButton(save);
            dialog.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosed(java.awt.event.WindowEvent e) {
                    onClose.run();
                }
            });
            Dialogs.present(dialog, new Dimension(560, 0));
        }
    }

    /** Beschriftung, Feld und graue Hinweiszeile je Zeile; Zeilen lassen sich ausblenden. */
    public static final class Rows extends JPanel {

        private record Row(JLabel label, JComponent field, javax.swing.text.JTextComponent hint) {
        }

        private final List<Row> rows = new ArrayList<>();
        /** Abstand zwischen zwei Zeilen; negativ: wie bisher eine Hinweiszeile je Feld, auch eine leere. */
        private final int rowGap;

        public Rows() {
            this(-1);
        }

        /**
         * Zeilen mit gleichem Abstand {@code rowGap}: Ein Hinweis steht eng unter seinem Feld, ein Feld ohne Hinweis
         * bekommt keine leere Hinweiszeile (UX-Manager 03.12.2026, Steckbrief).
         */
        public Rows(int rowGap) {
            super(new GridBagLayout());
            setOpaque(false);
            this.rowGap = rowGap;
        }

        private boolean compact() {
            return rowGap >= 0;
        }

        public void add(String text, JComponent field, String hint) {
            int y = rows.size() * 2;
            JLabel label = Comic.formLabel(text);
            GridBagConstraints left = new GridBagConstraints();
            left.gridx = 0;
            left.gridy = y;
            left.anchor = GridBagConstraints.WEST;
            int top = compact() ? (rows.isEmpty() ? 0 : rowGap) : 4;
            left.insets = new Insets(top, 0, 0, 14);
            add(label, left);
            GridBagConstraints right = new GridBagConstraints();
            right.gridx = 1;
            right.gridy = y;
            right.weightx = 1;
            right.anchor = GridBagConstraints.WEST;
            // Eingaben (Textfeld, Auswahl, Feld mit ▼) füllen die Spalte und beginnen an derselben Kante; ein
            // einzelner Knopf behält seine Breite.
            right.fill = field instanceof javax.swing.AbstractButton ? GridBagConstraints.NONE
                    : GridBagConstraints.HORIZONTAL;
            // Eine FlowLayout-Zeile beginnt mit ihrem Abstand; zurückgenommen steht sie bündig mit den Feldern.
            int lead = field instanceof JPanel panel && panel.getLayout() instanceof java.awt.FlowLayout flow
                    && flow.getAlignment() == java.awt.FlowLayout.LEFT ? flow.getHgap() : 0;
            right.insets = new Insets(top, -lead, 0, 0);
            add(field, right);
            // Hinweise brechen um statt mit „…“ abgeschnitten zu werden.
            javax.swing.JTextArea hintLabel = Comic.hint(hint == null ? " " : hint);
            GridBagConstraints below = new GridBagConstraints();
            below.gridx = 1;
            below.gridy = y + 1;
            below.weightx = 1;
            below.anchor = GridBagConstraints.WEST;
            below.fill = GridBagConstraints.HORIZONTAL;
            below.insets = new Insets(1, 2 - lead, 0, 0);
            add(hintLabel, below);
            hintLabel.setVisible(!compact() || hint != null && !hint.isBlank());
            rows.add(new Row(label, field, hintLabel));
        }

        /**
         * Eine Zeile über beide Spalten, linksbündig, etwa die aufklappbare Überschrift „▸ Erweitert“; ein- und
         * ausblenden wie {@link #add}.
         */
        void wide(JComponent field) {
            int y = rows.size() * 2;
            GridBagConstraints all = new GridBagConstraints();
            all.gridx = 0;
            all.gridy = y;
            all.gridwidth = 2;
            all.anchor = GridBagConstraints.WEST;
            all.insets = new Insets(10, 0, 2, 0);
            add(field, all);
            JLabel none = new JLabel();
            rows.add(new Row(none, field, Comic.hint("")));
        }

        private Row find(JComponent field) {
            for (Row row : rows) {
                if (row.field() == field || row.field() instanceof JPanel panel && panel.getComponentCount() > 0
                        && panel.getComponent(0) == field) {
                    return row;
                }
            }
            throw new IllegalArgumentException("Keine Zeile für " + field);
        }

        void visible(JComponent field, boolean visible) {
            Row row = find(field);
            row.label().setVisible(visible);
            row.field().setVisible(visible);
            row.hint().setVisible(visible && (!compact() || !row.hint().getText().isBlank()));
        }

        boolean shows(JComponent field) {
            return find(field).field().isVisible();
        }

        void label(JComponent field, String text) {
            find(field).label().setText(text);
        }

        void hint(JComponent field, String text) {
            Row row = find(field);
            row.hint().setText(text);
            if (compact()) {
                row.hint().setVisible(row.field().isVisible() && text != null && !text.isBlank());
            }
        }

        String hint(JComponent field) {
            return find(field).hint().getText();
        }
    }
}
