package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.controls.PasswordReveal;
import com.aresstack.enterpriseai.ui.comic.control.ComposerButton;
import com.aresstack.spaceharvester.app.runtime.AppRuntime;
import com.aresstack.spaceharvester.app.settings.AiDraft;
import com.aresstack.spaceharvester.app.settings.AppSettings;
import com.aresstack.spaceharvester.app.settings.AuthMode;
import com.aresstack.spaceharvester.app.settings.ConfigFileEditor;
import com.aresstack.spaceharvester.app.settings.SecretVault;
import com.aresstack.spaceharvester.app.settings.SourceDraft;
import com.aresstack.spaceharvester.app.settings.WindowsLogin;
import com.aresstack.spaceharvester.app.ui.controls.HelpButton;
import com.aresstack.spaceharvester.app.settings.SourceFieldSpec;
import com.aresstack.spaceharvester.app.settings.SourceFields;
import com.aresstack.spaceharvester.application.sources.SourceDefaults;
import com.aresstack.spaceharvester.application.sources.SourceType;
import com.aresstack.spaceharvester.app.settings.TrustStores;
import com.aresstack.spaceharvester.source.SourceSettingsConfig;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Formular einer Wissensquelle auf einer Seite, zum Hinzufügen und zum Bearbeiten, in der Wissensquellenverwaltung wie
 * im Einrichtungsassistenten: Quelle (Art und Adresse zuerst, Anzeigename und technische Kennung werden daraus
 * vorgeschlagen), Anmeldung, Client-Zertifikat und Serverzertifikate dieser Quelle sowie die Freigabe für den
 * KI-Dienst. Confluence und Ordner haben ihre eigenen Zeilen; jede andere Art zeigt die Felder ihres Typs
 * ({@link SourceFieldsEditor}, wie im Enterprise AI Client), die Anmeldearten des Typs und Zertifikate nur bei Typen
 * mit TLS. Proxy und Netzwerk gelten für alle Quellen und stehen nicht hier, sondern unter Einstellungen › Netzwerk.
 * Ohne eigene Adresse gilt die öffentliche Confluence-Hilfe von Atlassian. Fehlende Angaben stehen direkt unter dem
 * Feld.
 *
 * <p>Passwort und Token kommen nie in die Datei, dort steht nur der Platzhalter {@code ${NAME}}. Den Wert legt die
 * App im {@link SecretVault} ab (unter Windows mit DPAPI verschlüsselt) und setzt ihn beim Start selbst. „Verbindung
 * testen“ nutzt genau die Eingaben mit einem eigenen Harvester in einem leeren Arbeitsordner, bevor etwas gespeichert
 * ist.
 */
final class SourceForm {

    private static final String CONFLUENCE = "Confluence (Data Center/Server)";
    private static final String FILES = "Lokale Dateien (Ordner)";
    private static final String PAT = "Personal Access Token";
    private static final String BASIC = "Benutzer und Passwort";
    private static final String NONE = "Ohne Anmeldung";
    static final String WINDOWS_LOGIN = "Windows-Anmeldung";
    private static final String NO_CERTIFICATE = "Kein Client-Zertifikat";
    private static final String WINDOWS_MY = "Windows-Zertifikatsspeicher (CurrentUser\\My)";
    private static final String PKCS12 = "PKCS#12-Datei (.p12/.pfx)";
    /** Kein eigenes Bundle: das Vertrauen aller Quellen ({@code space-harvester.network.tls}, #189). */
    static final String NETWORK_TRUST = "Wie für alle Quellen";
    /** Öffentliche Confluence-Instanz (Atlassian-Dokumentation), lesbar ohne Anmeldung: Vorgabe zum Ausprobieren. */
    static final String DEFAULT_URL = "https://confluence.atlassian.com";
    static final String DEFAULT_TITLE = "Confluence-Hilfe (Atlassian)";

    private final AppContext context;
    private final ConfigFileEditor editor;
    private final JPanel root = new JPanel(new BorderLayout(0, 10));
    final Feedback feedback = new Feedback();

    final JComboBox<String> kind = Comic.combo();
    final JTextField id = Comic.field(24);
    /** Leer mit grauem Vorschlag (aus Adresse oder Ordner); leer gespeichert gilt der Vorschlag. */
    final PlaceholderField title = new PlaceholderField(24, "");
    /**
     * Farbe der Trefferzeilen dieser Quelle in der Suche (Angelo, 30.11.2026); ohne eigene Wahl automatisch nach Art
     * und Stellung unter den Quellen derselben Art.
     */
    final SourceColorField color = new SourceColorField(this::automaticColor);
    /** „Erweitert“ am Ende: Kennung und Zertifikate, die automatisch gesetzt sind und selten jemand ändert. */
    final javax.swing.JButton sourceAdvanced = Comic.disclosure("Erweitert",
            "Technische Kennung und Serverzertifikate; alles ist automatisch gesetzt");
    private boolean sourceAdvancedOpen;
    final PlaceholderField baseUrl = new PlaceholderField(32, DEFAULT_URL);
    final JTextField directory = Comic.field(32);
    final JTextField include = Comic.field(24);
    final JCheckBox includeEnabled = Comic.checkBox("Dateifilter aktivieren");
    /** Woher Benutzer und Passwort bzw. Token kommen: KeePass-Eintrag oder Manuell (Tresor), wie beim KI-Dienst. */
    final JComboBox<String> origin = Comic.combo();
    final JComboBox<String> keePassEntry = Comic.combo();
    final ComposerButton pairKeePass = Comic.button(PAIR_TEXT, "KeePass zeigt einen Code, den du hier einträgst; "
            + "einmal gekoppelt gilt es für alle Quellen und den KI-Dienst");
    private static final String PAIR_TEXT = "Mit KeePass koppeln …";
    /** Zuletzt gelesene Einträge (ohne Geheimnisse), um einen passenden zur Adresse vorzuschlagen. */
    private List<com.aresstack.enterpriseai.adyton.VaultEntry> keePassEntries = List.of();
    /** Auswahl des Eintrags mit dem Koppeln-/Neu-laden-Knopf rechts IM Feld (InputFrame). */
    private final JPanel keePassRow = Comic.fieldWithButton(keePassEntry, pairKeePass);
    /** Passwort bzw. Token aus dem gewählten Eintrag, nur im Speicher; {@code null}, solange nichts gelesen ist. */
    private char[] keePassSecret;
    /** Ob das Feld Passwort/Token gerade den Wert aus KeePass zeigt (maskiert, schreibgeschützt, zählt nicht als Eingabe). */
    private boolean secretFromKeePass;
    /** Benutzer des gelesenen Eintrags ("" ohne Benutzer); {@code null}: keiner gelesen. */
    private String keePassUser;
    /** Zusatzfelder des gelesenen KeePass-Eintrags (etwa {@code MM_RequiresLogin}), nie Benutzer oder Passwort. */
    private java.util.Map<String, String> keePassFields;
    /** Adresse des gelesenen Eintrags ("" ohne Adresse); {@code null}: keiner gelesen. Leeres Adressfeld = sie gilt. */
    private String keePassUrl;
    /** Der automatisch vorgeschlagene Eintrag, solange niemand von Hand gewählt hat. */
    private String suggestedEntry;
    private boolean suggesting;
    private String keePassStatus = "";
    final JComboBox<String> auth = Comic.combo();
    final JTextField username = Comic.field(24);
    final JTextField variable = Comic.field(24);
    final JPasswordField sessionValue = new JPasswordField(24);
    final JComboBox<String> certificate = Comic.combo();
    final JTextField thumbprint = Comic.field(32);
    final JTextField alias = Comic.field(24);
    final JTextField certificatePath = Comic.field(32);
    final JTextField certificatePasswordVariable = Comic.field(24);
    final JComboBox<String> trust = Comic.combo();
    final ComposerButton chooseCertificate = Comic.button("Wählen …",
            "Aus dem Windows-Zertifikatsspeicher wählen (nur öffentliche Zertifikate, keine Schlüssel)");
    /** Freigabe für den KI-Dienst ({@code space-harvester.ai.external-processing-sources}); Vorgabe aus. */
    final JCheckBox release = Comic.checkBox("Inhalte dieser Quelle dürfen an den KI-Dienst gehen");
    /** Was beim Speichern wohin kommt (Datei, Tresor, Sicherung); unter „Erweitert“. */
    final JTextArea notes = Comic.wrapped("", Comic.TEXT, 12.5f);
    private final Form form = new Form();
    /** Anfang der Meldung, wenn eine entfernte Quelle dieser ID noch gelöscht wird (Fundstelle 22). */
    static final String REMOVAL_PENDING = "Die Quelle mit der ID ";
    /** Der gelbe Hinweis unter der Kennung; das Wort {@link #REMOVAL_LINK} öffnet den Auftrag. */
    static final String REMOVAL_HINT = "Diese Kennung wird noch entfernt; Fortschritt unter Aufträge.";
    /** Das Link-Wort in {@link #REMOVAL_HINT}. */
    static final String REMOVAL_LINK = "Aufträge";
    /** Der Auftrag, der die Daten der entfernten Quelle dieser ID löscht; sonst {@code null}. */
    private String removalJob;
    private final JLabel loginSection = Form.section("Anmeldung");
    private final JLabel sourceSection = Form.section("Quelle");
    private final JLabel aiSection = Form.section("KI-Dienst");
    /** Ob die KI-Freigabe unter „Erweitert“ steht (kein KI-Dienst eingetragen). */
    private boolean releaseAdvanced;
    /** Die Felder des Typs bei Arten ohne eigenes Formular. */
    final SourceFieldsEditor fields;
    /** Anzeigename im Auswahlfeld → Typ des Core; Confluence und Ordner behalten ihr eigenes Formular. */
    private final Map<String, SourceType> types = new java.util.LinkedHashMap<>();
    private final JLabel trustSection = Form.section("Serverzertifikate");

    final ComposerButton test = Comic.button("Verbindung testen", "Spaces live laden, bevor gespeichert wird");
    final ComposerButton save = Comic.primary("Speichern", "Quelle in die Konfigurationsdatei schreiben und neu laden");
    final ComposerButton cancel = Comic.button("Abbrechen", null);

    private final SourceDraft.Editable editing;
    private String suggestedVariable;
    private String suggestedId = "";
    private String suggestedTitle = "";
    private boolean authChosen;
    /** Ob „Zugangsdaten beziehen über“ von Hand gewählt wurde; sonst gilt beim Anlegen die Vorgabe des Quellentyps. */
    private boolean originChosen;
    /** Die Auswahl wird gerade vom Formular selbst gesetzt, nicht von Hand. */
    private boolean adjustingOrigin;
    /** Ob die Anmeldeart bei KeePass von Hand gewählt wurde; dann belegt ein gelesener Eintrag sie nicht mehr vor. */
    private boolean authPickedInKeePass;
    private boolean deriving;
    private Runnable close = () -> { };
    private Consumer<String> saved = ignored -> { };

    SourceForm(AppContext context) {
        this(context, null);
    }

