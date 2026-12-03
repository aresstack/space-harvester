package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.settings.AppSettingsLoader;
import com.aresstack.spaceharvester.app.settings.ConfigFileEditor;
import com.aresstack.spaceharvester.app.settings.Placeholders;
import com.aresstack.spaceharvester.app.settings.SecretVault;
import com.aresstack.spaceharvester.app.settings.SecretVaultTest;
import com.aresstack.spaceharvester.app.settings.SourceDraft;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JCheckBox;
import com.aresstack.spaceharvester.app.ui.controls.DurationField;
import javax.swing.JComboBox;
import javax.swing.JSpinner;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Die kleinen Dialoge am Stift einer Einstellung: Sie ändern genau ihre Einstellung in der Datei, legen Geheimnisse
 * nur im Tresor ab und lassen alles andere stehen.
 */
class SettingDialogsTest {

    @TempDir
    Path home;

    private AppContext context;
    private SecretVault vault;
    private Path config;

    @BeforeEach
    void start() throws Exception {
        config = home.resolve("app.yml");
        Files.writeString(config, """
                space-harvester-app:
                  data-directory: %s
                space-harvester:
                  sources:
                    # Kommentar bleibt stehen
                    - id: wiki
                      type: confluence
                      title: Firmenwiki
                      base-url: https://wiki.example.invalid
                      auth:
                        type: none
                """.formatted(home.resolve("data")));
        vault = new SecretVault(home.resolve("secrets"), new SecretVaultTest.FakeDpapi());
        context = new AppContext(new AppSettingsLoader(new Placeholders(name -> null), home), config, "test", vault);
        reload();
    }

    @AfterEach
    void shutdown() {
        if (context != null) {
            context.shutdown();
        }
    }

    @Test
    void loginKeepsTheTokenInTheVaultAndNeverInTheFile() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        String[] saved = new String[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.auth(null, context, editable(), id -> {
                saved[0] = id;
                done.countDown();
            });
            assertThat(combo(shell[0].body(), AiSettingsPanel.KEEPASS).getSelectedItem())
                    .as("ohne KeePass-Eintrag in der Datei: Manuell").isEqualTo(AiSettingsPanel.MANUAL);
            combo(shell[0].body(), "Personal Access Token").setSelectedItem("Personal Access Token");
            // Ohne Token wird nichts gespeichert; der Grund steht im Dialog.
            shell[0].save();
            assertThat(shell[0].feedback.text()).contains("Das Token fehlt");
            find(shell[0].body(), JPasswordField.class).get(0).setText("mein-token");
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(saved[0]).isEqualTo("wiki");
        assertThat(Files.readString(config)).contains("type: pat", "token: ${WIKI_TOKEN}", "# Kommentar bleibt")
                .doesNotContain("mein-token");
        assertThat(vault.has("wiki")).isTrue();
        assertThat(context.secrets().has("wiki")).isTrue();
    }