    /** @param editing bestehender Eintrag zum Bearbeiten oder {@code null} für eine neue Quelle */
    SourceForm(AppContext context, SourceDraft.Editable editing) {
        this.context = context;
        this.editing = editing;
        this.editor = new ConfigFileEditor(context.loader());
        root.setOpaque(false);
        Comic.style(sessionValue);
        PasswordReveal.install(sessionValue);

        for (SourceType type : context.sourceTypes()) {
            String label = label(type);
            types.put(label, type);
            kind.addItem(label);
        }
        certificate.addItem(NO_CERTIFICATE);
        certificate.addItem(WINDOWS_MY);
        certificate.addItem(PKCS12);
        trust.addItem(NETWORK_TRUST);
        AppSettings settings = context.settings();
        if (settings != null) {
            settings.trustStores().keySet().stream().sorted().forEach(trust::addItem);
        }
        include.setText(com.aresstack.spaceharvester.application.sources.LocalFileFilter.DEFAULT_PATTERNS);
        include.setEnabled(false);
        includeEnabled.addItemListener(e -> include.setEnabled(includeEnabled.isSelected()));
        kind.addActionListener(e -> {
            color.refresh();
            loadFields();
            refreshAuth();
            if (keePassChosen() && !authPickedInKeePass) {
                // Der neue Typ setzt die Anmeldeart zurück; bei KeePass belegt sie weiter der gelesene Eintrag vor.
                deriveAuthFromKeePass(keePassUser);
            }
            updateVisibility();
            derive();
        });
        origin.addItem(AiSettingsPanel.KEEPASS);
        origin.addItem(AiSettingsPanel.MANUAL);
        origin.setSelectedItem(editing != null
                ? (settings != null && settings.keePassEntry(editing.draft().id()) != null
                        ? AiSettingsPanel.KEEPASS : AiSettingsPanel.MANUAL)
                : standardOrigin());
        keePassEntry.setEditable(true);
        String knownEntry = editing != null && settings != null ? settings.keePassEntry(editing.draft().id()) : null;
        if (knownEntry != null) {
            keePassEntry.addItem(knownEntry);
            keePassEntry.setSelectedItem(knownEntry);
        }
        origin.addActionListener(e -> {
            originChosen |= !adjustingOrigin;
            if (windowsLogin()) {
                auth.setSelectedItem(NONE);
            }
            if (keePassChosen() && !authPickedInKeePass) {
                deriveAuthFromKeePass(keePassUser);
            }
            updateVisibility();
            derive(); // Adresse und Vorschläge: mit KeePass aus dem Eintrag, sonst aus dem Feld
            if (keePassChosen() && context.keePass().paired()) {
                loadKeePassEntries(false);
            }
        });
        pairKeePass.addActionListener(e -> loadKeePassEntries(true));
        keePassEntry.addActionListener(e -> {
            if (!suggesting) {
                suggestedEntry = null;
                // Ein von Hand gewählter Eintrag belegt die Anmeldeart wieder vor.
                authPickedInKeePass = false;
            }
            readKeePassEntry();
        });
        auth.addActionListener(e -> {
            authChosen |= !deriving;
            if (!deriving && AiSettingsPanel.KEEPASS.equals(origin.getSelectedItem())) {
                authPickedInKeePass = true;
                if (BASIC.equals(auth.getSelectedItem()) && keePassUser != null && !keePassUser.isBlank()
                        && username.getText().isBlank()) {
                    // Von Hand auf Benutzer und Passwort: der Benutzer kommt aus dem gelesenen Eintrag.
                    username.setText(keePassUser.strip());
                }
            }
            suggestVariable();
            updateVisibility();
        });
        certificate.addActionListener(e -> updateVisibility());

        // Reihenfolge nach Entscheidung (Angelo, 09.11.): erst die Art, dann woher die Zugangsdaten kommen und der
        // KeePass-Eintrag, daraus die Anmeldung vorbelegt; erst danach Adresse (bei KeePass aus dem Eintrag) und Name.
        form.row("Art", kind);
        form.header(loginSection);
        form.row("Zugangsdaten beziehen über", origin, "KeePass liefert Adresse, Benutzer und Passwort bzw. Token aus "
                + "einem Eintrag; Manuell legt sie im Tresor ab");
        form.row("KeePass-Eintrag", keePassRow, "KeePass muss laufen, mit dem Plugin KeePassRPC");
        form.row("Anmeldung", auth);
        form.row("Benutzer", username);
        form.row("Token", sessionValue, " ");
        // Das Client-Zertifikat gehört zur Anmeldung und steht sichtbar hier, nicht unter „Erweitert“ (Angelo, 09.11.
        // 22:34: dort wird es vergessen).
        form.row("Client-Zertifikat", certificate, "mTLS, zusätzlich zur Anmeldung oder ohne sie");
        form.row("Alias", Comic.fieldWithButton(alias, chooseCertificate), "Zertifikat im Speicher bzw. in der Datei");
        form.row("Fingerabdruck", thumbprint, "Optional, SHA-1 oder SHA-256; prüft zusätzlich (kein Geheimnis)");
        form.row("PKCS#12-Datei", Comic.fieldWithButton(certificatePath, browse(certificatePath, false)), null);
        form.row("Passwort-Platzhalter", certificatePasswordVariable,
                "Java-Property oder Umgebungsvariable mit dem Zertifikatspasswort");
        chooseCertificate.addActionListener(e -> {
            String chosen = CertificateChooser.choose(root, alias.getText().trim());
            if (chosen != null) {
                alias.setText(chosen);
            }
        });

        form.header(sourceSection);
        int mainFields = form.reserve(SourceFieldsEditor.ROWS);
        form.row("Adresse", baseUrl, "Startadresse von Confluence ohne /rest; leer lassen für die Confluence-Hilfe");
        form.row("Ordner", Comic.fieldWithButton(directory, browse(directory, true)), null);
        form.row("Dateifilter", includeEnabled, "Aus: alle Dateien berücksichtigen");
        form.row("Dateien", include, "Muster, durch Komma getrennt");
        form.row("Anzeigename", title, "So heißt die Quelle in der App; leer lassen für den Vorschlag");
        form.row("Farbe in der Suche", color, "Dezenter Hintergrund der Treffer dieser Quelle; ähnliche Quellen "
                + "bekommen automatisch ähnliche Farbtöne");
        onEdit(baseUrl, this::derive);
        onEdit(directory, this::derive);
        onEdit(id, this::suggestVariable);

        // Die Freigabe ist eine Entscheidung, solange ein KI-Dienst da ist; ohne Dienst wirkt sie nicht und steht
        // unter „Erweitert“.
        boolean aiConfigured = settings != null && settings.ai().configured();
        releaseAdvanced = !aiConfigured;
        if (aiConfigured) {
            form.header(aiSection);
            form.row("Freigabe", release, "Vorgabe aus; ohne Freigabe keine Embeddings und kein Reranking für diese "
                    + "Quelle, also keine semantische Suche in ihr");
        }

        // Alles Ableitbare steht eingeklappt unter „Erweitert“ (linksbündig wie im Assistenten): die automatisch
        // vergebene Kennung, der Platzhalter in der Datei, die weiteren Felder des Typs, Client-Zertifikat (Vorgabe
        // keins), Serverzertifikate (Vorgabe wie für alle Quellen) und was Speichern wohin schreibt.
        JPanel sourceToggle = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        sourceToggle.setOpaque(false);
        sourceToggle.add(sourceAdvanced);
        form.wide(sourceToggle, 14);
        form.row("Technische Kennung", id, "Wird automatisch vergeben; nur ändern, wenn nötig");
        form.row("Platzhalter", variable, "Name in der Datei (${NAME}); die App setzt den Wert selbst");
        fields = new SourceFieldsEditor(form, mainFields, form.reserve(SourceFieldsEditor.ROWS), this::derive);
        fields.libraryChooser(key -> "ndv".equals(typeId()) && "startPoints".equals(key),
                this::chooseNdvLibraries);
        fields.shareAdvanced(open -> {
            if (open != sourceAdvancedOpen) {
                sourceAdvanced(open);
            }
        });
        sourceAdvanced.addActionListener(e -> sourceAdvanced(!sourceAdvancedOpen));
        form.header(trustSection);
        form.row("Vertrauen", trust, "Wem die App bei Serverzertifikaten dieser Quelle glaubt; „Wie für alle Quellen“ "
                + "ist unter Einstellungen › Serverzertifikate festgelegt, eigene Truststores unter spring.ssl.bundle");
        if (!aiConfigured) {
            form.header(aiSection);
            form.row("Freigabe", release, "Wirkt erst, wenn unter Einstellungen › KI-Dienst ein Dienst eingetragen "
                    + "ist");
        }
        form.wide(notes, 14);

        sessionValue.getDocument().addDocumentListener(changes(this::renderNotes));

        // Das Formular nimmt die Breite des Fensters ein (Hinweise brechen um); gescrollt wird nur senkrecht.
        Form.Sheet content = new Form.Sheet(form);
        content.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 8));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(test);
        buttons.add(save);
        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.setOpaque(false);
        south.add(feedback, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);
        root.add(Comic.scroll(content), BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);

        test.addActionListener(e -> test(() -> { }));
        save.addActionListener(e -> save());
        cancel.addActionListener(e -> close.run());
        loadFields();
        refreshAuth();
        if (editing != null) {
            prefill(editing.draft());
            color.color(editing.draft().color());
        }
        // Beim Bearbeiten aufgeklappt, wenn die Quelle eigene Zertifikate hat, damit nichts verborgen wirkt.
        sourceAdvanced(editing != null && (editing.draft().certificateType() != null
                || editing.draft().trustBundle() != null));
        derive();
        suggestVariable();
        renderNotes();
        if (keePassChosen()) {
            updateVisibility();
            if (context.keePass().paired()) {
                // Schon gekoppelt: Einträge gleich lesen, ohne erneut zu koppeln.
                loadKeePassEntries(false);
            }
        }
        onEdit(baseUrl, this::suggestKeePassEntry);
    }

    /** Ob die Werte aus KeePass kommen: KeePass gewählt bei einer Art, die eine Anmeldung kennt. */
    boolean keePassChosen() {
        if (!AiSettingsPanel.KEEPASS.equals(origin.getSelectedItem())) {
            return false;
        }
        for (int i = 0; i < auth.getItemCount(); i++) {
            if (!NONE.equals(auth.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** Ob KeePass die Zugangsdaten liefert: KeePass gewählt und eine Anmeldung außer „Ohne Anmeldung“. */
    private boolean keePassLogin() {
        return keePassChosen() && !NONE.equals(auth.getSelectedItem());
    }

    /** Ob KeePass gewählt ist, unabhängig von der Anmeldeart (auch „Ohne Anmeldung“ nutzt die Adresse des Eintrags). */
    private boolean keePassOrigin() {
        return AiSettingsPanel.KEEPASS.equals(origin.getSelectedItem());
    }

    /**
     * Die Adresse des gelesenen KeePass-Eintrags, solange KeePass gewählt ist und der Eintrag eine hat; sonst
     * {@code null}. Sie gilt, wenn das Adressfeld leer bleibt; eine Eingabe im Feld gewinnt immer.
     */
    private String keePassAddress() {
        return keePassOrigin() && keePassUrl != null && !keePassUrl.isBlank() ? keePassUrl : null;
    }

    /** Ob ein KeePass-Eintrag gelesen ist, der keine Adresse hat: dann ist die Adresse Pflicht. */
    private boolean keePassEntryWithoutAddress() {
        return keePassOrigin() && keePassUrl != null && keePassUrl.isBlank();
    }

    /**
     * Ob ein KeePass-Eintrag gewählt, aber noch nicht gelesen ist (Lesen läuft oder scheiterte): Dann ist die Adresse
     * noch offen und darf nicht still durch die Confluence-Hilfe ersetzt werden.
     */
    private boolean keePassAddressPending() {
        return keePassOrigin() && keePassUrl == null && !keePassTitle().isEmpty();
    }

    /**
     * Belegt die Anmeldeart aus dem gelesenen Eintrag vor: mit Benutzer Benutzer+Passwort, sonst Token. Nur eine
     * Vorbelegung, jede Art bleibt wählbar (auch „Ohne Anmeldung“). {@code user} {@code null}: noch kein Eintrag
     * gelesen, dann bleibt die Auswahl.
     */
    private void deriveAuthFromKeePass(String user) {
        if (user == null) {
            return;
        }
        boolean pat = offered(PAT);
        boolean basic = offered(BASIC);
        String wanted = !user.isBlank() && basic ? BASIC : pat ? PAT : basic ? BASIC : null;
        if (wanted != null && !wanted.equals(auth.getSelectedItem())) {
            boolean before = deriving;
            deriving = true;
            try {
                auth.setSelectedItem(wanted);
            } finally {
                deriving = before;
            }
        }
    }

    private boolean offered(String item) {
        for (int i = 0; i < auth.getItemCount(); i++) {
            if (item.equals(auth.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Schlägt den Eintrag vor, dessen Adresse zum Host der Quelle passt (sonst einen, dessen Titel den ganzen Host
     * enthält), solange keiner von Hand gewählt ist. Ein Vorschlag wird bei jeder Änderung der Adresse neu geprüft und
     * verschwindet, wenn er nicht mehr passt: Beim Tippen trifft ein halber Host sonst einen fremden Eintrag, dessen
     * Zugangsdaten dann an die fertige Adresse gingen.
     */
    private void suggestKeePassEntry() {
        String current = keePassTitle();
        boolean auto = suggestedEntry != null && suggestedEntry.equals(current);
        if (!keePassChosen() || !current.isEmpty() && !auto || keePassEntries.isEmpty()) {
            return;
        }
        String match = keePassMatch(host(address()));
        if (java.util.Objects.equals(match, current.isEmpty() ? null : current)) {
            return;
        }
        suggesting = true;
        try {
            suggestedEntry = match;
            keePassEntry.getEditor().setItem(match == null ? "" : match);
            keePassEntry.setSelectedItem(match); // liest den Eintrag über den ActionListener (oder vergisst ihn)
        } finally {
            suggesting = false;
        }
    }

    /** Der Eintrag zu einem Host: gleicher Host in der Adresse, sonst ein Titel, der den ganzen Host enthält. */
    private String keePassMatch(String host) {
        if (host == null || host.isBlank()) {
            return null;
        }
        String wanted = host.toLowerCase(java.util.Locale.ROOT);
        String byTitle = null;
        for (var entry : keePassEntries) {
            String entryHost = host(entry.location() == null ? "" : entry.location());
            if (entryHost != null && entryHost.equalsIgnoreCase(wanted)) {
                return entry.title();
            }
            if (byTitle == null && wanted.contains(".") && entry.title() != null
                    && entry.title().toLowerCase(java.util.Locale.ROOT).contains(wanted)) {
                byTitle = entry.title();
            }
        }
        return byTitle;
    }

    private String keePassTitle() {
        Object typed = keePassEntry.isEditable() ? keePassEntry.getEditor().getItem() : keePassEntry.getSelectedItem();
        return typed == null ? "" : typed.toString().strip();
    }

    /**
     * Liest die Einträge für das Auswahlfeld; koppelt nur, wenn {@code mayPair} (Wahl von KeePass oder Knopf), sonst
     * gilt die bestehende Kopplung.
     */
    void loadKeePassEntries(boolean mayPair) {
        if (!mayPair && !context.keePass().paired()) {
            return;
        }
        pairKeePass.setEnabled(false);
        keePassStatus = "Verbinde mit KeePass …";
        form.hint(keePassRow, keePassStatus);
        String keep = keePassTitle();
        Background.run(() -> context.keePass().entries(), entries -> {
            pairKeePass.setEnabled(true);
            pairKeePass.setText("Einträge neu laden");
            keePassEntries = entries;
            List<String> titles = entries.stream().map(com.aresstack.enterpriseai.adyton.VaultEntry::title)
                    .filter(t -> t != null && !t.isBlank()).distinct().toList();
            // Die Liste neu aufbauen ist keine Wahl von Hand: Anmeldeart und Vorschlag bleiben, wie sie sind.
            suggesting = true;
            try {
                keePassEntry.removeAllItems();
                titles.forEach(keePassEntry::addItem);
                if (!keep.isEmpty() && !titles.contains(keep)) {
                    keePassEntry.addItem(keep);
                }
                keePassEntry.setSelectedItem(keep.isEmpty() ? null : keep);
                keePassEntry.getEditor().setItem(keep);
            } finally {
                suggesting = false;
            }
            keePassStatus = "Gekoppelt · " + Texts.count(titles.size(), "Eintrag", "Einträge")
                    + "; Eintrag wählen oder Namen eintippen";
            form.hint(keePassRow, keePassStatus);
            if (!keep.isEmpty()) {
                readKeePassEntry();
            } else {
                suggestKeePassEntry();
            }
        }, error -> {
            pairKeePass.setEnabled(true);
            keePassStatus = "Nicht gekoppelt: " + AiSettingsPanel.keePassReason(error);
            form.hint(keePassRow, keePassStatus);
        });
    }

    /** Liest Benutzer und Passwort bzw. Token des gewählten Eintrags; der Benutzer landet im Feld, der Rest im Speicher. */
    private void readKeePassEntry() {
        String title = keePassTitle();
        boolean hadAddress = keePassUrl != null;
        forgetKeePassSecret();
        if (hadAddress) {
            // Der alte Eintrag galt als Adresse: Platzhalter und Vorschläge zurücksetzen.
            updateVisibility();
            derive();
        }
        if (title.isEmpty() || !context.keePass().paired()) {
            return;
        }
        Background.run(() -> {
            try (var read = context.keePass().read(title)) {
                return new Object[] {read.userName(), read.copyPassword(), read.location(),
                        read.fields() == null ? java.util.Map.of() : new java.util.HashMap<>(read.fields())};
            }
        }, read -> {
            if (!keePassChosen() || !title.equals(keePassTitle())) {
                // Inzwischen „Manuell“ oder ein anderer Eintrag: das Ergebnis ändert nichts mehr.
                java.util.Arrays.fill((char[]) read[1], '\0');
                return;
            }
            String user = (String) read[0];
            keePassUser = user == null ? "" : user;
            @SuppressWarnings("unchecked")
            java.util.Map<String, String> fields = (java.util.Map<String, String>) read[3];
            keePassFields = fields;
            keePassUrl = read[2] == null ? "" : ((String) read[2]).strip();
            if (!authPickedInKeePass) {
                deriveAuthFromKeePass(keePassUser);
            }
            if (user != null && !user.isBlank() && BASIC.equals(auth.getSelectedItem())) {
                username.setText(user.strip());
            }
            keePassSecret = (char[]) read[1];
            keePassStatus = keePassSecret.length == 0 ? "Der Eintrag hat kein Passwort."
                    : BASIC.equals(auth.getSelectedItem()) ? "Benutzer und Passwort kommen aus KeePass"
                    : "Das Token kommt aus KeePass";
            updateVisibility();
            derive(); // Adresse, Name und Kennung folgen dem Eintrag, solange das Adressfeld leer ist
            form.hint(keePassRow, keePassStatus);
            renderNotes();
        }, error -> {
            keePassStatus = AiSettingsPanel.keePassReason(error);
            form.hint(keePassRow, keePassStatus);
        });
    }

    private void forgetKeePassSecret() {
        keePassUser = null;
        keePassFields = null;
        keePassUrl = null;
        showKeePassSecret(false);
        if (keePassSecret != null) {
            java.util.Arrays.fill(keePassSecret, '\0');
            keePassSecret = null;
        }
    }

    /** Setzt den Wert aus KeePass ins Feld oder nimmt ihn wieder heraus; ein eingetippter Wert bleibt unberührt. */
    private void showKeePassSecret(boolean show) {
        if (show && !secretFromKeePass) {
            secretFromKeePass = true;
            sessionValue.setText(new String(keePassSecret));
            sessionValue.setEditable(false);
        } else if (!show && secretFromKeePass) {
            secretFromKeePass = false;
            sessionValue.setText("");
            sessionValue.setEditable(true);
        }
    }

    boolean keePassSecretRead() {
        return keePassSecret != null && keePassSecret.length > 0;
    }

    /** Öffnet das Formular modal für eine neue Quelle; {@code saved} erhält nach Speichern und Neu laden ihre ID. */
    static void open(Component parent, AppContext context, Consumer<String> saved) {
        open(parent, context, null, saved);
    }

    static final String HELP_HEADING = "Wo Quellen gespeichert werden";
    /** Der Hilfetext hinter dem Fragezeichen; früher stand ein Teil davon unter „Quelle hinzufügen …“. */
    static final String HELP_TEXT = """
            Diese Oberfläche ändert nur die Konfigurationsdatei: Was du hier speicherst, schreibt die App direkt in \
            <Benutzerordner>\\.space-harvester\\space-harvester-app.yml (abweichend --config oder \
            SPACE_HARVESTER_APP_CONFIG). Es gibt keinen zweiten Speicherort und keinen Vorrang zwischen Datei und \
            Dialog: Es gilt, was zuletzt gespeichert wurde, egal ob hier oder im Editor. Die Datei lässt sich also \
            auch von Hand pflegen (Einstellungen › Allgemein nennt den Pfad); bei offenem Dialog erst speichern, dann \
            die Datei bearbeiten.

            Token und Passwörter stehen nie in der Datei, nur ein Platzhalter ${NAME}; den Wert legt die App \
            verschlüsselt im Tresor dieses Windows-Kontos ab (nur für dieses Konto lesbar).

            Eine neue oder geänderte Quelle startet die Laufzeit der App neu; Regeln zu Synchronisierung und Cache \
            wirken ohne Neustart.

            Nur der Dienst (Microservice) kennt einen Vorrang: Kommandozeile und Umgebungsvariablen vor Config Server \
            vor application-<Profil>.yml vor application.yml.""";

    /** Wie {@link #open(Component, AppContext, Consumer)}, aber zum Bearbeiten eines bestehenden Eintrags. */
    static void open(Component parent, AppContext context, SourceDraft.Editable editing, Consumer<String> saved) {
        SourceForm form = new SourceForm(context, editing);
        String heading = editing == null ? "Wissensquelle hinzufügen" : "Wissensquelle bearbeiten";
        JDialog dialog = Dialogs.dialog(parent, heading);
        form.saved = saved;
        form.close = dialog::dispose;
        Dialogs.frame(dialog, heading, form.component(), dialog::dispose,
                new HelpButton(Dialogs.CLOSE_SIZE, HELP_HEADING, HELP_TEXT));
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                form.firstField().requestFocusInWindow();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                form.clearSecret();
            }
        });
        form.root.setPreferredSize(form.preferredSize());
        Dialogs.present(dialog, new Dimension(560, 420));
    }

    /**
     * Breite für Beschriftung, Feld und einen Hinweis in einer Zeile; die Höhe zeigt das ganze Formular, soweit der
     * Bildschirm es hergibt, sonst wird gescrollt.
     */
    Dimension preferredSize() {
        int width = 720;
        int height = root.getPreferredSize().height + 24;
        if (!GraphicsEnvironment.isHeadless()) {
            java.awt.Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            height = Math.min(height, screen.height - 120);
            width = Math.min(width, screen.width - 80);
        }
        return new Dimension(width, Math.max(height, 420));
    }

    /** Das erste Feld, das jemand ausfüllt: die Adresse bzw. der Ordner, beim Bearbeiten der Anzeigename. */
    JComponent firstField() {
        if (editing == null) {
            if (baseUrl.isVisible()) {
                return baseUrl;
            }
            if (directory.isVisible()) {
                return directory;
            }
            JTextField address = fields.address();
            if (address != null) {
                return address;
            }
        }
        return title;
    }

    JComponent component() {
        return root;
    }

    void onSaved(Consumer<String> saved) {
        this.saved = saved;
    }

    /** Der eingetragene Anzeigename, leer der graue Vorschlag. */
    String titleValue() {
        String typed = title.getText();
        String proposed = title.placeholder();
        return typed.isBlank() && proposed != null ? proposed : typed;
    }

    /** „Erweitert“ auf- oder zuklappen. */
    void sourceAdvanced(boolean open) {
        sourceAdvancedOpen = open;
        Comic.disclose(sourceAdvanced, open);
        fields.advanced(open);
        updateVisibility();
    }

    /** Ob das Feld unter „Erweitert“ steht (dann klappt ein Fehler dort „Erweitert“ auf). */
    private boolean advancedField(JComponent field) {
        return field == id || field == variable || field == trust;
    }

    boolean sourceAdvancedOpen() {
        return sourceAdvancedOpen;
    }

    /** Die Eingaben als Eintrag für die Datei. */
    SourceDraft draft() {
        boolean confluence = CONFLUENCE.equals(kind.getSelectedItem());
        String type = typeId();
        boolean serverAddress = usesBaseUrl();
        boolean files = SourceDraft.FILES.equals(type);
        boolean generic = !serverAddress && !files;
        boolean tls = confluence || generic && SourceFields.tls(selectedType());
        // Zertifikat und Vertrauen eines Typs ohne TLS zeigt das Formular nicht; sie bleiben wie in der Datei.
        SourceDraft kept = generic && editing != null && editing.draft().type().equals(type) ? editing.draft() : null;
        SourceSettingsConfig.AuthType authType = files || windowsLogin() ? SourceSettingsConfig.AuthType.NONE
                : PAT.equals(auth.getSelectedItem()) ? SourceSettingsConfig.AuthType.PAT
                : BASIC.equals(auth.getSelectedItem()) ? SourceSettingsConfig.AuthType.BASIC
                : SourceSettingsConfig.AuthType.NONE;
        SourceSettingsConfig.CertificateStoreType certificateType = !tls ? (kept == null ? null : kept.certificateType())
                : WINDOWS_MY.equals(certificate.getSelectedItem()) ? SourceSettingsConfig.CertificateStoreType.WINDOWS_MY
                : PKCS12.equals(certificate.getSelectedItem()) ? SourceSettingsConfig.CertificateStoreType.PKCS12
                : null;
        boolean pkcs12 = certificateType == SourceSettingsConfig.CertificateStoreType.PKCS12;
        String bundle = String.valueOf(trust.getSelectedItem());
        SourceDraft draft;
        if (tls || kept == null) {
            draft = new SourceDraft(id.getText(), type,
                    titleValue(), serverAddress ? address() : null,
                    files ? directory.getText() : null, files ? include.getText() : null, authType,
                    authType == SourceSettingsConfig.AuthType.BASIC ? username.getText() : null,
                    authType == SourceSettingsConfig.AuthType.NONE ? null : variable.getText(), certificateType,
                    pkcs12 ? certificatePath.getText() : null, pkcs12 ? certificatePasswordVariable.getText() : null,
                    certificateType == null ? null : alias.getText(),
                    certificateType == null ? null : thumbprint.getText(),
                    !tls || NETWORK_TRUST.equals(bundle) ? null : bundle, options(confluence || files), serverAddress);
        } else {
            draft = new SourceDraft(id.getText(), type, titleValue(), null, null, null, authType,
                    authType == SourceSettingsConfig.AuthType.BASIC ? username.getText() : null,
                    authType == SourceSettingsConfig.AuthType.NONE ? null : variable.getText(),
                    kept.certificateType(), kept.certificatePath(), kept.certificatePasswordVariable(),
                    kept.certificateAlias(), kept.thumbprint(), kept.trustBundle(), options(false));
        }
        if (WindowsLogin.SHAREPOINT.equals(type)) {
            Map<String, String> selectedOptions = new java.util.TreeMap<>(draft.extraOptions());
            if (windowsLogin()) {
                selectedOptions.remove("credentialRef");
                selectedOptions.put(WindowsLogin.OPTION, "true");
            } else {
                selectedOptions.remove(WindowsLogin.OPTION);
            }
            draft = draft.withOptions(selectedOptions);
        }
        if (editing != null) {
            draft = draft.withUsage(editing.draft().showInExplorer(), editing.draft().includeInGlobalSearch())
                    .withLegalSource(editing.draft().legalSource());
        } else {
            // Neue Quelle: ob sie zur globalen Suche gehört, gibt ihr Typ vor (F37-11, Angelo 26.11.).
            draft = draft.withUsage(draft.showInExplorer(), selectedDefaults().includeInGlobalSearch());
        }
        draft = draft.withColor(color.color());
        if (generic && authType == SourceSettingsConfig.AuthType.BASIC && !typed()
                && !SourceSaving.secretAvailable(context, editing, draft, false)) {
            // Ohne eingegebenes oder hinterlegtes Passwort keine Zeile password: der Core fragt das Programm (ADR 0022).
            draft = draft.withSecretVariable(null);
        }
        return draft;
    }

    /**
     * Die automatische Kennfarbe dieser Quelle: Art aus dem Formular, Stellung unter den eingetragenen Quellen derselben
     * Art; eine neue Quelle zählt als nächste ihrer Art.
     */
    private java.awt.Color automaticColor() {
        AppSettings settings = context.settings();
        String sourceId = editing != null ? editing.draft().id() : null;
        return com.aresstack.spaceharvester.app.ui.controls.SourceTints.automatic(
                settings == null ? java.util.List.of() : settings.sources(), sourceId, typeId());
    }

    /** Ob Token bzw. Passwort eingegeben ist (ohne den Wert zu kopieren). */
    private boolean typed() {
        return !secretFromKeePass && sessionValue.getDocument().getLength() > 0;
    }

    /**
     * Die übrigen {@code options}; bei Arten ohne eigenes Formular die Felder des Typs ({@link SourceFieldsEditor}),
     * bei Arten ohne Felder die Adresse unter dem Schlüssel, den der Core für den Typ nennt
     * ({@code SourceType.addressOption}, #387).
     */
    private Map<String, String> options(boolean ownForm) {
        Map<String, String> options = new java.util.TreeMap<>(editing == null ? Map.of()
                : editing.draft().extraOptions());
        if (SourceDraft.FILES.equals(typeId())) {
            options.put("includeEnabled", Boolean.toString(includeEnabled.isSelected()));
        }
        if (!ownForm && fields.active()) {
            return fields.apply(options);
        }
        String key = addressOption();
        if (!ownForm && key != null) {
            options.remove(key);
            if (!baseUrl.getText().isBlank()) {
                options.put(key, baseUrl.getText().strip());
            }
        }
        return options;
    }

    /** Baut die Felder der gewählten Art; beim Bearbeiten mit den Werten der Datei, sonst mit den Vorgaben. */
    private void loadFields() {
        String type = typeId();
        boolean ownForm = SourceDraft.CONFLUENCE.equals(type) || SourceDraft.FILES.equals(type);
        List<SourceFieldSpec> specs = ownForm ? List.of() : SourceFields.fields(selectedType());
        boolean same = editing != null && editing.draft().type().equals(type);
        fields.load(specs, same ? editing.draft().extraOptions() : Map.of(), !same, addressOption());
    }

    /**
     * Bietet nur die Anmeldearten des Typs an ({@code SourceType.authModes}); beim Bearbeiten bleibt auch eine Art
     * aus der Datei, die der Typ nicht nennt. Eine gewählte Art bleibt, wenn der neue Typ sie kennt; sonst bei Typen,
     * die Zugangsdaten verlangen, „Benutzer und Passwort“.
     */
    private void refreshAuth() {
        SourceType type = selectedType();
        List<AuthMode> modes = new ArrayList<>(SourceFields.authModes(type));
        if (editing != null && editing.draft().type().equals(typeId())
                && !modes.contains(AuthMode.of(editing.draft().authType()))) {
            modes.add(AuthMode.of(editing.draft().authType()));
        }
        Object before = auth.getSelectedItem();
        boolean was = deriving;
        deriving = true;
        try {
            auth.removeAllItems();
            if (modes.contains(AuthMode.PAT)) {
                auth.addItem(PAT);
            }
            if (modes.contains(AuthMode.BASIC)) {
                auth.addItem(BASIC);
            }
            if (modes.contains(AuthMode.NONE)) {
                auth.addItem(NONE);
            }
            boolean offered = false;
            for (int i = 0; i < auth.getItemCount(); i++) {
                offered |= auth.getItemAt(i).equals(before);
            }
            if (authChosen && offered) {
                auth.setSelectedItem(before);
            } else if (SourceDraft.CONFLUENCE.equals(typeId())) {
                auth.setSelectedItem(offered ? before : PAT);
            } else {
                auth.setSelectedItem(type != null && type.needsCredentials() && modes.contains(AuthMode.BASIC) ? BASIC
                        : NONE);
            }
        } finally {
            deriving = was;
        }
        refreshWindowsOrigin();
        suggestVariable();
    }

    private boolean windowsLogin() {
        return WindowsLogin.SHAREPOINT.equals(typeId())
                && WINDOWS_LOGIN.equals(origin.getSelectedItem());
    }

    private void refreshWindowsOrigin() {
        boolean was = adjustingOrigin;
        adjustingOrigin = true;
        try {
            if (WindowsLogin.SHAREPOINT.equals(typeId())) {
                boolean listed = false;
                for (int i = 0; i < origin.getItemCount(); i++) {
                    listed |= WINDOWS_LOGIN.equals(origin.getItemAt(i));
                }
                if (!listed) {
                    origin.addItem(WINDOWS_LOGIN);
                }
                if (typeDefaultsApply() && selectedDefaults().integratedLogin()) {
                    // Neue SharePoint-Quelle: Windows-Anmeldung vorbelegt, Vorgabe des Quellentyps (Angelo 26.11.).
                    origin.setSelectedItem(WINDOWS_LOGIN);
                }
                if (windowsLogin()) {
                    auth.setSelectedItem(NONE);
                }
            } else {
                if (WINDOWS_LOGIN.equals(origin.getSelectedItem())) {
                    origin.setSelectedItem(typeDefaultsApply() ? standardOrigin() : AiSettingsPanel.MANUAL);
                }
                origin.removeItem(WINDOWS_LOGIN);
            }
        } finally {
            adjustingOrigin = was;
        }
    }

    /** Beim Anlegen, solange die Herkunft der Zugangsdaten nicht von Hand gewählt ist. */
    private boolean typeDefaultsApply() {
        return editing == null && !originChosen;
    }

    /** KeePass, wenn das Programm es bevorzugt, sonst Manuell; Vorgabe aller Typen ohne Windows-Anmeldung. */
    private String standardOrigin() {
        return context.keePassPreferred() ? AiSettingsPanel.KEEPASS : AiSettingsPanel.MANUAL;
    }

    /** Vorbelegung des gewählten Quellentyps ({@link SourceDefaults}). */
    private SourceDefaults selectedDefaults() {
        SourceType type = selectedType();
        return type == null ? SourceDefaults.STANDARD : type.defaults();
    }

    private SourceType selectedType() {
        return types.get(String.valueOf(kind.getSelectedItem()));
    }

    /** Der {@code options}-Schlüssel der Adresse für die gewählte Art oder {@code null}. */
    private String addressOption() {
        SourceType type = types.get(String.valueOf(kind.getSelectedItem()));
        return type == null ? null : type.addressOption();
    }

    /** Der Typ des Core zur gewählten Art, etwa {@code confluence}, {@code files} oder {@code git}. */
    String typeId() {
        SourceType type = types.get(String.valueOf(kind.getSelectedItem()));
        return type == null ? SourceDraft.CONFLUENCE : type.id();
    }

    /** Select the shared base-url field from source metadata, never from a source-type name. */
    private boolean usesBaseUrl() {
        SourceType type = selectedType();
        return type != null && type.baseUrl();
    }

    /** Confluence und Ordner mit den bisherigen Worten, sonst der Anzeigename des Core. */
    private static String label(SourceType type) {
        return switch (type.id()) {
            case SourceDraft.CONFLUENCE -> CONFLUENCE;
            case SourceDraft.FILES -> FILES;
            default -> type.displayName();
        };
    }

    /** Die eingetragene Adresse; leer heißt die öffentliche Confluence-Hilfe. */
    /**
     * Die Adresse: die Eingabe; leer die Adresse des KeePass-Eintrags; ohne KeePass-Eintrag die Confluence-Hilfe. Ein
     * gelesener Eintrag ohne Adresse liefert leer, damit „Die Adresse fehlt“ am Feld steht.
     */
    private String address() {
        if (fields.address() != null && !usesBaseUrl()) {
            return fields.effectiveAddress();
        }
        if (!baseUrl.getText().isBlank()) {
            return baseUrl.getText();
        }
        String fromKeePass = keePassAddress();
        if (fromKeePass != null) {
            return fromKeePass;
        }
        if (usesBaseUrl() && !CONFLUENCE.equals(kind.getSelectedItem())) {
            return "";
        }
        return keePassEntryWithoutAddress() || keePassAddressPending() ? "" : DEFAULT_URL;
    }

    /**
     * Prüft alle Eingaben und schreibt jeden Hinweis unter sein Feld; was keinem Feld gehört, steht in der Meldung.
     *
     * @return ob die Quelle so gespeichert werden kann
     */
    boolean validateInput() {
        form.clearErrors();
        List<String> problems = problems();
        List<SourceFieldsEditor.Problem> placed = fieldProblems();
        if (problems.isEmpty() && placed.isEmpty()) {
            return true;
        }
        JComponent first = null;
        List<String> unplaced = new ArrayList<>();
        for (SourceFieldsEditor.Problem problem : placed) {
            fields.reveal(problem.field());
            form.error(problem.field(), problem.message());
            first = first == null ? problem.field() : first;
        }
        for (String problem : problems) {
            JComponent field = field(problem);
            fields.reveal(field);
            if (advancedField(field) && !sourceAdvancedOpen) {
                sourceAdvanced(true);
            }
            if (problem.startsWith(REMOVAL_PENDING) && form.has(id)) {
                // Gelb, kein Fehler: Es wartet nur; der Hinweis öffnet den Auftrag (AT zu Fundstelle 22).
                String job = removalJob;
                form.warn(id, REMOVAL_HINT, REMOVAL_LINK, job == null ? null : () -> context.navigator().showJob(job));
                first = first == null ? id : first;
            } else if (form.has(field)) {
                form.error(field, shortly(problem));
                first = first == null ? field : first;
            } else {
                unplaced.add(problem);
            }
        }
        if (!unplaced.isEmpty()) {
            feedback.warning("Bitte prüfen", String.join(" ", unplaced));
        } else {
            feedback.clear();
        }
        if (first != null) {
            first.requestFocusInWindow();
        }
        return false;
    }

    /** Testet die Verbindung mit den Eingaben, ohne etwas zu speichern. */
    private void chooseNdvLibraries(JTextField field, JComponent anchor) {
        SourceDraft source = draft();
        String account = keePassTitle();
        Map<String, String> options = new java.util.TreeMap<>(source.extraOptions());
        options.put("allLibraries", "true");
        SourceDraft probe = source.withOptions(options);
        ConfigFileEditor.Draft settings;
        try {
            settings = write(probe);
        } catch (IOException | RuntimeException failure) {
            feedback.problem(failure);
            return;
        }
        AppRuntime.SessionSecrets secrets = sessionSecrets(probe);
        anchor.setEnabled(false);
        feedback.working("Bibliotheken werden geladen …");
        Background.run(() -> AppRuntime.probeLibraries(settings.settings(), probe.id(), secrets, context.version(),
                        Files.createTempDirectory("space-harvester-ndv-libraries")),
                names -> {
                    anchor.setEnabled(true);
                    if (!"ndv".equals(typeId()) || !anchor.isShowing()
                            || !account.equals(keePassTitle())
                            || !source.extraOptions().equals(draft().extraOptions())
                            || !java.util.Objects.equals(source.username(), draft().username())
                            || !java.util.Objects.equals(source.id(), draft().id())) {
                        return;
                    }
                    feedback.success(names.size() + " Bibliotheken gefunden");
                    NdvLibrarySelection.show(anchor, field, names);
                }, failure -> {
                    anchor.setEnabled(true);
                    feedback.problem(failure);
                });
    }

    void test(Runnable done) {
        if (!validateInput()) {
            done.run();
            return;
        }
        SourceDraft source = draft();
        if (windowsLogin() && !WindowsLogin.ready()) {
            feedback.warning("Windows-Anmeldung noch nicht aktiv", WindowsLogin.conflictingOptions()
                    ? "Abweichende JVM-Startparameter verhindern die vorgesehene Windows-Anmeldung. "
                            + "Bitte die Startkonfiguration mit der Administration prüfen."
                    : "Quelle speichern und Space Harvester vollständig neu starten. "
                            + "Die Windows-Anmeldung muss beim Java-Start aktiviert werden.");
            done.run();
            return;
        }
        ConfigFileEditor.Draft draft;
        try {
            draft = write(source);
        } catch (IOException | RuntimeException e) {
            feedback.problem(e);
            done.run();
            return;
        }
        AppRuntime.SessionSecrets secrets = sessionSecrets(source);
        feedback.working("Verbindung wird geprüft …");
        test.setEnabled(false);
        Background.run(() -> AppRuntime.probe(draft.settings(), source.id(), secrets, context.version(),
                        Files.createTempDirectory("space-harvester-probe")),
                check -> {
                    test.setEnabled(true);
                    if (check.successful()) {
                        feedback.success(check.message());
                    } else {
                        feedback.warning("Verbindung fehlgeschlagen", check.message());
                    }
                    done.run();
                },
                error -> {
                    test.setEnabled(true);
                    feedback.problem(error);
                    done.run();
                });
    }

    /** Prüft, schreibt die Quelle (und eine geänderte KI-Freigabe) in die Datei und lädt die Konfiguration neu. */
    void save() {
        if (fields.certificateMissing() && !GraphicsEnvironment.isHeadless() && !Dialogs.confirm(root,
                "Hinweis: Kein Zertifikat", "„Zertifikat verwenden“ ist eingeschaltet, aber kein Zertifikat gewählt. "
                        + "Ohne mTLS-Zertifikat kann die Verbindung fehlschlagen, wenn der Server eines verlangt. "
                        + "Wirklich ohne Zertifikat speichern?")) {
            return;
        }
        if (!validateInput() || !Dialogs.restartAllowed(root, context)) {
            return;
        }
        SourceDraft source = draft();
        boolean fromKeePass = keePassLogin();
        if (windowsLogin() && !GraphicsEnvironment.isHeadless()
                && !WindowsLogin.ready()
                && !Dialogs.confirm(root, "Windows-Anmeldung",
                        "Die integrierte Anmeldung wird beim nächsten vollständigen Start aktiviert. "
                        + "Die JDK-Einstellungen gelten für die gesamte Desktop-App; Windows-Vertrauensrichtlinien "
                        + "bleiben maßgeblich. Nach dem Speichern Space Harvester neu starten. Fortfahren?")) {
            return;
        }
        String keePassTitle = fromKeePass ? keePassTitle() : null;
        // Aus KeePass gelesene Werte gehen nur in die Sitzung, nie in den Tresor.
        char[] value = fromKeePass || windowsLogin() ? new char[0] : sessionValue.getPassword();
        char[] sessionOnly = fromKeePass && keePassSecretRead() ? keePassSecret.clone() : new char[0];
        feedback.working("Wird gespeichert …");
        save.setEnabled(false);
        AppRuntime runtime = context.runtime();
        AppRuntime.SessionSecrets secrets = sessionSecrets(source);
        AppSettings before = context.settings();
        List<SourceSettingsConfig> configured = before == null ? List.of()
                : before.sources().stream().map(AppSettings.SourceEntry::config).toList();
        AiDraft released = releaseChanged(before, source.id()) ? withRelease(before, source.id(), release.isSelected())
                : null;
        Background.run(() -> {
            if (runtime != null) {
                // Prüfung des Core (#188), u. a. dasselbe Ziel unter neuer ID; vor jedem Schreiben, damit bei einem
                // Problem nichts landet. Ohne Geheimnis der Sitzung prüft erst der Neustart.
                SourceSettingsConfig config = null;
                try {
                    config = AppRuntime.config(write(source).settings(), source.id(), secrets);
                } catch (IllegalStateException missingSecret) {
                    // siehe oben
                }
                List<String> problems = config == null ? List.of()
                        : runtime.workspace().sourceProblems(config, editing != null, configured);
                if (!problems.isEmpty()) {
                    throw new IllegalArgumentException(String.join("\n", problems));
                }
            }
            // Quelle und Freigabe in einem Text: Scheitert das Speichern, ändert sich keins von beiden.
            ConfigFileEditor.Draft written = released == null ? write(source)
                    : editor.withAi(context.configFile(), write(source), released);
            AppSettings current = written.settings();
            if (fromKeePass || current.keePassEntry(source.id()) != null) {
                written = editor.withSourceKeePass(context.configFile(), written, source.id(), keePassTitle);
            }
            SourceSaving.store(context, editor, editing, source, written, value);
            if (editing != null && runtime != null) {
                // Zeigt die Quelle jetzt auf ein anderes Ziel, entfernt der Core ihre bisherigen Daten (#188).
                try {
                    runtime.workspace().changeSource(AppRuntime.config(written.settings(), source.id(), secrets));
                } catch (RuntimeException e) {
                    // Ohne gültige Einstellungen bleibt es beim Neuladen; dessen Prüfung nennt das Problem.
                }
            }
            return source.id();
        }, savedId -> {
            java.util.Map<String, String> fields = keePassChosen() ? keePassFields : null;
            SourceSaving.remember(context, editing, source, sessionOnly.length > 0 ? sessionOnly : value);
            if (fields != null && savedId != null) {
                // Wie beim Start (AppContext.unlockFromKeePass): Zusatzfelder des Eintrags gelten sofort (#571).
                context.secrets().keePassFields(savedId, fields);
            }
            Arrays.fill(value, '\0');
            Arrays.fill(sessionOnly, '\0');
            forgetKeePassSecret();
            clearSecret();
            close.run();
            context.reload(() -> saved.accept(savedId));
        }, error -> {
            Arrays.fill(value, '\0');
            Arrays.fill(sessionOnly, '\0');
            save.setEnabled(true);
            feedback.problem(error);
        });
    }

    /** Ob die Freigabe vom Stand der Datei abweicht. */
    private boolean releaseChanged(AppSettings settings, String sourceId) {
        boolean saved = settings != null && settings.ai().externalProcessingSources().contains(sourceId);
        return saved != release.isSelected();
    }

    /** Die KI-Einstellungen der Datei mit dieser Quelle in den Freigaben oder ohne sie. */
    static AiDraft withRelease(AppSettings settings, String sourceId, boolean released) {
        AiDraft current = settings == null ? AiDraft.EMPTY : AiDraft.of(settings.ai());
        List<String> ids = new ArrayList<>(current.externalProcessingSources());
        ids.remove(sourceId);
        if (released) {
            ids.add(sourceId);
        }
        return current.withService(current.baseUrl(), ids);
    }

    private boolean dropsBackup() {
        if (editing == null) {
            return false;
        }
        try {
            return editor.fileHasPlaintextSecret(context.configFile());
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    /**
     * Wie {@link #open(Component, AppContext, Consumer)}, aber mit Art, Feldern und KeePass-Eintrag vorbelegt (etwa
     * „Indexieren (Regel anlegen)“ im NDV-Bereich des Command Deck). Alles bleibt änderbar.
     *
     * @param keePassTitle Titel des KeePass-Eintrags oder leer
     */
    static void open(Component parent, AppContext context, String typeId, Map<String, String> options,
                     String keePassTitle, Consumer<String> saved) {
        SourceForm form = new SourceForm(context, null);
        form.preset(typeId, options, keePassTitle);
        String heading = "Wissensquelle hinzufügen";
        JDialog dialog = Dialogs.dialog(parent, heading);
        form.saved = saved;
        form.close = dialog::dispose;
        Dialogs.frame(dialog, heading, form.component(), dialog::dispose,
                new HelpButton(Dialogs.CLOSE_SIZE, HELP_HEADING, HELP_TEXT));
        dialog.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                form.firstField().requestFocusInWindow();
            }

            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                form.clearSecret();
            }
        });
        form.root.setPreferredSize(form.preferredSize());
        Dialogs.present(dialog, new Dimension(560, 420));
    }

    /** Belegt eine neue Quelle vor: Art, Felder des Typs und (falls angegeben) Zugangsdaten aus diesem KeePass-Eintrag. */
    void preset(String typeId, Map<String, String> options, String keePassTitle) {
        types.entrySet().stream().filter(e -> e.getValue().id().equals(typeId)).map(Map.Entry::getKey).findFirst()
                .ifPresent(kind::setSelectedItem);
        if (fields.active() && options != null && !options.isEmpty()) {
            fields.load(SourceFields.fields(selectedType()), options, false, addressOption());
        }
        if (keePassTitle != null && !keePassTitle.isBlank()) {
            origin.setSelectedItem(AiSettingsPanel.KEEPASS);
            keePassEntry.getEditor().setItem(keePassTitle);
            keePassEntry.setSelectedItem(keePassTitle);
        }
        derive();
        suggestVariable();
        updateVisibility();
        renderNotes();
    }

    /** Der neue Dateitext mit der Quelle; der Proxy für alle Quellen bleibt, wie er ist. */
    private ConfigFileEditor.Draft write(SourceDraft source) throws IOException {
        return editing == null ? editor.draft(context.configFile(), source)
                : editor.replace(context.configFile(), source);
    }

    private void prefill(SourceDraft source) {
        String label = types.entrySet().stream().filter(e -> e.getValue().id().equals(source.type()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (label == null) {
            // Ein Typ, den diese Laufzeit nicht anbietet, bleibt beim Bearbeiten stehen.
            SourceType unknown = new SourceType(source.type(), source.type(), false, null, List.of(), List.of());
            label = label(unknown);
            types.put(label, unknown);
            kind.addItem(label);
        }
        kind.setSelectedItem(label);
        kind.setEnabled(false);
        id.setText(source.id());
        id.setEditable(false);
        title.setText(source.title() == null ? "" : source.title());
        String address = source.generic() && addressOption() != null ? source.extraOptions().get(addressOption())
                : source.baseUrl();
        baseUrl.setText(address == null ? "" : address);
        directory.setText(source.directory() == null ? "" : source.directory());
        include.setText(source.include() == null
                ? com.aresstack.spaceharvester.application.sources.LocalFileFilter.DEFAULT_PATTERNS : source.include());
        includeEnabled.setSelected(com.aresstack.spaceharvester.application.sources.LocalFileFilter.enabled(
                source.include(), source.extraOptions().get("includeEnabled")));
        include.setEnabled(includeEnabled.isSelected());
        auth.setSelectedItem(switch (source.authType()) {
            case PAT -> PAT;
            case BASIC -> BASIC;
            case NONE -> NONE;
        });
        if (WindowsLogin.selected(source.type(), source.authType(),
                source.extraOptions())) {
            origin.setSelectedItem(WINDOWS_LOGIN);
        }
        username.setText(source.username() == null ? "" : source.username());
        variable.setText(source.secretVariable() == null ? "" : source.secretVariable());
        certificate.setSelectedItem(source.certificateType() == null ? NO_CERTIFICATE
                : source.certificateType() == SourceSettingsConfig.CertificateStoreType.WINDOWS_MY ? WINDOWS_MY : PKCS12);
        thumbprint.setText(source.thumbprint() == null ? "" : source.thumbprint());
        alias.setText(source.certificateAlias() == null ? "" : source.certificateAlias());
        certificatePath.setText(source.certificatePath() == null ? "" : source.certificatePath());
        certificatePasswordVariable.setText(source.certificatePasswordVariable() == null ? ""
                : source.certificatePasswordVariable());
        AppSettings settings = context.settings();
        if (TrustStores.followsNetwork(source.trustBundle(), settings == null ? Map.of() : settings.trustStores())) {
            trust.setSelectedItem(NETWORK_TRUST);
        } else {
            boolean listed = false;
            for (int i = 0; i < trust.getItemCount(); i++) {
                listed |= source.trustBundle().equals(trust.getItemAt(i));
            }
            if (!listed) {
                trust.addItem(source.trustBundle());
            }
            trust.setSelectedItem(source.trustBundle());
        }
        release.setSelected(settings != null && settings.ai().externalProcessingSources().contains(source.id()));
    }

    void clearSecret() {
        sessionValue.setText("");
        forgetKeePassSecret();
    }

    /** Ob für Token bzw. Passwort schon ein Wert da ist: eingegeben, in der Sitzung, im Tresor oder als Property. */
    private boolean secretAvailable(SourceDraft source) {
        if (keePassLogin()) {
            return keePassSecretRead() || sessionMatchesKeePassEntry(source);
        }
        return SourceSaving.secretAvailable(context, editing, source, sessionValue.getPassword().length > 0);
    }

    /**
     * Ob der Sitzungswert der Quelle zum gewählten KeePass-Eintrag gehört: dieselbe Anmeldung und derselbe Eintrag wie
     * in der Datei. Nach einem Wechsel des Eintrags zählt erst der neu gelesene Wert.
     */
    private boolean sessionMatchesKeePassEntry(SourceDraft source) {
        AppSettings settings = context.settings();
        return source.id() != null && settings != null && keePassTitle().equals(settings.keePassEntry(source.id()))
                && !SourceSaving.loginChanged(editing, source)
                && context.secrets().has(source.id(), SourceSaving.login(source));
    }

    AppRuntime.SessionSecrets sessionSecrets(SourceDraft source) {
        AppRuntime.SessionSecrets secrets = new AppRuntime.SessionSecrets();
        // „Verbindung testen“ geht über denselben Proxy, also mit dessen Passwort.
        secrets.proxyPassword(context.secrets().proxyPassword());
        if (windowsLogin()) {
            return secrets;
        }
        String sourceId = source.id();
        char[] value = keePassLogin() ? (keePassSecretRead() ? keePassSecret.clone() : new char[0])
                : sessionValue.getPassword();
        if (value.length > 0 && sourceId != null) {
            secrets.put(sourceId, SourceSaving.login(source), value);
        } else if (sourceId != null && (keePassLogin() ? sessionMatchesKeePassEntry(source)
                : context.secrets().has(sourceId, SourceSaving.login(source))
                && !SourceSaving.loginChanged(editing, source))) {
            return context.secrets();
        }
        return secrets;
    }

    private List<String> problems() {
        SourceDraft source = draft();
        List<String> problems = new ArrayList<>(source.problems());
        if (windowsLogin() && !WindowsLogin.available()) {
            problems.add("Die integrierte Windows-Anmeldung benötigt Windows.");
        }
        if (source.serverAddress() && baseUrl.getText().isBlank() && keePassAddressPending()) {
            // Gewählter Eintrag, Adresse noch nicht gelesen: nicht still die Confluence-Hilfe speichern.
            problems.replaceAll(problem -> problem.startsWith("Die Adresse fehlt")
                    ? "Die Adresse ist noch nicht aus dem KeePass-Eintrag gelesen; kurz warten oder eintragen."
                    : problem);
        }
        if (source.generic() && !fields.active() && addressOption() != null) {
            String address = source.extraOptions().get(addressOption());
            if (address == null) {
                problems.add("Die Adresse fehlt.");
            } else if (address.contains("${")) {
                problems.add("Die Adresse darf keinen Platzhalter enthalten.");
            }
        }
        // Bei „Ohne Anmeldung“ braucht es weder Kopplung noch Eintrag, auch wenn KeePass gewählt ist.
        if (keePassLogin() && !context.keePass().paired()) {
            problems.add("Noch nicht mit KeePass gekoppelt: bitte auf „" + PAIR_TEXT + "“ klicken.");
        } else if (keePassLogin() && keePassTitle().isEmpty()) {
            problems.add("Kein KeePass-Eintrag gewählt.");
        } else if (keePassLogin() && !secretAvailable(source)) {
            problems.add("Der KeePass-Eintrag ist noch nicht gelesen; KeePass starten und koppeln.");
        } else if ((source.confluence() || source.authType() == SourceSettingsConfig.AuthType.PAT)
                && !secretAvailable(source)) {
            problems.add(source.authType() == SourceSettingsConfig.AuthType.PAT ? "Das Token fehlt."
                    : "Das Passwort fehlt.");
        }
        if (source.generic() && typed() && source.authType() != SourceSettingsConfig.AuthType.NONE
                && source.secretVariable() == null) {
            problems.add("Die Umgebungsvariable für " + source.secretName() + " fehlt oder ist kein gültiger Name "
                    + "(Buchstaben, Ziffern, Unterstrich).");
        }
        if (editing == null && source.id() != null && context.settings() != null
                && context.settings().sources().stream().anyMatch(s -> s.id().equals(source.id()))) {
            problems.add("Eine Quelle mit der ID " + source.id() + " gibt es schon.");
        }
        removalJob = null;
        if (editing == null && source.id() != null && context.runtime() != null) {
            // Fundstelle 22: Die Daten einer entfernten Quelle dieser ID werden noch gelöscht.
            removalJob = context.runtime().workspace().sourceRemovalPending(source.id()).map(job -> job.id())
                    .orElse(null);
            if (removalJob != null) {
                problems.add(REMOVAL_PENDING + source.id() + " wird noch entfernt.");
            }
        }
        return problems;
    }

    /** Probleme an den Feldern des Typs: Pflichtangaben, Zahlen, Adresse und Zugangsverweis. */
    private List<SourceFieldsEditor.Problem> fieldProblems() {
        if (!fields.active()) {
            return List.of();
        }
        List<SourceFieldsEditor.Problem> problems = new ArrayList<>(fields.problems());
        JTextField address = fields.address();
        if (address != null && fields.effectiveAddress().contains("${")) {
            problems.add(new SourceFieldsEditor.Problem(address, "Die Adresse darf keinen Platzhalter ${…} enthalten."));
        }
        JTextField reference = fields.secretReference();
        if (reference != null && !reference.getText().isBlank() && BASIC.equals(auth.getSelectedItem())) {
            // Wie der Core: credentialRef neben auth.type basic ist ein Fehler (ADR 0022).
            problems.add(new SourceFieldsEditor.Problem(reference,
                    "Nur ohne Anmeldung; bei „Benutzer und Passwort“ bitte leeren."));
        }
        return problems;
    }

    /** Das Feld, an dem ein Problem aus {@link SourceDraft#problems()} steht. */
    private JComponent field(String problem) {
        if (problem.startsWith("Die ID") || problem.startsWith("Eine Quelle mit der ID")) {
            return id;
        } else if (problem.startsWith("Die Art")) {
            return kind;
        } else if (problem.startsWith("Die Adresse")) {
            return fields.address() != null ? fields.address() : baseUrl;
        } else if (problem.startsWith("Der Ordner")) {
            return directory;
        } else if (problem.startsWith("Der Benutzername")) {
            return username;
        } else if (problem.startsWith("Die Umgebungsvariable für das Zertifikatspasswort")) {
            return certificatePasswordVariable;
        } else if (problem.startsWith("Die Umgebungsvariable für")) {
            return variable;
        } else if (problem.startsWith("Die PKCS#12-Datei")) {
            return certificatePath;
        } else if (problem.startsWith("Der Alias")) {
            return alias;
        } else if (problem.startsWith("Das Token") || problem.startsWith("Das Passwort")) {
            return sessionValue;
        }
        return null;
    }

    /** Kurzer Hinweis für die Zeile unter dem Feld; die Zeile hat nur Platz für einen Satz. */
    private static String shortly(String problem) {
        if (problem.startsWith("Die ID fehlt")) {
            return "Bitte eine Kennung eintragen, z. B. wiki.";
        } else if (problem.startsWith("Die ID darf")) {
            return "Nur Kleinbuchstaben, Ziffern und Bindestrich (höchstens 63 Zeichen).";
        } else if (problem.startsWith("Eine Quelle mit der ID")) {
            return "Diese Kennung ist schon vergeben.";
        } else if (problem.startsWith("Die Adresse muss")) {
            return "Die Adresse beginnt mit https://.";
        } else if (problem.startsWith("Die Adresse darf")) {
            return "Die Adresse darf keinen Platzhalter ${…} enthalten.";
        } else if (problem.startsWith("Der Ordner")) {
            return "Bitte einen Ordner wählen.";
        } else if (problem.startsWith("Der Benutzername")) {
            return "Bitte den Benutzernamen eintragen.";
        } else if (problem.startsWith("Die Umgebungsvariable")) {
            return "Name aus Großbuchstaben, Ziffern und Unterstrich, z. B. WIKI_TOKEN.";
        } else if (problem.startsWith("Die PKCS#12-Datei")) {
            return "Bitte die PKCS#12-Datei wählen.";
        } else if (problem.startsWith("Der Alias")) {
            return "Bitte den Alias wählen oder eintragen.";
        } else if (problem.startsWith("Das Token")) {
            return "Bitte das Token eingeben.";
        } else if (problem.startsWith("Das Passwort")) {
            return "Bitte das Passwort eingeben.";
        }
        return problem;
    }

    /**
     * Schlägt Anzeigename und technische Kennung aus Adresse oder Ordner vor, solange niemand sie geändert hat; bei
     * der öffentlichen Confluence-Hilfe zusätzlich „Ohne Anmeldung“. Beim Bearbeiten bleibt alles, wie es ist.
     */
    private void derive() {
        if (editing != null || deriving) {
            return;
        }
        deriving = true;
        try {
            boolean confluence = CONFLUENCE.equals(kind.getSelectedItem());
            boolean serverAddress = usesBaseUrl();
            boolean generic = !serverAddress && !SourceDraft.FILES.equals(typeId());
            // Bei Arten mit Feldern ist die Adresse das Feld des Typs; ist es ein Verzeichnis, gilt sein Name.
            JTextField addressField = fields.address();
            String genericAddress = addressField == null ? baseUrl.getText() : fields.effectiveAddress();
            boolean folder = !generic || addressField != null
                    && fields.spec(addressOption()).kind() == SourceFieldSpec.Kind.DIRECTORY;
            String folderPath = generic ? genericAddress : directory.getText();
            // Der Name hängt an der Adresse (Angelo, 09.11.): eine eingetippte Adresse ist auch der Vorschlag für den
            // Namen; leer gilt der Titel des KeePass-Eintrags bzw. die Confluence-Hilfe.
            boolean fromKeePass = (serverAddress && baseUrl.getText().isBlank()
                    || addressField != null && addressField.getText().isBlank() && !genericAddress.isBlank()) && keePassAddress() != null
                    && !keePassTitle().isEmpty();
            String proposedTitle = fromKeePass ? keePassTitle()
                    : confluence ? (baseUrl.getText().isBlank() ? titleFor(address()) : baseUrl.getText().strip())
                    : serverAddress ? (baseUrl.getText().isBlank() ? selectedType().displayName()
                            : baseUrl.getText().strip())
                    : folder ? folderName(folderPath) : genericTitle(genericAddress);
            String proposedId = unique(serverAddress
                    ? (address().isBlank() ? slug(selectedType().displayName()) : idForUrl(address()))
                    : folder ? slug(folderName(folderPath)) : genericId(genericAddress));
            // Der Vorschlag steht grau im leeren Feld, nicht als Text: wer tippt, überschreibt nichts.
            if (title.getText().equals(suggestedTitle)) {
                title.setText("");
            }
            title.setPlaceholder(proposedTitle);
            suggestedTitle = "";
            if (id.getText().isBlank() || id.getText().equals(suggestedId)) {
                id.setText(proposedId);
                suggestedId = proposedId;
            }
            // Bis ein KeePass-Eintrag gelesen ist, gilt die übliche Vorbelegung nach Adresse.
            if (confluence && !authChosen && (keePassUser == null || !keePassChosen())) {
                auth.setSelectedItem(DEFAULT_URL.equals(normalized(address())) ? NONE : PAT);
            }
        } finally {
            deriving = false;
        }
    }

    /** Schlägt den Platzhalter aus Kennung und Anmeldeart vor, solange niemand ihn geändert hat. */
    private void suggestVariable() {
        if (editing != null && !variable.getText().isBlank() && !variable.getText().equals(suggestedVariable)) {
            return;
        }
        SourceSettingsConfig.AuthType authType = BASIC.equals(auth.getSelectedItem())
                ? SourceSettingsConfig.AuthType.BASIC : SourceSettingsConfig.AuthType.PAT;
        String suggestion = id.getText().isBlank() ? "" : SourceDraft.suggestedVariable(id.getText(), authType);
        if (variable.getText().isBlank() || variable.getText().equals(suggestedVariable)) {
            variable.setText(suggestion);
            suggestedVariable = suggestion;
        }
    }

    private static String normalized(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static String host(String url) {
        try {
            String host = java.net.URI.create(url.trim()).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** Rechnername der Adresse, bei einer Adresse ohne Schema (etwa ein Host) die Adresse selbst. */
    static String genericTitle(String address) {
        String host = host(address);
        return host.isEmpty() ? address.trim() : host;
    }

    static String genericId(String address) {
        String host = host(address);
        return host.isEmpty() ? slug(address.trim()) : idForUrl(address);
    }

    static String titleFor(String url) {
        return DEFAULT_URL.equals(normalized(url)) ? DEFAULT_TITLE : host(url);
    }

    /** {@code https://confluence.example.org} wird zu {@code confluence-example}: Rechnername ohne Endung. */
    static String idForUrl(String url) {
        String host = host(url);
        if (host.matches("[0-9.]+")) {
            return slug(host);
        }
        int dot = host.lastIndexOf('.');
        return slug(dot > 0 ? host.substring(0, dot) : host);
    }

    private static String folderName(String path) {
        String trimmed = path == null ? "" : path.trim().replaceAll("[\\\\/]+$", "");
        int cut = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        return trimmed.substring(cut + 1);
    }

    private static String slug(String text) {
        String slug = java.text.Normalizer.normalize(text.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace("ß", "ss").replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        return slug.length() > 63 ? slug.substring(0, 63).replaceAll("-+$", "") : slug;
    }

    /** Hängt -2, -3 … an, wenn es die Kennung in der Datei schon gibt. */
    private String unique(String base) {
        if (base.isEmpty() || context.settings() == null) {
            return base;
        }
        java.util.Set<String> taken = context.settings().sources().stream().map(AppSettings.SourceEntry::id)
                .collect(Collectors.toSet());
        String candidate = base;
        for (int n = 2; taken.contains(candidate); n++) {
            String suffix = "-" + n;
            candidate = (base.length() + suffix.length() > 63 ? base.substring(0, 63 - suffix.length()) : base) + suffix;
        }
        return candidate;
    }

    private static void onEdit(JTextField field, Runnable action) {
        field.getDocument().addDocumentListener(changes(action));
    }

    static javax.swing.event.DocumentListener changes(Runnable action) {
        return new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                action.run();
            }
        };
    }

    /** Was beim Speichern wohin kommt: Datei, Sicherung, Tresor, Zertifikatspasswort. */
    private void renderNotes() {
        SourceDraft source = draft();
        StringBuilder text = new StringBuilder(editing == null ? "Speichern trägt die Quelle in " : "Speichern ersetzt ")
                .append(editing == null ? "" : "den Eintrag der Quelle " + source.id() + " in ")
                .append(context.configFile().toAbsolutePath()).append(" unter space-harvester.sources ein; der Rest "
                        + "der Datei bleibt unverändert");
        // Dieselbe Entscheidung wie beim Speichern: Steht irgendwo in der Datei ein Geheimnis im Klartext, entsteht
        // keine .bak (eine vorhandene wird gelöscht).
        if (!dropsBackup()) {
            text.append(", die vorige Fassung bleibt als .bak erhalten.");
        } else {
            text.append(". Weil die Konfigurationsdatei ein Passwort oder Token im Klartext enthält, entsteht "
                    + "KEINE .bak-Sicherung, und eine vorhandene wird gelöscht.");
            if (!editing.plaintextSecrets().isEmpty()) {
                text.append(" In diesem Eintrag betrifft das ").append(String.join(" und ",
                        editing.plaintextSecrets())).append("; dort steht künftig nur der Platzhalter.");
            }
        }
        if (source.serverAddress() && baseUrl.getText().isBlank() && keePassAddress() != null) {
            text.append("\nDie Adresse ").append(keePassAddress()).append(" kommt aus dem KeePass-Eintrag „")
                    .append(keePassTitle()).append("“ und steht so in der Datei; eine Eingabe im Feld gewinnt.");
        }
        if (source.secretVariable() != null) {
            String what = source.secretName();
            text.append("\n").append(Character.toUpperCase(what.charAt(0))).append(what.substring(1))
                    .append(" steht nie in der Datei, sondern wird ").append(context.vault().describe())
                    .append(" gespeichert; die App setzt es beim Start selbst.");
        }
        if (source.generic() && source.authType() == SourceSettingsConfig.AuthType.BASIC
                && source.secretVariable() == null) {
            text.append("\nOhne Passwort steht in der Datei keins; beim Zugriff fragt der Core das Programm nach der "
                    + "Anmeldung (ADR 0022).");
        }
        if (source.certificatePasswordVariable() != null && System.getenv(source.certificatePasswordVariable()) == null
                && System.getProperty(source.certificatePasswordVariable()) == null) {
            text.append("\nDas Zertifikatspasswort kommt aus der Java-Property bzw. Umgebungsvariable ")
                    .append(source.certificatePasswordVariable()).append("; sie ist noch nicht gesetzt.");
        }
        notes.setText(text.toString());
    }

    private void updateVisibility() {
        boolean confluence = CONFLUENCE.equals(kind.getSelectedItem());
        boolean serverAddress = usesBaseUrl();
        boolean oneAuthMode = selectedType() != null && selectedType().authModes().size() == 1;
        boolean files = SourceDraft.FILES.equals(typeId());
        boolean generic = !serverAddress && !files;
        // Show one shared address input for both server-based source types.
        form.visible(baseUrl, serverAddress || generic && !fields.active() && addressOption() != null);
        // Platzhalter: die Adresse des KeePass-Eintrags, sonst die Confluence-Hilfe; ein Eintrag ohne Adresse keiner.
        String fromKeePass = keePassAddress();
        fields.vaultLocation(fromKeePass);
        baseUrl.setPlaceholder(!serverAddress ? "" : fromKeePass != null ? fromKeePass
                : !confluence || keePassEntryWithoutAddress() || keePassAddressPending() ? "" : DEFAULT_URL);
        form.hint(baseUrl, !serverAddress ? "Adresse der Quelle (in der Datei options." + addressOption() + ")"
                : fromKeePass != null ? "Leer gilt die Adresse des KeePass-Eintrags; eine Eingabe hier gewinnt"
                : keePassEntryWithoutAddress() ? "Der KeePass-Eintrag hat keine Adresse; bitte hier eintragen"
                : keePassAddressPending() ? "Leer gilt die Adresse des KeePass-Eintrags, sobald er gelesen ist; "
                        + "oder hier eintragen"
                : !confluence ? "Startadresse der Quelle (base-url)"
                : "Startadresse von Confluence ohne /rest; leer lassen für die Confluence-Hilfe");
        form.visible(directory, files);
        form.visible(includeEnabled, files);
        form.visible(include, files);
        boolean login = serverAddress || generic && (auth.getItemCount() > 1
                || auth.getItemCount() == 1 && !NONE.equals(auth.getItemAt(0)));
        boolean tlsType = confluence || generic && SourceFields.tls(selectedType());
        // Das Client-Zertifikat steht bei der Anmeldung; nur die Serverzertifikate liegen unter „Erweitert“.
        boolean tls = tlsType;
        boolean trusted = tlsType && sourceAdvancedOpen;
        form.visible(id, sourceAdvancedOpen);
        form.visible(notes, sourceAdvancedOpen);
        aiSection.setVisible(!releaseAdvanced || sourceAdvancedOpen);
        form.visible(release, !releaseAdvanced || sourceAdvancedOpen);
        loginSection.setVisible(login || tls);
        trustSection.setVisible(trusted);
        boolean windowsLogin = windowsLogin();
        boolean basic = !windowsLogin && BASIC.equals(auth.getSelectedItem());
        boolean keePass = login && keePassChosen();
        // Hide a fixed authentication method; keep the selector for sources with a choice.
        form.visible(auth, login && !oneAuthMode && !windowsLogin);
        boolean anonymous = windowsLogin || NONE.equals(auth.getSelectedItem());
        form.visible(origin, login);
        JTextField reference = fields.secretReference();
        if (reference != null) {
            reference.setEnabled(!windowsLogin);
        }
        form.hint(origin, windowsLogin
                ? "Aktuelles Windows-Konto; keine Zugangsdaten. "
                        + (WindowsLogin.ready() ? "JDK-Anmeldung aktiv."
                        : WindowsLogin.conflictingOptions() ? "Abweichende JVM-Startparameter; Startkonfiguration prüfen."
                        : "Speichern und die App neu starten; Einstellungen gelten für die gesamte App.")
                : "KeePass liefert Zugangsdaten; Manuell legt sie im Tresor ab.");
        form.visible(keePassRow, keePass);
        // Bei KeePass belegt der Eintrag die Anmeldeart nur vor; jede Art bleibt wählbar.
        form.hint(auth, keePass ? "Wird aus dem KeePass-Eintrag vorbelegt; hier umstellen, falls nötig" : " ");
        if (keePass && pairKeePass.isEnabled() && keePassEntries.isEmpty()) {
            boolean paired = context.keePass().paired();
            pairKeePass.setText(paired ? "Einträge laden" : PAIR_TEXT);
            if (keePassStatus.isEmpty()) {
                form.hint(keePassRow, paired ? "Gekoppelt" : "Nicht gekoppelt · KeePass muss laufen, mit dem Plugin "
                        + "KeePassRPC");
            }
        }
        form.visible(username, login && basic && !(oneAuthMode && keePass));
        form.visible(variable, login && !anonymous && !keePass && sourceAdvancedOpen);
        // Bei KeePass zeigt das Feld den gelesenen Wert maskiert und schreibgeschützt, damit man sieht, dass er da ist.
        boolean shown = keePass && !anonymous && keePassSecretRead();
        showKeePassSecret(shown);
        form.visible(sessionValue, login && !anonymous && (!keePass || shown && !oneAuthMode));
        form.label(sessionValue, basic ? "Passwort" : "Token");
        form.hint(sessionValue, shown ? "Aus KeePass gelesen; bleibt nur im Speicher" : secretHint());
        form.visible(certificate, tls);
        boolean windows = tls && WINDOWS_MY.equals(certificate.getSelectedItem());
        boolean pkcs12 = tls && PKCS12.equals(certificate.getSelectedItem());
        form.visible(thumbprint, windows || pkcs12);
        form.visible(alias, windows || pkcs12);
        chooseCertificate.setVisible(windows);
        form.visible(certificatePath, pkcs12);
        form.visible(certificatePasswordVariable, pkcs12);
        form.visible(trust, trusted);
        if (tlsType && PKCS12.equals(certificate.getSelectedItem()) && certificatePasswordVariable.getText().isBlank()) {
            String base = id.getText().isBlank() ? "CONFLUENCE" : SourceDraft.suggestedVariable(id.getText(),
                    SourceSettingsConfig.AuthType.PAT).replaceAll("_TOKEN$", "");
            certificatePasswordVariable.setText(base + "_CLIENT_PASSWORD");
        }
        renderNotes();
        root.revalidate();
        root.repaint();
    }

    /** Wo Token bzw. Passwort landet; beim Bearbeiten, ob schon eins gespeichert ist. */
    private String secretHint() {
        String stored = editing != null && (context.vault().has(editing.draft().id(), SourceSaving.login(editing.draft()))
                || context.secrets().has(editing.draft().id(), SourceSaving.login(editing.draft())))
                ? "Schon hinterlegt; leer lassen zum Behalten. " : "";
        if (stored.isEmpty() && BASIC.equals(auth.getSelectedItem()) && !CONFLUENCE.equals(kind.getSelectedItem())) {
            stored = "Leer lassen, wenn das Programm beim Zugriff fragt. ";
        }
        return stored + (context.vault().available() ? "Wird verschlüsselt für dein Windows-Konto gespeichert, nie in "
                + "der Datei" : "Gilt bis zum Schließen der App, nie in der Datei");
    }


    private ComposerButton browse(JTextField target, boolean directories) {
        ComposerButton button = Comic.button("Durchsuchen …", null);
        button.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(target.getText().isBlank() ? null : target.getText());
            chooser.setFileSelectionMode(directories ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
            if (chooser.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
                target.setText(chooser.getSelectedFile().toPath().toAbsolutePath().toString());
            }
        });
        return button;
    }

    /** Der Hinweis unter einem Feld, solange dort ein Fehler steht; sonst {@code null}. */
    String error(JComponent field) {
        return form.error(field);
    }

    /**
     * Formular mit Abschnittsüberschriften und je Zeile Beschriftung, Feld und Hinweiszeile; Zeilen lassen sich
     * ausblenden. Ein Fehler ersetzt den Hinweis in derselben Zeile (rot), so bleibt die Höhe gleich; Tippen im Feld
     * nimmt ihn wieder weg.
     */
    static final class Form extends JPanel {

        private final List<Row> rows = new ArrayList<>();
        private int y;

        private record Row(JComponent key, JLabel label, JComponent field, JTextArea hint, String text) {
        }

        /** Breite der Beschriftungsspalte, damit alle Felder bündig stehen. */
        static final int LABEL_WIDTH = 190;
        /** Schmaler wird kein Feld; darunter beginnt der waagerechte Bildlauf. */
        static final int FIELD_MIN_WIDTH = 160;

        Form() {
            super(new GridBagLayout());
            setOpaque(false);
        }

        static JLabel section(String text) {
            JLabel label = new JLabel(text);
            label.setFont(Comic.semiBold(14f));
            label.setForeground(Comic.INK);
            return label;
        }

        void header(JLabel label) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.gridy = y++;
            c.gridwidth = 2;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(y == 1 ? 0 : 14, 0, 2, 0);
            add(label, c);
        }

        void row(String label, JComponent field) {
            row(label, field, null);
        }

        /**
         * Eine Zeile über beide Spalten, linksbündig und in voller Breite, etwa die aufklappbare Überschrift
         * „▸ Erweitert“ oder ein umbrechender Hinweis; {@code top} ist der Abstand zur Zeile davor.
         */
        void wide(JComponent component, int top) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridx = 0;
            c.gridy = y++;
            c.gridwidth = 2;
            c.weightx = 1;
            c.fill = GridBagConstraints.HORIZONTAL;
            c.anchor = GridBagConstraints.WEST;
            c.insets = new Insets(top, 0, 0, 0);
            add(component, c);
        }

        /**
         * Die Fläche im Bildlauf: so breit wie das Fenster, damit nichts rechts herausläuft und kein waagerechter
         * Scrollbalken entsteht; nur wenn das Fenster schmaler ist als die Felder mindestens brauchen, scrollt sie
         * waagerecht.
         */
        static final class Sheet extends JPanel implements javax.swing.Scrollable {

            Sheet(Form form) {
                super(new BorderLayout());
                setOpaque(false);
                add(form, BorderLayout.NORTH);
            }

            @Override
            public Dimension getPreferredScrollableViewportSize() {
                return getPreferredSize();
            }

            @Override
            public int getScrollableUnitIncrement(java.awt.Rectangle visible, int orientation, int direction) {
                return 16;
            }

            @Override
            public int getScrollableBlockIncrement(java.awt.Rectangle visible, int orientation, int direction) {
                return orientation == javax.swing.SwingConstants.VERTICAL ? visible.height : visible.width;
            }

            @Override
            public boolean getScrollableTracksViewportWidth() {
                return !(getParent() instanceof javax.swing.JViewport viewport)
                        || viewport.getWidth() >= getMinimumSize().width - 8;
            }

            @Override
            public boolean getScrollableTracksViewportHeight() {
                return getParent() instanceof javax.swing.JViewport viewport
                        && viewport.getHeight() > getPreferredSize().height;
            }
        }

        /** Hält Platz für bis zu {@code count} Zeilen frei, die später kommen ({@link #build}); leer ohne Höhe. */
        int reserve(int count) {
            int start = y;
            y += 2 * count;
            return start;
        }

        /** Legt die Zeilen von {@code rows} in den mit {@link #reserve} freigehaltenen Platz ab {@code start}. */
        void build(int start, int count, Runnable rows) {
            int after = y;
            y = start;
            try {
                rows.run();
                if (y > start + 2 * count) {
                    throw new IllegalStateException("Zu viele Zeilen für den freigehaltenen Platz");
                }
            } finally {
                y = after;
            }
        }

        /** Nimmt die Zeile zu {@code field} aus dem Formular. */
        void removeRow(JComponent field) {
            rows.removeIf(row -> {
                if (row.key() != field) {
                    return false;
                }
                remove(row.label());
                remove(row.field());
                remove(row.hint());
                return true;
            });
        }

        void row(String text, JComponent field, String hint) {
            JLabel label = new JLabel(text);
            label.setFont(Comic.semiBold(12.5f));
            label.setForeground(Comic.TEXT);
            // Feste Beschriftungsspalte: Felder stehen bündig, eine lange Beschriftung bekommt Punkte und Tooltip.
            label.setPreferredSize(new Dimension(LABEL_WIDTH, label.getPreferredSize().height));
            label.setMinimumSize(label.getPreferredSize());
            if (label.getFontMetrics(label.getFont()).stringWidth(text) > LABEL_WIDTH - 14) {
                label.setToolTipText(text);
            }
            GridBagConstraints left = new GridBagConstraints();
            left.gridx = 0;
            left.gridy = y;
            left.anchor = GridBagConstraints.NORTHWEST;
            left.insets = new Insets(4 + 5, 0, 0, 14);
            add(label, left);
            GridBagConstraints right = new GridBagConstraints();
            right.gridx = 1;
            right.gridy = y;
            right.weightx = 1;
            right.fill = GridBagConstraints.HORIZONTAL;
            right.insets = new Insets(4, 0, 0, 0);
            // Ein Feld darf schmaler werden als sein Wunschmaß (lange Auswahltexte, Feld mit Knopf): So bestimmt
            // das Fenster die Breite, nie das Feld, und ein waagerechter Scrollbalken entsteht nicht.
            field.setMinimumSize(new Dimension(FIELD_MIN_WIDTH, field.getPreferredSize().height));
            add(field, right);
            // Die Hinweiszeile ist immer da (notfalls leer), damit ein Fehler Platz hat, ohne etwas zu verschieben.
            JTextArea hintLabel = Comic.hint(hint == null ? " " : hint);
            GridBagConstraints below = new GridBagConstraints();
            below.gridx = 1;
            below.gridy = y + 1;
            below.weightx = 1;
            below.anchor = GridBagConstraints.WEST;
            below.fill = GridBagConstraints.HORIZONTAL;
            below.insets = new Insets(1, 2, 0, 0);
            add(hintLabel, below);
            y += 2;
            JComponent key = field instanceof JPanel panel && panel.getComponentCount() > 0
                    && panel.getComponent(0) instanceof JComponent inner ? inner : field;
            rows.add(new Row(key, label, field, hintLabel, hint == null ? " " : hint));
            if (key instanceof JTextField textField) {
                onEdit(textField, () -> clear(key));
            }
        }

        boolean has(JComponent field) {
            return field != null && rows.stream().anyMatch(row -> row.key() == field && row.field().isVisible());
        }

        /** Gelbe Hinweise mit Link je Feld ({@link #warn}); liegen über der Hinweiszeile und ersetzen sie. */
        private final java.util.Map<JComponent, com.aresstack.spaceharvester.app.ui.controls.StatusLabel> notes =
                new java.util.HashMap<>();

        void error(JComponent field, String message) {
            for (Row row : rows) {
                if (row.key() == field) {
                    row.hint().setText(message);
                    row.hint().setToolTipText(message);
                    row.hint().setForeground(Comic.RED);
                    row.label().setForeground(Comic.RED);
                }
            }
        }

        /**
         * Ein gelber Hinweis unter dem Feld, das Wort {@code link} darin als Link ({@link
         * com.aresstack.spaceharvester.app.ui.controls.StatusLabel}: Maus, Tab, Enter, Bildschirmleser); ohne
         * {@code action} nur gelb.
         */
        void warn(JComponent field, String message, String link, Runnable action) {
            for (Row row : rows) {
                if (row.key() == field) {
                    com.aresstack.spaceharvester.app.ui.controls.StatusLabel note = notes.computeIfAbsent(field, key -> {
                        com.aresstack.spaceharvester.app.ui.controls.StatusLabel created =
                                new com.aresstack.spaceharvester.app.ui.controls.StatusLabel();
                        add(created, ((GridBagLayout) getLayout()).getConstraints(row.hint()));
                        return created;
                    });
                    note.show(new com.aresstack.spaceharvester.app.ui.controls.StatusNote(message,
                            com.aresstack.spaceharvester.app.ui.controls.StatusNote.Tone.WARNING, link, action));
                    note.setVisible(true);
                    row.hint().setVisible(false);
                    revalidate();
                    repaint();
                }
            }
        }

        void clearErrors() {
            rows.forEach(this::clear);
        }

        String error(JComponent field) {
            return rows.stream().filter(row -> row.key() == field && row.hint().getForeground() == Comic.RED)
                    .map(row -> row.hint().getText()).findFirst().orElse(null);
        }

        private void clear(JComponent key) {
            rows.stream().filter(row -> row.key() == key).forEach(this::clear);
        }

        private void clear(Row row) {
            com.aresstack.spaceharvester.app.ui.controls.StatusLabel note = notes.get(row.key());
            if (note != null && note.isVisible()) {
                note.setVisible(false);
                row.hint().setVisible(row.field().isVisible());
            }
            row.hint().setText(row.text());
            row.hint().setToolTipText(null);
            row.hint().setForeground(Comic.MUTED);
            row.label().setForeground(Comic.TEXT);
        }

        void label(JComponent field, String text) {
            rows.stream().filter(row -> row.key() == field).forEach(row -> row.label().setText(text));
        }

        /** Ersetzt den grauen Hinweis einer Zeile (auch den, zu dem ein Fehler zurückkehrt). */
        void hint(JComponent field, String text) {
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                if (row.key() == field) {
                    boolean error = row.hint().getForeground() == Comic.RED;
                    rows.set(i, new Row(row.key(), row.label(), row.field(), row.hint(), text));
                    if (!error) {
                        row.hint().setText(text);
                    }
                }
            }
        }

        void visible(JComponent field, boolean visible) {
            boolean found = false;
            for (Row row : rows) {
                if (row.key() == field || row.field() == field) {
                    row.label().setVisible(visible);
                    row.field().setVisible(visible);
                    row.hint().setVisible(visible);
                    found = true;
                }
            }
            if (!found) {
                // Eine Zeile über beide Spalten ({@link #wide}).
                field.setVisible(visible);
            }
        }
    }
}