    @Test
    void loginFromKeePassWritesOnlyTheEntryNameAndKeepsTheTokenInTheSession() throws Exception {
        FakeKeePass keePass = new FakeKeePass();
        keePass.entries.put("PAT_Confluence", new String[] {"https://wiki.example.invalid", "pat-aus-keepass"});
        keePass.entries.put("Anderer", new String[] {"", "x"});
        context.keePass(new com.aresstack.spaceharvester.app.credentials.KeePassLink(keePass, () -> true));
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        List<JComboBox<?>> combos = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.auth(null, context, editable(), id -> done.countDown());
            JComboBox<?> origin = combo(shell[0].body(), AiSettingsPanel.KEEPASS);
            JComboBox<?> auth = combo(shell[0].body(), "Personal Access Token");
            // Reihenfolge wie im Assistenten: Zugangsdaten, Eintrag, Anmeldung.
            List<JComboBox> all = find(shell[0].body(), JComboBox.class);
            assertThat(all.indexOf(origin)).isLessThan(all.indexOf(auth));
            origin.setSelectedItem(AiSettingsPanel.KEEPASS);
            combos.add(origin);
            combos.add(auth);
        });
        await(() -> combo(shell[0].body(), "PAT_Confluence") != null);
        SwingUtilities.invokeAndWait(() -> combo(shell[0].body(), "PAT_Confluence").setSelectedItem("PAT_Confluence"));
        // Ohne Benutzer im Eintrag: Token vorbelegt, der Wert steht maskiert und schreibgeschützt im Feld.
        await(() -> find(shell[0].body(), JPasswordField.class).get(0).getPassword().length > 0);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(combos.get(1).getSelectedItem()).isEqualTo("Personal Access Token");
            JPasswordField token = find(shell[0].body(), JPasswordField.class).get(0);
            assertThat(new String(token.getPassword())).isEqualTo("pat-aus-keepass");
            assertThat(token.isEditable()).isFalse();
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("type: pat", "PAT_Confluence")
                .doesNotContain("pat-aus-keepass");
        assertThat(vault.has("wiki")).as("aus KeePass gelesen: nie im Tresor").isFalse();
        assertThat(context.secrets().has("wiki")).isTrue();
        assertThat(context.settings().keePassEntry("wiki")).isEqualTo("PAT_Confluence");

        // Zurück auf „Manuell“ mit eingetipptem Token: Der Eintragsname verschwindet aus der Datei.
        SettingDialogs.Shell[] again = new SettingDialogs.Shell[1];
        CountDownLatch manual = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            again[0] = SettingDialogs.auth(null, context, editable(), id -> manual.countDown());
            JComboBox<?> origin = combo(again[0].body(), AiSettingsPanel.KEEPASS);
            assertThat(origin.getSelectedItem()).isEqualTo(AiSettingsPanel.KEEPASS);
            origin.setSelectedItem(AiSettingsPanel.MANUAL);
            find(again[0].body(), JPasswordField.class).get(0).setText("getippt");
            again[0].save();
        });
        assertThat(manual.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(context.secrets().withoutLogin("wiki")).as("keine Zusatzfelder aus KeePass mehr").isFalse();
        assertThat(Files.readString(config)).doesNotContain("PAT_Confluence", "getippt");
        assertThat(vault.has("wiki")).isTrue();
    }

    @Test
    void certificateComesFromTheStoreWithItsFingerprint() throws Exception {
        List<CertificateChooser.Entry> store = List.of(
                new CertificateChooser.Entry("angelo", "CN=Angelo, O=Firma", new Date(System.currentTimeMillis()
                        + 86_400_000L), "AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01", true));
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.certificate(null, context, editable(), id -> done.countDown(), store);
            JComboBox<?> origin = find(shell[0].body(), JComboBox.class).get(0);
            assertThat(origin.getSelectedItem()).isEqualTo("Kein Client-Zertifikat");
            origin.setSelectedItem("Windows-Zertifikatsspeicher");
            // Ohne Auswahl gibt es nichts zu speichern.
            shell[0].save();
            assertThat(shell[0].feedback.text()).contains("Bitte ein Zertifikat");
            find(shell[0].body(), JTable.class).get(0).setRowSelectionInterval(0, 0);
            assertThat(texts(shell[0].body())).anyMatch(text -> text.contains("Fingerabdruck (SHA-1): AB:CD:EF"));
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("type: windows-my", "alias: \"angelo\"",
                "thumbprint: \"AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01\"");
    }

    @Test
    void serverCertificatesKeepTheCurrentChoiceAndExplainTheDifference() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.trust(null, context, editable(), id -> done.countDown());
            assertThat(shell[0].title()).startsWith("Serverzertifikate prüfen");
            assertThat(texts(shell[0].body())).anyMatch(text -> text.contains("unabhängig vom Client-Zertifikat"));
            List<JRadioButton> options = find(shell[0].body(), JRadioButton.class);
            // Ohne trust-bundle gilt das Vertrauen aller Quellen (network.tls); es bleibt gewählt.
            assertThat(options.get(0).getText()).startsWith("Wie für alle Quellen").contains("JVM-Truststore");
            assertThat(options.get(0).isSelected()).isTrue();
        });
        assertThat(Files.readString(config)).doesNotContain("trust-bundle");
    }

    @Test
    void serverCertificatesForAllSourcesGoToNetworkTls() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.tls(null, context, done::countDown);
            List<JCheckBox> boxes = find(shell[0].body(), JCheckBox.class);
            assertThat(boxes).hasSize(3);
            assertThat(boxes.get(0).isSelected()).as("JVM-Truststore").isTrue();
            boxes.get(1).setSelected(true);
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("  tls:", "use-jvm-default: true", "use-windows-root: true",
                "use-windows-ca-stores: false");
    }

    @Test
    void retriesStartWithTheDefaultsAndWriteJobsRetryForAllSources() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        String before = Files.readString(config);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.retry(null, context, done::countDown);
            List<javax.swing.JSpinner> spinners = find(shell[0].body(), javax.swing.JSpinner.class);
            List<JTextField> delays = find(shell[0].body(), JTextField.class).stream()
                    .filter(field -> !(field instanceof javax.swing.JFormattedTextField)).toList();
            assertThat(spinners.get(0).getValue()).as("weitere Versuche").isEqualTo(2);
            assertThat(spinners.get(1).getValue()).as("anhalten nach").isEqualTo(5);
            assertThat(delays).extracting(JTextField::getText).containsExactly("1s", "30s");
            delays.get(1).setText("200ms");
            shell[0].save();
            assertThat(shell[0].feedback.text()).contains("längste Wartezeit");
        });
        assertThat(Files.readString(config)).as("ungültig: nichts geschrieben").isEqualTo(before);
        SwingUtilities.invokeAndWait(() -> {
            List<javax.swing.JSpinner> spinners = find(shell[0].body(), javax.swing.JSpinner.class);
            List<JTextField> delays = find(shell[0].body(), JTextField.class).stream()
                    .filter(field -> !(field instanceof javax.swing.JFormattedTextField)).toList();
            spinners.get(0).setValue(4);
            spinners.get(1).setValue(7);
            delays.get(0).setText("500ms");
            delays.get(1).setText("20s");
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("  jobs:\n    retry:\n      max-attempts: 4",
                "initial-delay: 500ms", "max-delay: 20s", "pause-after-failures: 7", "# Kommentar bleibt stehen");
        assertThat(context.settings().jobLimits().retry()).isEqualTo(new com.aresstack.spaceharvester.application.jobs
                .RetrySettings(4, java.time.Duration.ofMillis(500), java.time.Duration.ofSeconds(20), 7));
    }

    @Test
    void retryDelaysAcceptMillisecondsSecondsAndMinutes() {
        assertThat(SettingDialogs.retryDelay("500ms")).isEqualTo(java.time.Duration.ofMillis(500));
        assertThat(SettingDialogs.retryDelay("2")).isEqualTo(java.time.Duration.ofSeconds(2));
        assertThat(SettingDialogs.retryDelay(" 1 m ")).isEqualTo(java.time.Duration.ofMinutes(1));
        assertThat(SettingDialogs.retryDelay("1m")).isEqualTo(java.time.Duration.ofMinutes(1));
        assertThat(SettingDialogs.retryDelay("bald")).isNull();
        assertThat(SettingDialogs.retrySummary(com.aresstack.spaceharvester.application.jobs.RetrySettings.DEFAULT))
                .isEqualTo("2 weitere Versuche (Wartezeit 1s bis 30s) · anhalten nach 5 Fehlern nacheinander");
        assertThat(SettingDialogs.retrySummary(new com.aresstack.spaceharvester.application.jobs.RetrySettings(0,
                java.time.Duration.ZERO, java.time.Duration.ZERO, 1)))
                .isEqualTo("keine Wiederholung · anhalten nach 1 Fehler nacheinander");
    }

    @Test
    void syncRulesOfOneSourceStartAsGlobalAndOnlyChangeThatSource() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.syncRules(null, context, "wiki", done::countDown);
            assertThat(find(shell[0].body(), JComboBox.class))
                    .filteredOn(box -> !SettingDialogs.PRESET_TITLE.equals(box.getName()))
                    .allMatch(box -> SettingDialogs.AS_GLOBAL.equals(box.getSelectedItem()));
            List<DurationField> durations = find(shell[0].body(), DurationField.class);
            assertThat(durations).as("Änderungssuche, Inventur, Frist, Sperrfrist").hasSize(4)
                    .allMatch(DurationField::isNone);
            assertThat(find(shell[0].body(), JSpinner.class)).as("Parallelität nur global")
                    .allMatch(spinner -> !spinner.isShowing());
            assertThat(texts(shell[0].body())).as("Hinweis nennt den globalen Wert")
                    .anyMatch(text -> text.endsWith("wie global: aus"));
            durations.get(1).spinner().setValue(1);
            durations.get(1).units().setSelectedItem("Tage");
            combo(shell[0].body(), SettingDialogs.SYNC_CACHE).setSelectedItem(SettingDialogs.SYNC_CACHE);
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("    sources:", "\"wiki\":", "inventory-interval: 1d",
                "mode: sync-cache", "# Kommentar bleibt stehen").doesNotContain("        interval:");
        assertThat(context.settings().syncRule("wiki").inventoryInterval()).isEqualTo(java.time.Duration.ofDays(1));
    }

    /** F37-2 (ADR 0037, Punkt 6): Voreinstellungen setzen die vorhandenen Regeln, Abweichungen heißen „Benutzerdefiniert“. */
    @Test
    void aPresetSetsTheExistingRulesAndAnyDeviationIsCustom() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.syncRules(null, context, "wiki", done::countDown);
            JComboBox<?> preset = find(shell[0].body(), JComboBox.class).stream()
                    .filter(box -> SettingDialogs.PRESET_TITLE.equals(box.getName())).findFirst().orElseThrow();
            assertThat(items(preset)).containsExactly("Vollständig", "Selektiv", SettingDialogs.CUSTOM_PRESET);
            preset.setSelectedItem("Vollständig");
            JComboBox<?> mode = combo(shell[0].body(), SettingDialogs.SYNC_CACHE);
            assertThat(mode.getSelectedItem()).isEqualTo(SettingDialogs.FULL);
            preset.setSelectedItem("Selektiv");
            assertThat(mode.getSelectedItem()).isEqualTo(SettingDialogs.SYNC_CACHE);
            assertThat(preset.getSelectedItem()).isEqualTo("Selektiv");
            mode.setSelectedItem(SettingDialogs.FULL);
            assertThat(preset.getSelectedItem()).as("FULL ohne Hintergrundfüllung").isEqualTo(SettingDialogs.CUSTOM_PRESET);
            mode.setSelectedItem(SettingDialogs.SYNC_CACHE);
            assertThat(preset.getSelectedItem()).isEqualTo("Selektiv");
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        var rule = context.settings().syncRule("wiki");
        assertThat(rule.mode()).isEqualTo(com.aresstack.spaceharvester.application.sync.SyncMode.SYNC_CACHE);
        assertThat(rule.backgroundFill()).isFalse();
        assertThat(rule.prefetchHits()).isFalse();
        assertThat(context.settings().syncPreset("wiki"))
                .contains(com.aresstack.spaceharvester.application.configuration.SyncPreset.SELECTIVE);
    }

    private static List<Object> items(JComboBox<?> box) {
        List<Object> items = new java.util.ArrayList<>();
        for (int i = 0; i < box.getItemCount(); i++) {
            items.add(box.getItemAt(i));
        }
        return items;
    }

    @Test
    void theGlobalSyncDialogWritesTheSharedKeysAndRejectsTooShortIntervals() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        String before = Files.readString(config);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.syncRules(null, context, null, done::countDown);
            assertThat(find(shell[0].body(), JComboBox.class))
                    .noneMatch(box -> SettingDialogs.AS_GLOBAL.equals(box.getSelectedItem()));
            List<DurationField> durations = find(shell[0].body(), DurationField.class);
            assertThat(durations).as("dazu die Aufbewahrung des Änderungsprotokolls").hasSize(5);
            assertThat(durations.get(4).value()).as("Standard ein Jahr").isEqualTo(java.time.Duration.ofDays(365));
            assertThat(durations.get(4).units().getSelectedItem()).isEqualTo("Jahre");
            assertThat(durations.get(4).units().getItemAt(0)).isEqualTo(SettingDialogs.UNLIMITED);
            assertThat(durations.get(0).isNone()).as("Änderungssuche aus").isTrue();
            assertThat(durations.get(0).units().getItemAt(0)).isEqualTo(SettingDialogs.OFF);
            assertThat(durations.get(3).value()).as("Sperrfrist 30 Tage").isEqualTo(java.time.Duration.ofDays(30));
            assertThat(durations.get(3).units().getSelectedItem()).isEqualTo("Tage");
            assertThat(durations.get(2).isEnabled()).as("Frist bei „Immer Version prüfen“ aus").isFalse();
            durations.get(0).spinner().setValue(30);
            durations.get(0).units().setSelectedItem("Sekunden");
            shell[0].save();
            assertThat(shell[0].feedback.text()).contains("mindestens eine Minute");
        });
        assertThat(Files.readString(config)).isEqualTo(before);
        SwingUtilities.invokeAndWait(() -> {
            List<DurationField> durations = find(shell[0].body(), DurationField.class);
            durations.get(0).units().setSelectedItem("Minuten");
            combo(shell[0].body(), SettingDialogs.TIMED_WITH_CHECK).setSelectedItem(SettingDialogs.TIMED_WITH_CHECK);
            assertThat(durations.get(2).isEnabled()).isTrue();
            durations.get(2).spinner().setValue(6);
            durations.get(2).units().setSelectedItem("Stunden");
            combo(shell[0].body(), SettingDialogs.CATALOG_ONLY).setSelectedItem(SettingDialogs.FULL);
            durations.get(4).spinner().setValue(90);
            durations.get(4).units().setSelectedItem("Tage");
            List<JComboBox> combos = find(shell[0].body(), JComboBox.class);
            JComboBox<?> showAfter = combos.getLast();
            assertThat(showAfter.getSelectedItem()).as("„Nach dem Update Änderungen anzeigen“, Standard aus")
                    .isEqualTo(SettingDialogs.OFF);
            showAfter.setSelectedItem(SettingDialogs.ON);
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(context.settings().cache().changeLog().retention()).isEqualTo(java.time.Duration.ofDays(90));
        assertThat(context.settings().cache().changeLog().showAfterUpdate()).isTrue();
        assertThat(Files.readString(config)).contains("    interval: 30m", "    mode: full", "    max-age: 6h",
                "    change-log:\n      retention: 90d",
                "    version-check: true", "    withheld-retention: 30d", "# Kommentar bleibt stehen")
                .doesNotContain("inventory-interval:", "    sources:", "\n\n    interval");
        assertThat(context.settings().problems()).isEmpty();
        assertThat(context.settings().sync().interval()).isEqualTo(java.time.Duration.ofMinutes(30));
        assertThat(context.settings().sync().inventoryInterval()).isNull();
        assertThat(context.settings().cache().maxAge()).isEqualTo(java.time.Duration.ofHours(6));
    }

    @Test
    void proxyAppliesToAllSourcesAndRejectsIncompleteInput() throws Exception {
        SettingDialogs.Shell[] shell = new SettingDialogs.Shell[1];
        CountDownLatch done = new CountDownLatch(1);
        String before = Files.readString(config);
        SwingUtilities.invokeAndWait(() -> {
            shell[0] = SettingDialogs.proxy(null, context, null, done::countDown);
            assertThat(texts(shell[0].body())).anyMatch(text -> text.contains("gelten für alle Quellen"));
            assertThat(find(shell[0].body(), JTextField.class).stream().map(JTextField::getText))
                    .contains("https://wiki.example.invalid");
            JComboBox<?> mode = find(shell[0].body(), JComboBox.class).get(0);
            mode.setSelectedItem(SettingDialogs.proxyLabel(
                    com.aresstack.spaceharvester.source.network.ProxySettings.Mode.MANUAL_PROXY));
            shell[0].save();
            assertThat(shell[0].feedback.text()).contains("Proxy-Host");
        });
        assertThat(Files.readString(config)).isEqualTo(before);
        SwingUtilities.invokeAndWait(() -> {
            List<JTextField> fields = find(shell[0].body(), JTextField.class);
            fields.get(1).setText("proxy.example.invalid");
            fields.get(2).setText("8080");
            shell[0].save();
        });
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(Files.readString(config)).contains("mode: manual-proxy", "proxy-host: \"proxy.example.invalid\"",
                "proxy-port: 8080", "id: wiki");
    }

    @Test
    void releaseCheckboxesWriteTheSourceReleaseAndLeaveUntouchedOnesToTheFile() throws Exception {
        AiSettingsPanel[] panel = new AiSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new AiSettingsPanel(context);
            assertThat(panel[0].releaseBoxes()).as("die Quelle und die E-Akte").hasSize(2);
            assertThat(panel[0].releaseBoxes().get(0).getText()).as("Anzeigename der Quelle").isEqualTo("Firmenwiki");
            assertThat(panel[0].releaseBoxes().get(0).isSelected()).isFalse();
            assertThat(panel[0].draft().externalProcessingSources()).isEmpty();
            panel[0].releaseBoxes().get(0).doClick();
            assertThat(panel[0].draft().externalProcessingSources()).as("angeklickt: freigegeben").containsExactly("wiki");
            assertThat(panel[0].changed()).isTrue();
        });
        // Ein nicht angefasstes Häkchen überschreibt nicht, was das Quellenformular inzwischen in die Datei schrieb.
        SwingUtilities.invokeAndWait(() -> {
            AiSettingsPanel fresh = new AiSettingsPanel(context);
            assertThat(fresh.releaseBoxes().get(0).isSelected()).isFalse();
            assertThat(fresh.changed()).isFalse();
        });
        Files.writeString(config, Files.readString(config).replace("space-harvester:\n", "space-harvester:\n  ai:\n"
                + "    external-processing-sources: [wiki]\n"));
        reload();
        SwingUtilities.invokeAndWait(() -> {
            AiSettingsPanel stale = panel[0];
            // Das Häkchen dieses Panels ist angeklickt (an) – und die Datei sagt inzwischen ebenfalls an.
            assertThat(stale.draft().externalProcessingSources()).containsExactly("wiki");
            AiSettingsPanel untouched = new AiSettingsPanel(context);
            assertThat(untouched.releaseBoxes().get(0).isSelected()).as("aus der Datei").isTrue();
            assertThat(untouched.changed()).isFalse();
        });
    }

    @Test
    void theEakteHasItsOwnReleaseLineOffByDefault() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AiSettingsPanel panel = new AiSettingsPanel(context);
            javax.swing.JCheckBox eakte = panel.releaseBoxes().get(panel.releaseBoxes().size() - 1);
            assertThat(eakte.getText()).isEqualTo(AiSettingsPanel.EAKTE_TITLE);
            assertThat(eakte.isSelected()).as("Standard aus, wie bisher").isFalse();
            eakte.doClick();
            assertThat(panel.draft().externalProcessingSources()).as("dieselbe Liste in der Datei")
                    .containsExactly("eakte");
            assertThat(AiSettingsPanel.releasedText(context.settings(), List.of("eakte")))
                    .isEqualTo("1 von 2 Quellen: E-Akte");
        });
    }

    @Test
    void aiSettingsKeepTheApiKeyInItsOwnVaultAndNeverInTheFile() throws Exception {
        AiSettingsPanel[] panel = new AiSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new AiSettingsPanel(context);
            panel[0].access.setSelectedItem(AiSettingsPanel.MANUAL);
            // Die Freigabe gehört zur Quelle; hier steht nur, wie viele freigegeben sind.
            assertThat(panel[0].releaseBoxes()).as("Vorgabe: keine Quelle freigegeben").allMatch(box -> !box.isSelected());
            panel[0].baseUrl.setText("sk-abcdefghijklmnopqrstuvwxyz0123");
            panel[0].save.doClick();
            assertThat(panel[0].feedback.text()).as("Schlüssel im Adressfeld").contains("wie ein API-Key");
            panel[0].baseUrl.setText("kein-link");
            panel[0].save.doClick();
            assertThat(panel[0].feedback.text()).contains("http://");
            panel[0].baseUrl.setText("https://ki.example.invalid/v1");
            panel[0].embeddingModel.setText("text-embedding-3-small");
            // Mit Dimension misst Speichern nichts beim (hier nicht erreichbaren) Dienst.
            panel[0].dimensions.setText("1536");
            panel[0].apiKey.setText("sk-geheim");
            panel[0].save.doClick();
        });
        long until = System.currentTimeMillis() + 30_000;
        String[] text = {""};
        while (!text[0].contains("übernommen") && System.currentTimeMillis() < until) {
            Thread.sleep(50);
            SwingUtilities.invokeAndWait(() -> text[0] = panel[0].feedback.text());
        }
        assertThat(text[0]).contains("KI-Einstellungen übernommen");

        String file = Files.readString(config);
        assertThat(file).contains("base-url: \"https://ki.example.invalid/v1\"", "# Kommentar bleibt")
                .doesNotContain("sk-geheim", "api-key");
        assertThat(context.settings().ai().configured()).isTrue();
        assertThat(context.settings().ai().externalProcessingSources()).isEmpty();
        assertThat(vault.has("api-key")).as("nicht im Tresor der Quellen").isFalse();
        assertThat(new String(context.aiVault().load(AiSettingsPanel.KEY_ID, AiSettingsPanel.KEY_LOGIN)))
                .isEqualTo("sk-geheim");
        assertThat(context.aiKeyAvailable()).isTrue();
        SwingUtilities.invokeAndWait(() -> assertThat(panel[0].apiKey.getPassword()).isEmpty());
    }

    /** Ein Passwortspeicher wie KeePass im Speicher: Titel, Adresse, Passwort. */
    static class FakeKeePass implements com.aresstack.enterpriseai.adyton.SecretVault {
        final Map<String, String[]> entries = new java.util.LinkedHashMap<>();

        @Override
        public List<com.aresstack.enterpriseai.adyton.VaultEntry> list() {
            return entries.entrySet().stream().map(e -> new com.aresstack.enterpriseai.adyton.VaultEntry(e.getKey(),
                    "", e.getValue()[0], Map.of())).toList();
        }

        @Override
        public com.aresstack.enterpriseai.adyton.VaultEntryDraft read(String title)
                throws com.aresstack.enterpriseai.adyton.SecretUnavailableException {
            String[] entry = entries.get(title);
            if (entry == null) {
                throw new com.aresstack.enterpriseai.adyton.SecretUnavailableException(
                        com.aresstack.enterpriseai.adyton.SecretUnavailableException.Reason.NOT_FOUND, null, title);
            }
            return new com.aresstack.enterpriseai.adyton.VaultEntryDraft(title, "", entry[1].toCharArray(), entry[0],
                    Map.of());
        }

        @Override
        public void save(com.aresstack.enterpriseai.adyton.VaultEntryDraft entry) {
            create(entry);
        }

        @Override
        public void create(com.aresstack.enterpriseai.adyton.VaultEntryDraft entry) {
            entries.put(entry.title(), new String[] {entry.location(), new String(entry.copyPassword())});
        }

        @Override
        public void remove(String title) {
            entries.remove(title);
        }
    }

    @Test
    void keePassIsPreselectedWhenASourceAlreadyUsesItEvenIfNotPaired() throws Exception {
        boolean[] paired = {false};
        context.keePass(new com.aresstack.spaceharvester.app.credentials.KeePassLink(new FakeKeePass(),
                () -> paired[0]));
        Files.writeString(config, Files.readString(config).replace("space-harvester-app:\n",
                "space-harvester-app:\n  source-keepass-entries:\n    wiki: Wiki-Zugang\n"));
        reload();
        AiSettingsPanel[] panel = new AiSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new AiSettingsPanel(context);
            assertThat(panel[0].access.getSelectedItem()).as("Quelle bezieht aus KeePass: KeePass vorgewählt")
                    .isEqualTo(AiSettingsPanel.KEEPASS);
        });
    }

    @Test
    void keePassWhenPairedAndOnlyTheEntryNameReachesTheFile() throws Exception {
        FakeKeePass keePass = new FakeKeePass();
        keePass.entries.put("Enterprise AI API", new String[] {"https://kp.example.invalid/v1", "sk-aus-keepass"});
        boolean[] paired = {false};
        context.keePass(new com.aresstack.spaceharvester.app.credentials.KeePassLink(keePass, () -> paired[0]));
        AiSettingsPanel[] panel = new AiSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new AiSettingsPanel(context);
            assertThat(panel[0].access.getSelectedItem()).as("nicht gekoppelt: Manuell")
                    .isEqualTo(AiSettingsPanel.MANUAL);
            panel[0].access.setSelectedItem(AiSettingsPanel.KEEPASS);
            // Nicht gekoppelt: „Koppeln“ im Eintragsfeld, Hinweis an Ort und Stelle; die Kopplung selbst steht unter
            // Sicherheit › KeePass, nicht mehr als eigene Zeile hier.
            assertThat(panel[0].pair.getText()).isEqualTo(KeePassPairingPanel.PAIR);
            assertThat(panel[0].rows.hint(panel[0].entryRow)).startsWith("Nicht gekoppelt");
            assertThat(panel[0].rows.shows(panel[0].entryRow)).isTrue();
            // Schon gekoppelt: KeePass vorgewählt, die Kopplung gilt weiter; der Knopf lädt nur noch die Einträge.
            paired[0] = true;
            panel[0] = new AiSettingsPanel(context);
            assertThat(panel[0].access.getSelectedItem()).isEqualTo(AiSettingsPanel.KEEPASS);
            assertThat(panel[0].pair.getText()).isEqualTo(AiSettingsPanel.LOAD_ENTRIES);
            assertThat(panel[0].rows.hint(panel[0].entryRow)).isEqualTo(AiSettingsPanel.ENTRY_HINT);
            assertThat(panel[0].entry.isEditable()).isTrue();
            panel[0].pair.doClick();
        });
        await(() -> panel[0].baseUrl.getText().equals("https://kp.example.invalid/v1"));
        // Der Key des Eintrags steht gelesen, maskiert und schreibgeschützt im Feld, zählt aber nicht als eingetippt.
        await(() -> panel[0].keyFromKeePass);
        SwingUtilities.invokeAndWait(() -> {
            assertThat(new String(panel[0].apiKey.getPassword())).isEqualTo("sk-aus-keepass");
            assertThat(panel[0].apiKey.isEditable()).isFalse();
            assertThat(panel[0].rows.hint(panel[0].apiKey)).startsWith("Aus KeePass gelesen");
            assertThat(panel[0].typedKey()).isEmpty();
            assertThat(panel[0].rows.hint(panel[0].entryRow)).startsWith("Gekoppelt · 1 Eintrag lesbar");
            assertThat(panel[0].titles).containsExactly("Enterprise AI API");
            panel[0].embeddingModel.setText("text-embedding-3-small");
            panel[0].dimensions.setText("1536");
            panel[0].save.doClick();
        });
        awaitFeedback(panel[0], "übernommen");
        assertThat(Files.readString(config)).contains("ai-access: keepass", "ai-keepass-entry: \"Enterprise AI API\"",
                "base-url: \"https://kp.example.invalid/v1\"").doesNotContain("sk-aus-keepass");
        assertThat(context.aiVault().has(AiSettingsPanel.KEY_ID, AiSettingsPanel.KEY_LOGIN)).isFalse();
        assertThat(context.aiKeyAvailable()).isTrue();
        assertThat(new String(context.storedAiKey())).as("der Core erhält den Key aus KeePass")
                .isEqualTo("sk-aus-keepass");

        // Ein neuer Name legt den Eintrag mit Basisadresse und Key in KeePass an.
        SwingUtilities.invokeAndWait(() -> {
            panel[0].entry.getEditor().setItem("Mein Dienst");
            panel[0].save.doClick();
            assertThat(panel[0].feedback.text()).contains("API-Key fehlt");
            assertThat(panel[0].apiKey.getPassword()).as("der Key des alten Eintrags ist aus dem Feld").isEmpty();
            assertThat(panel[0].apiKey.isEditable()).isTrue();
            panel[0].apiKey.setText("sk-neu");
            panel[0].save.doClick();
        });
        await(() -> keePass.entries.containsKey("Mein Dienst"));
        assertThat(keePass.entries.get("Mein Dienst")).containsExactly("https://kp.example.invalid/v1", "sk-neu");
        await(() -> context.settings().aiAccess().entry() != null
                && context.settings().aiAccess().entry().equals("Mein Dienst"));
        assertThat(Files.readString(config)).doesNotContain("sk-neu");

        // Nach dem Wechsel auf „Manuell“ geht nie der KeePass-Key an eine neu eingetragene Adresse.
        com.aresstack.spaceharvester.app.settings.AiAccess manual = new com.aresstack.spaceharvester.app.settings
                .AiAccess(com.aresstack.spaceharvester.app.settings.AiAccess.Mode.MANUAL, null);
        assertThat(panel[0].currentKey(new char[0], manual, false)).isNull();

        // Gekoppelt, aber der Eintrag ist weg: kein Key, auch wenn die Kopplung steht.
        keePass.entries.remove("Mein Dienst");
        CountDownLatch reloaded = new CountDownLatch(1);
        context.reload(reloaded::countDown);
        assertThat(reloaded.await(30, TimeUnit.SECONDS)).isTrue();
        assertThat(context.aiKeyAvailable()).isFalse();
    }

    @Test
    void aKeePassEntryWithoutPasswordStopsSavingWithAClearMessage() throws Exception {
        FakeKeePass keePass = new FakeKeePass();
        keePass.entries.put("Ohne Key", new String[] {"https://kp.example.invalid/v1", ""});
        context.keePass(new com.aresstack.spaceharvester.app.credentials.KeePassLink(keePass, () -> true));
        AiSettingsPanel[] panel = new AiSettingsPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            panel[0] = new AiSettingsPanel(context);
            panel[0].access.setSelectedItem(AiSettingsPanel.KEEPASS);
            panel[0].pair.doClick();
        });
        await(() -> panel[0].titles.contains("Ohne Key"));
        SwingUtilities.invokeAndWait(() -> panel[0].entry.setSelectedItem("Ohne Key"));
        await(() -> Boolean.FALSE.equals(panel[0].keePassKeyPresent));
        SwingUtilities.invokeAndWait(() -> {
            assertThat(panel[0].rows.hint(panel[0].apiKey)).contains("„Ohne Key“ hat kein Passwort");
            assertThat(panel[0].apiKey.getPassword()).isEmpty();
            panel[0].embeddingModel.setText("text-embedding-3-small");
            panel[0].dimensions.setText("1536");
            panel[0].save.doClick();
        });
        awaitFeedback(panel[0], "API-Key fehlt");
        assertThat(Files.readString(config)).doesNotContain("ai-keepass-entry");
        // Passwort in KeePass nachgetragen: Der nächste Versuch liest es neu und speichert.
        keePass.entries.put("Ohne Key", new String[] {"https://kp.example.invalid/v1", "sk-nachgetragen"});
        SwingUtilities.invokeAndWait(() -> panel[0].save.doClick());
        awaitFeedback(panel[0], "übernommen");
        assertThat(Files.readString(config)).contains("ai-keepass-entry: \"Ohne Key\"").doesNotContain("sk-nachgetragen");
    }

    @Test
    void modelsComeFromTheServiceAndSavingMeasuresTheDimension() throws Exception {
        List<String> authorizations = new java.util.concurrent.CopyOnWriteArrayList<>();
        com.sun.net.httpserver.HttpServer service = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/v1/models", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            respond(exchange, """
                    {"object":"list","data":[
                      {"id":"text-embedding-3-small","capabilities":["embeddings"]},
                      {"id":"gpt-x","capabilities":["chat"]}]}""");
        });
        service.createContext("/v1/embeddings", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            exchange.getRequestBody().readAllBytes();
            respond(exchange, """
                    {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.6,0.8,0.0]}]}""");
        });
        service.start();
        try {
            AiSettingsPanel[] panel = new AiSettingsPanel[1];
            SwingUtilities.invokeAndWait(() -> {
                panel[0] = new AiSettingsPanel(context);
                panel[0].access.setSelectedItem(AiSettingsPanel.MANUAL);
                assertThat(panel[0].pickEmbedding.isEnabled()).as("erst nach „Modelle laden“").isFalse();
                panel[0].baseUrl.setText("http://127.0.0.1:" + service.getAddress().getPort() + "/v1");
                panel[0].apiKey.setText("sk-geheim");
                panel[0].loadModels.doClick();
            });
            awaitFeedback(panel[0], "Modelle geladen");
            SwingUtilities.invokeAndWait(() -> {
                assertThat(panel[0].choices(com.aresstack.spaceharvester.ai.AiModel.EMBEDDING))
                        .extracting(com.aresstack.spaceharvester.ai.AiModel::id)
                        .containsExactly("text-embedding-3-small");
                assertThat(panel[0].pickEmbedding.isEnabled()).isTrue();
                // Vorgewählt wie im Enterprise AI Client: ohne Vorzugsmodell im Angebot das erste passende.
                assertThat(panel[0].embeddingModel.getText()).isEqualTo("text-embedding-3-small");
                assertThat(panel[0].chatModel.getText()).isEqualTo("gpt-x");
                assertThat(panel[0].advancedOpen()).as("Abschnittsgröße und Überlappung eingeklappt").isFalse();
                panel[0].advanced.doClick();
                assertThat(panel[0].advancedOpen()).isTrue();
                panel[0].rerankModel.setText("bge-reranker");
                // Gespeichert im Reiter „Modelle“; derselbe Block wie im Reiter „KI-Dienst“.
                panel[0].saveModels.doClick();
            });
            awaitFeedback(panel[0], "übernommen");

            assertThat(Files.readString(config)).contains("embedding-model: \"text-embedding-3-small\"",
                    "chat-model: \"gpt-x\"", "embedding-dimensions: 3", "rerank-model: \"bge-reranker\"")
                    .doesNotContain("sk-geheim");
            assertThat(context.settings().ai().embeddingDimensions()).isEqualTo(3);
            assertThat(authorizations).hasSize(2).containsOnly("Bearer sk-geheim");
            assertThat(context.runtime().workspace().semanticSearch()).as("Dienst, Modell und Dimension").isTrue();
        } finally {
            service.stop(0);
        }
    }

    @Test
    void anOllamaServerNeedsNoKeyAndReportsItsModelsWithTheirCapabilities() throws Exception {
        List<String> authorizations = new java.util.concurrent.CopyOnWriteArrayList<>();
        com.sun.net.httpserver.HttpServer service = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/api/tags", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            respond(exchange, """
                    {"models":[{"name":"gemma4:12b","model":"gemma4:12b"},{"name":"bge-m3:latest","model":"bge-m3:latest"}]}""");
        });
        service.createContext("/api/show", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            respond(exchange, body.contains("gemma4") ? "{\"capabilities\":[\"completion\",\"vision\"]}"
                    : "{\"capabilities\":[\"embedding\"]}");
        });
        service.createContext("/v1/embeddings", exchange -> {
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            exchange.getRequestBody().readAllBytes();
            respond(exchange, """
                    {"object":"list","data":[{"object":"embedding","index":0,"embedding":[0.6,0.8,0.0,0.0]}]}""");
        });
        service.start();
        try {
            AiSettingsPanel[] panel = new AiSettingsPanel[1];
            SwingUtilities.invokeAndWait(() -> {
                panel[0] = new AiSettingsPanel(context);
                panel[0].access.setSelectedItem(AiSettingsPanel.MANUAL);
                panel[0].apiKey.setText("sk-nicht-fuer-ollama");
                panel[0].provider.setSelectedItem(com.aresstack.spaceharvester.ai.AiProvider.OLLAMA.displayName());
                assertThat(panel[0].rows.shows(panel[0].apiKey)).as("ohne API-Key").isFalse();
                assertThat(panel[0].rows.shows(panel[0].access)).as("ohne Zugangsdaten").isFalse();
                assertThat(panel[0].baseUrl.getText()).as("Server dieses Rechners vorbelegt")
                        .isEqualTo("http://localhost:11434");
                assertThat(panel[0].rows.hint(panel[0].baseUrl)).contains("Ollama");
                assertThat(panel[0].rows.shows(panel[0].contextTokens)).as("Kontextlänge nur bei Ollama").isTrue();
                panel[0].contextTokens.setText("16384");
                panel[0].baseUrl.setText("http://127.0.0.1:" + service.getAddress().getPort());
                panel[0].loadModels.doClick();
            });
            awaitFeedback(panel[0], "Modelle geladen");
            SwingUtilities.invokeAndWait(() -> {
                assertThat(panel[0].choices(com.aresstack.spaceharvester.ai.AiModel.VISION))
                        .extracting(com.aresstack.spaceharvester.ai.AiModel::id).containsExactly("gemma4:12b");
                assertThat(panel[0].choices(com.aresstack.spaceharvester.ai.AiModel.EMBEDDING))
                        .extracting(com.aresstack.spaceharvester.ai.AiModel::id).containsExactly("bge-m3:latest");
                panel[0].embeddingModel.setText("bge-m3:latest");
                panel[0].visionModel.setText("gemma4:12b");
                panel[0].save.doClick();
            });
            awaitFeedback(panel[0], "übernommen");

            assertThat(Files.readString(config)).contains("provider: \"ollama\"", "embedding-dimensions: 4",
                    "vision-model: \"gemma4:12b\"", "context-tokens: 16384").doesNotContain("sk-nicht-fuer-ollama");
            assertThat(context.settings().ai().provider()).isEqualTo(com.aresstack.spaceharvester.ai.AiProvider.OLLAMA);
            assertThat(context.aiVault().has(AiSettingsPanel.KEY_ID, AiSettingsPanel.KEY_LOGIN))
                    .as("kein Key im Tresor").isFalse();
            assertThat(authorizations).hasSize(2).containsOnly("null");
            assertThat(context.runtime().workspace().semanticSearch()).isTrue();
            SwingUtilities.invokeAndWait(() -> {
                AiSettingsPanel fresh = new AiSettingsPanel(context);
                assertThat(fresh.ollamaChosen()).isTrue();
                assertThat(fresh.rows.shows(fresh.apiKey)).isFalse();
                assertThat(fresh.changed()).isFalse();
                fresh.provider.setSelectedItem(com.aresstack.spaceharvester.ai.AiProvider.OPENAI_COMPATIBLE.displayName());
                assertThat(fresh.rows.shows(fresh.apiKey)).isTrue();
                // Die Kontextlänge gilt für jeden Dienst (Textmenge des Chats), gesendet wird sie nur an Ollama.
                assertThat(fresh.rows.shows(fresh.contextTokens)).isTrue();
                assertThat(fresh.changed()).isTrue();
            });
        } finally {
            service.stop(0);
        }
    }

    static void await(BooleanSupplier condition) throws Exception {
        long until = System.currentTimeMillis() + 30_000;
        boolean[] met = {false};
        while (System.currentTimeMillis() < until) {
            SwingUtilities.invokeAndWait(() -> met[0] = condition.getAsBoolean());
            if (met[0]) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Bedingung nicht erfüllt");
    }

    private static void awaitFeedback(AiSettingsPanel panel, String expected) throws Exception {
        long until = System.currentTimeMillis() + 30_000;
        String[] text = {""};
        while (!text[0].contains(expected) && System.currentTimeMillis() < until) {
            Thread.sleep(50);
            SwingUtilities.invokeAndWait(() -> text[0] = panel.feedback.text() + "\n" + panel.modelsFeedback.text());
        }
        assertThat(text[0]).contains(expected);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Test
    void theOutputDirectoryIsSavedWithoutRestartingTheRuntime() throws Exception {
        var before = context.runtime();
        Path chosen = home.resolve("ausgabe");
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.outputDirectory(chosen, done::countDown,
                error -> { throw new AssertionError(error); }));
        assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();

        assertThat(context.settings().outputDirectory()).isEqualTo(chosen);
        assertThat(context.runtime()).as("keine Rückfrage, kein Neustart").isSameAs(before);
        assertThat(Files.readString(config)).contains("output-directory:", "# Kommentar bleibt");
    }

    private SourceDraft.Editable editable() {
        try {
            return new ConfigFileEditor(context.loader()).editable(config, "wiki");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void reload() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> context.reload(started::countDown));
        assertThat(started.await(30, TimeUnit.SECONDS)).isTrue();
    }

    private static List<String> texts(Container container) {
        List<String> texts = new ArrayList<>();
        find(container, javax.swing.JLabel.class).forEach(label -> texts.add(label.getText()));
        find(container, javax.swing.JTextArea.class).forEach(area -> texts.add(area.getText()));
        return texts;
    }

    /** Die Auswahl, die {@code item} anbietet, oder {@code null}. */
    private static JComboBox<?> combo(Container container, Object item) {
        for (JComboBox<?> combo : find(container, JComboBox.class)) {
            for (int i = 0; i < combo.getItemCount(); i++) {
                if (item.equals(combo.getItemAt(i))) {
                    return combo;
                }
            }
        }
        return null;
    }

    private static <T> List<T> find(Container container, Class<T> type) {
        List<T> found = new ArrayList<>();
        for (Component child : container.getComponents()) {
            if (type.isInstance(child)) {
                found.add(type.cast(child));
            }
            if (child instanceof Container nested) {
                found.addAll(find(nested, type));
            }
        }
        return found;
    }

    @Test
    void cacheDurationsAreReadLikeTheConfigurationFile() {
        assertThat(SettingDialogs.duration("0")).isEqualTo(java.time.Duration.ZERO);
        assertThat(SettingDialogs.duration(" 30m ")).isEqualTo(java.time.Duration.ofMinutes(30));
        assertThat(SettingDialogs.duration("6H")).isEqualTo(java.time.Duration.ofHours(6));
        assertThat(SettingDialogs.duration("1d")).isEqualTo(java.time.Duration.ofDays(1));
        assertThat(SettingDialogs.duration("bald")).isNull();
        assertThat(SettingDialogs.duration("-1h")).isNull();
        assertThat(SettingDialogs.days("30")).isEqualTo(java.time.Duration.ofDays(30));
        assertThat(SettingDialogs.days("12h")).as("kürzere Fristen bleiben").isEqualTo(java.time.Duration.ofHours(12));
    }

    @Test
    void theThreeRefreshStrategiesMapToCacheFreshness() {
        java.time.Duration month = java.time.Duration.ofDays(30);
        assertThat(SettingDialogs.refreshStrategy(com.aresstack.spaceharvester.app.settings.AppSettings.Cache.DEFAULT))
                .isEqualTo(SettingDialogs.ALWAYS_CHECK);
        assertThat(SettingDialogs.refreshStrategy(new com.aresstack.spaceharvester.app.settings.AppSettings.Cache(
                java.time.Duration.ofHours(6), false, month))).isEqualTo(SettingDialogs.TIMED_WITHOUT_CHECK);
        assertThat(SettingDialogs.refreshStrategy(new com.aresstack.spaceharvester.app.settings.AppSettings.Cache(
                java.time.Duration.ofHours(6), true, month))).isEqualTo(SettingDialogs.TIMED_WITH_CHECK);
    }
}
