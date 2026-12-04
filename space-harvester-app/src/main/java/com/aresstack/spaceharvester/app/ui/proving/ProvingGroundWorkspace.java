package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserExecutables;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.player.JavaTestClass;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.app.ui.controls.MessagePlate;
import com.aresstack.spaceharvester.app.ui.controls.RememberedShare;
import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import javax.swing.JFileChooser;
import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.chat.browser.BrowserSettings;
import com.aresstack.spaceharvester.app.credentials.KeePassLink;
import com.aresstack.spaceharvester.app.proving.KeePassTestCredentials;
import com.aresstack.spaceharvester.app.proving.ProvingGroundRuns;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.AppTimeouts;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.FindBar;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.controls.HelpButton;
import com.aresstack.spaceharvester.app.ui.Texts;
import com.aresstack.spaceharvester.app.ui.controls.CenterOffer;
import com.aresstack.spaceharvester.app.ui.controls.ComicDivider;
import com.aresstack.spaceharvester.app.ui.controls.NavigationTree;
import com.aresstack.spaceharvester.app.ui.controls.FolderField;
import com.aresstack.spaceharvester.app.ui.controls.LeftSidebarPane;
import com.aresstack.spaceharvester.app.ui.controls.SideHead;
import com.aresstack.spaceharvester.app.ui.controls.StatusLabel;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.app.ui.deck.DeckBars;
import com.aresstack.spaceharvester.app.ui.perspective.Perspective;
import com.aresstack.spaceharvester.app.ui.perspective.Perspectives;
import com.aresstack.spaceharvester.provingground.model.StepBinding;
import com.aresstack.spaceharvester.provingground.model.StepRole;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestCaseEntry;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.model.TestSuite;
import com.aresstack.spaceharvester.provingground.player.StepResult;
import com.aresstack.spaceharvester.provingground.run.CaseRunResult;
import com.aresstack.spaceharvester.provingground.run.ProjectRunResult;
import com.aresstack.spaceharvester.provingground.run.StoredSecrets;
import com.aresstack.spaceharvester.provingground.store.ProjectFile;
import com.aresstack.spaceharvester.provingground.store.TestCaseFile;
import com.aresstack.spaceharvester.provingground.store.WebsiteLibrary;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.site.LoginAdapter;
import com.aresstack.spaceharvester.provingground.site.LoginAdapters;
import com.aresstack.spaceharvester.provingground.site.LoginProbe;
import com.aresstack.spaceharvester.provingground.site.Website;
import com.aresstack.spaceharvester.app.proving.WebsiteBook;
import com.aresstack.spaceharvester.app.ui.controls.BusyOverlay;
import com.aresstack.spaceharvester.app.ui.sites.WebsiteEditor;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javax.swing.DefaultCellEditor;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

/**
 * Die Perspektive Proving Ground (#1153), erste Ausbaustufe: links das Testprojekt (Ordner mit {@code projekt.json}
 * und den Playwright-JSONL-Dateien) als Baum Projekt › Suiten › Testfälle, rechts die Schritte des gewählten
 * Testfalls mit Rolle (Given/When/Then), Benutzer und Beschreibung, oben rechts Ausführen und Abbrechen. Ausgeführt
 * wird, was im Baum gewählt ist (Testfall, Suite oder das ganze Projekt), im Browser aus Einstellungen › Browser; die
 * Zugangsdaten der Testbenutzer kommen erst im Lauf aus KeePass.
 *
 * <p>Aufnehmen mit dem originalen Playwright-Recorder: ● nimmt in den gewählten Testfall auf (hängt an) oder, ist eine
 * Suite gewählt, in einen neuen; ❚❚ hält an und nimmt wieder auf, ■ beendet und speichert. Bearbeiten: Rolle, Benutzer
 * und Beschreibung direkt in der Tabelle (das Fachliche hängt an der Schritt-ID und bleibt beim Verschieben richtig
 * zugeordnet), ▲ ▼ verschieben, der Papierkorb löscht. Jede Änderung wird sofort gespeichert.</p>
 */
public final class ProvingGroundWorkspace extends JPanel {

    /** Wo der Ordner des Testprojekts gemerkt wird (App-Zustand). */
    static final String PROJECT_KEY = "provingGround.project";
    /** Die zuletzt eingegebene Startadresse einer Aufnahme (App-Zustand). */
    static final String START_URL_KEY = "provingGround.startUrl";
    static final String RUN_TIP = "Ausführen: den gewählten Testfall, die Suite oder das ganze Projekt";
    static final String STOP_TIP = "Abbrechen: den laufenden Test beenden";
    static final String CREATE_TIP = "In diesem Ordner ein leeres Testprojekt anlegen";
    static final String PLUS_TIP = "Neues Testprojekt, neue Suite oder neuer Testfall";
    static final String SUITE_TIP = "Neue Suite anlegen";
    static final String RECORD_TIP = "Aufnehmen: in den gewählten Testfall, oder bei einer Suite in einen neuen";
    static final String PAUSE_TIP = "Aufnahme anhalten oder fortsetzen";
    static final String UP_TIP = "Schritt nach oben";
    static final String DOWN_TIP = "Schritt nach unten";
    static final String DELETE_TIP = "Schritt löschen";
    static final String SCREENSHOT_TIP = "Bildvergleich der ganzen Seite nach dem gewählten Schritt einfügen"
            + " (wie toHaveScreenshot): der erste Lauf legt das Referenzbild an, jeder weitere vergleicht";
    static final String EXPORT_TIP = "JUnit-Test (Playwright-Java-Code): speichern oder hier ausführen – Benutzer,"
            + " Passwörter und Einmalcodes übergibt Space Harvester aus KeePass";
    static final String EXPORT_NO_CASE = "JUnit-Export: zuerst einen Testfall wählen";
    static final String SCREENSHOT_NO_STEP = "Bildvergleich: zuerst einen Testfall mit Schritten wählen";
    /** Ordner des Testprojekts, solange keiner gewählt ist (unter dem Datenordner der App). */
    static final String DEFAULT_PROJECT = "Testprojekt";
    /** Name der Suite, die ● anlegt, wenn das Projekt noch keine hat. */
    static final String FIRST_SUITE = "Allgemein";
    static final String NO_PROJECT = "Noch kein Testprojekt in diesem Ordner – „Testprojekt anlegen“ in der Mitte";
    static final String NO_SUITE = "Noch keine Suite – „Erste Suite anlegen“ in der Mitte oder Plus links oben";
    static final String NO_CASES = "Noch keine Testfälle – mit dem roten Aufnahmeknopf einen aufnehmen";
    static final String RECORDING = "Aufnahme läuft – im Browser arbeiten; das schwarze Quadrat (Stopp) beendet und speichert";
    static final String RECORDING_PAUSED = "Aufnahme angehalten – der Pause-Knopf setzt fort";
    static final String OFFER_PROJECT = "Testprojekt anlegen";
    static final String OFFER_SUITE = "Erste Suite anlegen";
    static final String OFFER_RECORD = "Testfall aufnehmen";
    static final String STEPS = "Schritte";
    static final String HOOKS = "Hooks";
    /** Größe des „?“-Knopfs, wie die der übrigen Ansichten (Bereich, Leseansicht). */
    static final int HELP_SIZE = 24;
    /** Die „?“-Hilfe je Reiter (Angelo 28.11.): jeder Reiter erklärt sich selbst. */
    static final String HELP_STEPS = "Die Schritte des gewählten Testfalls, so wie Playwright sie aufgenommen hat: "
            + "jede Zeile ist Playwright-Java-Code und wird beim Abspielen genau so ausgeführt.\n\n"
            + "Rolle (Given, When, Then) und Beschreibung machen daraus einen lesbaren Ablauf. In der Spalte Benutzer "
            + "lässt sich ein Schritt einem anderen Testbenutzer geben; er läuft dann in dessen eigenem Browser. "
            + "„Testfall läuft als“ legt den Benutzer für alle übrigen Schritte fest.\n\n"
            + "Oben: ● nimmt weitere Schritte auf, ► spielt ab, das Bild fügt einen Bildvergleich ein, der Pfeil "
            + "speichert den Testfall als JUnit-Test oder führt ihn als JUnit-Test aus.\n\n"
            + "Werte aus KeePass statt fester Texte: {{user.login}} = Benutzername, {{secret.Passwort}} = Passwort des "
            + "KeePass-Eintrags, {{secret.PIN}} = sein Zusatzfeld „PIN“ (für jedes weitere Passwort ein Zusatzfeld), "
            + "{{otp()}} = aktueller Einmalcode aus dem Zusatzfeld „otp“, {{otp('pr')}} = der Code des Benutzers pr. "
            + "Die Aufnahme schreibt bei Passwortfeldern {{secret.…}} von selbst; in den Testdateien steht nie ein "
            + "Wert.";
    static final String HELP_HOOKS = "Hooks setzen Werte und prüfen Ergebnisse rund um die Schritte, für die gewählte "
            + "Ebene: das Projekt, eine Suite oder einen Testfall.\n\n"
            + "beforeAll und beforeEach setzen Variablen vor den Schritten (einmal je Lauf oder vor jedem Testfall), "
            + "z. B. start = die Startadresse; in den Schritten steht dann {{start}}. Vorlagen werden bei jeder "
            + "Verwendung neu ausgewertet. afterEach und afterAll prüfen danach, z. B. ob {{title()}} gleich "
            + "„Konto“ ist; „Prüfung“ und „Erwartet“ sagen wie.\n\n"
            + "Ausdrücke in {{…}} dürfen Funktionen nutzen: {{otp()}}, {{title()}}, {{url()}}, {{text('#id')}}. Werte "
            + "der Ebene darüber gelten weiter, eigene überdecken sie.";
    static final String HELP_PRECONDITIONS = "Vorbedingungen sind andere Testfälle, die vorher laufen, z. B. „Anmelden“: "
            + "einmal aufnehmen, überall als Vorbedingung eintragen. Ihr Browser bleibt offen, der Testfall macht "
            + "dort weiter, wo die Vorbedingung aufgehört hat.\n\n"
            + "Am Projekt eingetragen gelten sie für jeden Testfall, an einer Suite für deren Testfälle, am Testfall nur "
            + "für ihn. Jede läuft je Testfall einmal, auch wenn sie mehrfach eingetragen ist. Schlägt eine fehl, "
            + "läuft der Testfall nicht.";
    static final String HELP_WEBSITE = "Die Webseite, die das Projekt testet, aus der Webseiten-Bibliothek der App "
            + "(eine für alle Projekte). Ihre Rollen haben je einen Namen (z. B. sb) und einen KeePass-Eintrag; "
            + "Benutzername, Passwort, weitere Felder und die Adresse (URL-Feld) holt Space Harvester beim Abspielen "
            + "still über die bestehende KeePass-Anbindung, gespeichert wird nichts.\n\n"
            + "So geht es: In KeePass je Rolle einen Eintrag mit Benutzername, Passwort und der Adresse der Webseite "
            + "anlegen. Das OTP-Geheimnis als Zusatzfeld „otp“ (Base32 oder otpauth://-Adresse; „TOTP Seed“ geht "
            + "auch), jedes weitere Passwort als Zusatzfeld mit eigenem Namen, z. B. „PIN“. Hier den Eintrag wählen. "
            + "In den Schritten dann {{user.login}}, {{secret.Passwort}}, {{secret.PIN}}, {{otp()}} und {{user.url}}."
            + "\n\nDie Standardrolle gilt für alle Schritte ohne eigene Rolle. Jede Rolle läuft in ihrem eigenen "
            + "Browser-Kontext, so lassen sich z. B. Sachbearbeiter und Prüfer in einem Testfall abwechseln.\n\n"
            + "Anmeldung: Leitet die Webseite auf ihre Anmeldeseite um, meldet der Lauf die Rolle an, einmal je "
            + "Seitenaufruf. Wege: über Felder (Selektoren unter „Erweitert“), ein aufgenommener Testfall wie "
            + "„Anmelden“, oder eigenes Java nach LoginStrategy, bearbeitet im Editor in der Mitte. Der Schlüssel oben "
            + "probiert die Anmeldung mit der gewählten Rolle aus.";
    static final String HELP_JAVA = "Der Java-Code des gewählten Testfalls: ein JUnit-Test über Playwright, genau "
            + "der, den „Als JUnit-Test ausführen“ startet. Ein Klick auf einen Schritt rechts springt zu seiner "
            + "Zeile.\n\n"
            + "Der Code ist bearbeitbar. Mit der ersten Änderung wird der Testfall ein Java-Testfall: Seine Klasse liegt "
            + "als .java-Datei im Testprojekt und ist ab dann die Quelle; die Schritte rechts zeigen nur noch, was "
            + "aufgenommen war. Gespeichert wird mit Strg+S, vor jedem Lauf von selbst.\n\n"
            + "● nimmt bei einem Java-Testfall neue Schritte auf und fügt ihren Code an der Schreibmarke ein. ► und "
            + "„Als JUnit-Test ausführen“ übersetzen die Klasse und führen ihre @Test-Methoden aus; Fehler des "
            + "Übersetzers sind im Code unterstrichen. Benutzer, Passwörter und Einmalcodes übergibt Space Harvester "
            + "aus KeePass über v(\"{{…}}\"); im Code steht nie ein Wert.\n\n"
            + "Ein neuer, leerer Java-Testfall entsteht über das Plus links oben.";
    /** Was über den Schritten eines Java-Testfalls steht (und als Tooltip an ihnen). */
    static final String JAVA_NOTE = "Java ist die Quelle dieses Testfalls; die Schritte zeigen nur, was aufgenommen war";
    static final String BACK_TO_RECORDING = "Auf Aufnahme zurückstellen";
    /** Hinter „Java-Testfall angelegt“, wenn Schritte nur als Kommentar im Code stehen. */
    static final String NOT_TAKEN = " – nicht übernommen, nur als Kommentar im Code: ";
    static final String COPY_AS_JAVA = "Als Java-Testfall kopieren";
    /** Über dem Code einer benutzten Vorbedingung (Nachtrag 1b, A1); davor steht, wer sie benutzt. */
    static final String USED_NOTE = " Damit sie weiter läuft, bleibt sie eine Aufnahme; der Code hier ist nur zum Lesen.";
    static final String NEW_JAVA_CASE = "Neuer Java-Testfall …";
    static final String NEW_GHERKIN_CASE = "Neuer Gherkin-Testfall …";
    static final String EXPORT_CUCUMBER = "Gherkin-Testfälle als Cucumber-Paket speichern …";
    /** Aufnahme in einen Gherkin-Testfall ohne gewählte Schrittzeile. */
    static final String RECORD_NEEDS_LINE = "Setz zuerst die Schreibmarke in die Zeile, deren Schritt du aufnehmen "
            + "willst.";
    /** Aufnahme in eine Zeile, die einen aufgenommenen Testfall abspielt. */
    static final String RECORD_BUILT_IN = "Diese Zeile spielt einen aufgenommenen Testfall ab. Hier wird nichts "
            + "aufgenommen.";
    /** Vor der Liste dessen, was ein Export (JUnit oder Cucumber) nicht übernimmt (UX 30.11.2026). */
    static final String NOT_TAKEN_EXPORT = "Nicht übernommen, weil sie Proving Ground brauchen: ";
    static final String NEW_SUITE = "Neue Suite …";
    static final String NEW_PROJECT = "Neues Testprojekt …";
    static final String NEW_STEP_FILE = "Neue Schritt-Datei …";
    static final String RENAME = "Umbenennen";
    static final String DELETE_NODE = "Löschen …";
    static final String EDIT_HOOKS = "Hooks bearbeiten";
    /** Der Ordner der Java-Schritte unter jeder Suite (Cucumber: Features und Glue getrennt, Angelo 01.12.2026). */
    static final String GLUE = "Glue (Schritte)";
    static final String OFFER_STEP_FILE = "Schritt-Datei anlegen";
    static final String STEP_FILE_TIP = "Neue Java-Schritt-Datei (cucumber-java) im Ordner schritte des Projekts";
    /** Wo der Anteil des Java-Codes an der Breite der Mitte gemerkt wird (App-Zustand). */
    static final String CODE_SHARE_KEY = "provingGround.codeShare";
    /** Anteil des Java-Codes an der Breite der Mitte, solange keiner gemerkt ist. */
    static final double CODE_SHARE = 0.7;
    static final String PRECONDITIONS = "Vorbedingungen";
    static final String WEBSITE = "Webseite";
    static final String LOGIN_TEST_TIP = "Anmeldung testen: Adresse aus KeePass öffnen und als gewählte Rolle anmelden";
    static final String LOGIN_TEST_NO_WEBSITE = "Anmeldung testen: erst eine Webseite wählen (Reiter Webseite)";
    static final String LOGIN_TEST_NO_ADAPTER = "Anmeldung testen: die Webseite hat keinen Anmelde-Adapter";
    static final String LOGIN_TEST_NO_ENTRY = "Anmeldung testen: die Rolle hat keinen KeePass-Eintrag";
    /** Benutzer des Testfalls „Standard“: der Standardbenutzer des Projekts. */
    static final String STANDARD_USER = "Standard des Projekts";
    /** Rolle „automatisch“: aus der Aktion (Assertion = Then, sonst When). */
    static final String AUTO = "automatisch";

    private final Supplier<KeePassLink> keePass;
    private final Supplier<Path> dataDirectory;
    private final ProvingGroundRuns runs = new ProvingGroundRuns();
    private final StatusLabel status = new StatusLabel();
    private final FolderField folder = new FolderField(Comic.field(20));
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode("Testprojekte");
    /** Umbenennen im Baum geht an das Projekt, statt den Knoten zu überschreiben. */
    private final DefaultTreeModel treeModel = new DefaultTreeModel(root) {
        @Override
        public void valueForPathChanged(TreePath path, Object value) {
            Object node = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
            String name = value == null ? "" : value.toString().strip();
            if (node instanceof Node shown && !name.isEmpty() && !name.equals(shown.label())) {
                SwingUtilities.invokeLater(() -> rename(shown, name));
            }
        }
    };
    /** Derselbe Baum wie überall; oben die Testprojekte des Ordners (Angelo 01.12.2026: mehrere Projekte). */
    private final NavigationTree tree = new NavigationTree(treeModel, "Testprojekte");
    /** Der Ordner der Testprojekte: jeder Unterordner mit projekt.json ist eins. */
    private Path workspace;
    /** Die Testprojekte des Ordners, wie sie laufen (mit den Rollen ihrer Webseite), in Baumreihenfolge. */
    private final Map<Path, TestProject> projects = new java.util.LinkedHashMap<>();
    /** Je Projekt und Suite die Schritt-Klassen im Glue-Ordner. */
    private final Map<Path, Map<String, List<String>>> glue = new HashMap<>();
    /** Der Knoten, an dem „Hooks bearbeiten“ die leeren Hooks zeigt ({@link Node#key}), sonst null. */
    private String hooksWanted;
    /** Die zuletzt gewählte Zeile; dorthin zurück, wenn ein Wechsel des Projekts gerade nicht geht. */
    private TreePath lastSelection;
    private final JLabel title = Comic.caption("Proving Ground");
    private final StepsModel steps = new StepsModel();
    private final JTable table = Comic.table(new JTable(steps));
    /** Der Anteil der Ansicht über dem Bericht des letzten Laufs, solange es einen gibt. */
    private static final double REPORT_WEIGHT = 0.65;
    private final JTextArea report = Comic.code();
    /** Bericht des letzten Laufs, sichtbar bei Projekt und Suite. */
    private String lastRun = "";
    private final IconButton run = new IconButton(ComposerIcons.play(), RUN_TIP).compact();
    private final IconButton stop = new IconButton(ComposerIcons.stop(), STOP_TIP).compact();
    private final IconButton create = new IconButton(ComposerIcons.plus(12), CREATE_TIP).compact();
    private final IconButton record = new IconButton(Glyph.CIRCLE_FULL, RECORD_TIP).compact();
    private final IconButton pause = new IconButton(ComposerIcons.pause(), PAUSE_TIP).compact();
    private final IconButton up = new IconButton(ComposerIcons.chevronUp(), UP_TIP).compact();
    private final IconButton down = new IconButton(ComposerIcons.chevronDown(), DOWN_TIP).compact();
    private final IconButton delete = new IconButton(Glyph.TRASH, DELETE_TIP).compact();
    private final IconButton screenshot = new IconButton(ComposerIcons.picture(), SCREENSHOT_TIP).compact();
    private final IconButton export = new IconButton(ComposerIcons.export(), EXPORT_TIP).compact();
    /**
     * Schreibt Dateien nacheinander, nie auf dem EDT. Der Thread endet, wenn er {@link #IO_IDLE} lang nichts zu tun hat,
     * und entsteht beim nächsten Auftrag neu: Eine Arbeitsfläche, die niemand mehr hält, lässt keinen Thread zurück.
     */
    private final ExecutorService io = idleEnding("proving-ground-io");
    private static final Duration IO_IDLE = Duration.ofSeconds(1);

    private static ExecutorService idleEnding(String name) {
        java.util.concurrent.ThreadPoolExecutor executor = new java.util.concurrent.ThreadPoolExecutor(1, 1,
                IO_IDLE.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(), runnable -> {
                    Thread worker = new Thread(runnable, name);
                    worker.setDaemon(true);
                    return worker;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private CenterOffer offer;
    private Runnable offerAction = () -> { };
    /** Der Java-Code des gezeigten Testfalls, links groß in der Mitte. */
    private final CaseCode code = new CaseCode(io);
    /** Eine gewählte Schritt-Datei, groß in der Mitte. */
    private final CaseCode stepCode = new CaseCode(io);
    private final MessagePlate javaPlate = new MessagePlate();
    /** Ein Gherkin-Testfall: sein Text oben, der Java-Schritt der gewählten Zeile darunter (ADR 0050, Schritt 5). */
    private final GherkinCode gherkin = new GherkinCode(io, io,
            sentence -> this.status.show(StatusNote.plain(sentence)));
    /** Die Zeile des Gherkin-Testfalls, in die gerade aufgenommen wird. */
    private com.aresstack.spaceharvester.provingground.gherkin.StepIndex.FeatureLine recordLine;
    /** Code links, die Ansichten (Schritte, Hooks, Vorbedingungen) rechts; nur solange ein Testfall gewählt ist. */
    private final JSplitPane caseSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    /** Die Teilung Code/Ansichten, die der Benutzer zuletzt gezogen hat. */
    private final RememberedShare codeShare = new RememberedShare(caseSplit, CODE_SHARE_KEY, CODE_SHARE);
    /** Meldung oben, darunter Code und Ansichten. */
    private final JPanel caseArea = new JPanel(new BorderLayout(0, 4));
    private JSplitPane centerSplit;
    /** Der Export des gezeigten aufgenommenen Testfalls (Zeilen der Schritte), sonst null. */
    private ProjectRunner.CaseExport shownExport;
    /** Der gezeigte Testfall, sobald er in Java geschrieben ist; dorthin speichert der Editor. */
    private final java.util.concurrent.atomic.AtomicReference<TestCaseEntry> javaCase =
            new java.util.concurrent.atomic.AtomicReference<>();
    /** Wo die Aufnahme in einen Java-Testfall ihren Code einfügt (Schreibmarke beim Start). */
    private int recordAt = -1;
    private final ScopeEditor hooks = new ScopeEditor();
    private final PreconditionsEditor preconditions = new PreconditionsEditor();
    /** Die Webseite des Projekts aus der Bibliothek (ADR 0050 Abschnitt 6), im Reiter „Webseite“. */
    private final WebsiteEditor site = new WebsiteEditor();
    private final BusyOverlay siteBusy = new BusyOverlay(site);
    private final WebsiteBook book;
    /** Die Webseiten der Bibliothek, gelesen beim Öffnen eines Projekts. */
    private List<Website> library = List.of();
    private final IconButton loginTest = new IconButton(Glyph.KEY, LOGIN_TEST_TIP).compact();
    /** Die Knöpfe der Testsitzung (Auftrag 3). */
    private final SessionBar sessionBar = new SessionBar(this, note -> status.show(note),
            com.aresstack.spaceharvester.app.speech.Dictation::new);
    /** Die laufende Testsitzung, oder null. */
    private ProvingGroundRuns.Session session;
    /** Das Protokoll der letzten Sitzung in diesem Lauf der App; die Schere schlägt es zuerst vor. */
    private Path lastSessionLog;
    private final JComboBox<String> caseUser = Comic.combo();
    private final CardLayout cards = new CardLayout();
    /** Die Leiste mit der Lupe unter der Arbeitsfläche, wie überall in Space Harvester; sucht im gezeigten Reiter. */
    private final FindBar findBar = new FindBar(this::shownView);
    /** Die „?“-Hilfe unten rechts, je Reiter eine; nur die des gezeigten ist sichtbar. */
    private final java.util.Map<String, HelpButton> helps = new java.util.LinkedHashMap<>();
    /** Der Hilfetext je Reiter; mit gezeigtem Code kommt der Abschnitt „Java“ davor. */
    private static final Map<String, String> HELP_TEXTS = Map.of(STEPS, HELP_STEPS, HOOKS, HELP_HOOKS,
            PRECONDITIONS, HELP_PRECONDITIONS, WEBSITE, HELP_WEBSITE);
    private String shownCard = STEPS;
    private final JPanel views = new JPanel(cards);
    /**
     * Die Umschalter der Ansichten unten in der Fußleiste, als Symbolknöpfe wie die Reiter der Analysen (Angelo
     * 28.11.2026). Projekt, Suite und Testfall zeigen je ihre Auswahl daraus und merken, was zuletzt gewählt war.
     */
    private final com.aresstack.spaceharvester.app.ui.FootTabs viewTabs =
            new com.aresstack.spaceharvester.app.ui.FootTabs(viewIcons());
    private static final List<String> PROJECT_VIEWS = List.of(HOOKS, PRECONDITIONS, WEBSITE);
    private static final List<String> SUITE_VIEWS = List.of(HOOKS, PRECONDITIONS);
    private static final List<String> CASE_VIEWS = List.of(STEPS, HOOKS, PRECONDITIONS);
    /** Je Art des Knotens (seine Ansichten) die zuletzt gewählte Ansicht. */
    private final Map<List<String>, String> chosenViews = new HashMap<>();
    private boolean switchingViews;
    /** Während die Ansicht gefüllt wird, sind Änderungen der Auswahlfelder keine Bearbeitung. */
    private boolean filling;
    /** Die Ansichten, die zum gewählten Knoten gehören, oder null. */
    private List<String> currentViews;
    private ProvingGroundRuns.Recording recording;
    /** Ergebnisse des letzten Laufs je Testfall ({@code <suite>/<fall>}). */
    private final Map<String, CaseRunResult> results = new HashMap<>();
    private Path directory;
    private TestProject project;
    /** Der gezeigte Testfall (Aktionen, Fachliches, Suite), oder null. */
    private TestCase shownCase;
    private TestCaseEntry shownEntry;
    private TestSuite shownSuite;

    /**
     * @param keePass       die KeePass-Kopplung der App (still gelesen, wie im Command Deck)
     * @param dataDirectory Datenordner der App; Traces und Bildschirmfotos der Läufe liegen darunter in
     *                      {@code proving-ground/<Zeitpunkt>}
     */
    public ProvingGroundWorkspace(Supplier<KeePassLink> keePass, Supplier<Path> dataDirectory) {
        super(new BorderLayout());
        this.keePass = keePass;
        this.dataDirectory = dataDirectory;
        this.book = new WebsiteBook(dataDirectory);
        setBackground(Comic.SURFACE);
        folder.dialogTitle("Ordner der Testprojekte wählen");
        folder.onChange(this::open);
        tree.setRootVisible(false);
        tree.setCellRenderer(new NodeRenderer());
        tree.addTreeSelectionListener(event -> {
            // Der Baum steht neben dem Artefakt: eine Wahl darin zeigt wieder die Schritte (Architekt, 04.12.2026).
            if (this.artifactRow != null) {
                this.artifactRow.showArea();
            }
            selected();
        });
        tree.renaming(node -> node instanceof DefaultMutableTreeNode each && each.getUserObject() instanceof Node shown
                && shown.kind() != Kind.GLUE);
        tree.onPopup(event -> {
            TreePath path = tree.selectRowAt(event);
            Node node = path == null ? null : nodeOf(path);
            menu(node).show(tree, event.getX(), event.getY());
        });
        JPopupMenu createMenu = new JPopupMenu();
        JMenuItem newProject = new JMenuItem(NEW_PROJECT);
        newProject.addActionListener(event -> askProject());
        createMenu.add(newProject);
        JMenuItem newSuite = new JMenuItem(NEW_SUITE);
        newSuite.addActionListener(event -> askSuite());
        JMenuItem newJava = new JMenuItem(NEW_JAVA_CASE);
        newJava.addActionListener(event -> askJavaCase());
        createMenu.add(newSuite);
        createMenu.add(newJava);
        JMenuItem newGherkin = new JMenuItem(NEW_GHERKIN_CASE);
        newGherkin.addActionListener(event -> askGherkinCase());
        createMenu.add(newGherkin);
        create.addActionListener(event -> {
            if (project == null) {
                createProject();
            } else {
                createMenu.show(create, 0, create.getHeight());
            }
        });
        JPanel sidebar = new JPanel(new BorderLayout(0, 6));
        sidebar.setOpaque(false);
        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setOpaque(false);
        top.add(new SideHead("Testprojekte", null).actions(create), BorderLayout.NORTH);
        top.add(folder, BorderLayout.CENTER);
        sidebar.add(top, BorderLayout.NORTH);
        sidebar.add(Comic.scroll(tree), BorderLayout.CENTER);

        run.addActionListener(event -> runSelection());
        stop.addActionListener(event -> {
            if (recording != null) {
                recording.stop();
            } else if (session != null) {
                if (!sessionBar.speechPending()) {
                    session.stop();
                } else if (sessionBar.discardPendingSpeech()) {
                    stop.setToolTipText(STOP_TIP);
                }
            } else {
                runs.stop();
            }
        });
        stop.setEnabled(false);
        record.setForeground(Comic.RED);
        record.addActionListener(event -> startRecording());
        loginTest.addActionListener(event -> testLogin());
        sessionBar.start.addActionListener(event -> startSession());
        sessionBar.cut.addActionListener(event -> cutSection());
        sessionBar.proposal.addActionListener(event -> openProposal(null));
        loginTest.setEnabled(false);
        loginTest.setToolTipText(LOGIN_TEST_NO_WEBSITE);
        site.roles().rows().addTableModelListener(event -> updateLoginTest());
        site.roles().onSelection(this::updatePasswordChange);
        // Aufnahme, Testsitzung und Läufe schalten „Abspielen“ aus: dann ist auch der Passwortwechsel gesperrt (3b).
        run.addPropertyChangeListener("enabled", event -> updatePasswordChange());
        pause.setEnabled(false);
        pause.addActionListener(event -> togglePause());
        up.addActionListener(event -> moveSelected(-1));
        down.addActionListener(event -> moveSelected(1));
        delete.addActionListener(event -> {
            int row = table.getSelectedRow();
            if (row >= 0 && Dialogs.confirm(this, "Schritt löschen", "Schritt " + (row + 1) + " wirklich löschen?")) {
                deleteStep(row);
            }
        });
        screenshot.addActionListener(event -> askScreenshotCheck());
        JPopupMenu exportMenu = new JPopupMenu();
        JMenuItem exportFile = new JMenuItem("Als JUnit-Test speichern …");
        exportFile.addActionListener(event -> askExport());
        JMenuItem exportRun = new JMenuItem("Als JUnit-Test ausführen (Werte aus KeePass)");
        exportRun.addActionListener(event -> runShownCaseAsJUnit());
        JMenuItem exportCucumber = new JMenuItem(EXPORT_CUCUMBER);
        exportCucumber.addActionListener(event -> askCucumberExport());
        exportMenu.add(exportFile);
        exportMenu.add(exportRun);
        exportMenu.add(exportCucumber);
        export.addActionListener(event -> exportMenu.show(export, 0, export.getHeight()));
        steps.onEdit(this::bindingEdited);
        table.getColumnModel().getColumn(0).setMaxWidth(48);
        // Voller Schritt als Tooltip; Benutzer und Ergebnis nur so breit wie ihr Inhalt, der Schritt bekommt den Rest
        // (UX 28.11.2026).
        javax.swing.table.TableCellRenderer cells = table.getDefaultRenderer(Object.class);
        table.setDefaultRenderer(Object.class, (shownTable, value, selected, focused, row, column) -> {
            java.awt.Component cell = cells.getTableCellRendererComponent(shownTable, value, selected, focused, row,
                    column);
            if (cell instanceof JComponent component) {
                component.setToolTipText(column == 3 && value != null && !value.toString().isBlank()
                        ? value.toString() : null);
            }
            return cell;
        });
        steps.addTableModelListener(event -> SwingUtilities.invokeLater(() -> {
            fitColumn(2);
            fitColumn(4);
        }));
        table.getColumnModel().getColumn(1).setMaxWidth(110);
        JComboBox<String> roles = Comic.combo();
        for (String role : List.of(AUTO, "Given", "When", "Then")) {
            roles.addItem(role);
        }
        table.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(roles));
        report.setEditable(false);
        caseUser.addActionListener(event -> caseUserChosen());
        JPanel userRow = new JPanel(new BorderLayout(8, 0));
        userRow.setOpaque(false);
        userRow.add(Comic.text("Testfall läuft als"), BorderLayout.WEST);
        userRow.add(caseUser, BorderLayout.CENTER);
        JPanel stepsView = new JPanel(new BorderLayout(0, 6));
        stepsView.setOpaque(false);
        javaPlate.dismiss();
        stepsView.add(userRow, BorderLayout.NORTH);
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting() && shownExport != null && table.getSelectedRow() >= 0) {
                code.goToLine(shownExport.line(table.getSelectedRow()));
            }
        });
        stepsView.add(Comic.scroll(table), BorderLayout.CENTER);
        views.setOpaque(false);
        views.add(stepsView, STEPS);
        views.add(hooks, HOOKS);
        views.add(preconditions, PRECONDITIONS);
        views.add(siteBusy, WEBSITE);
        viewTabs.tabs().onSelect(name -> {
            if (!switchingViews && currentViews != null) {
                chosenViews.put(currentViews, name);
                showCard(name);
            }
        });
        viewTabs.bar().setVisible(false);
        // The report under every view: a run of the project or a suite shows its result there, too (Codex #1770).
        JComponent reportArea = Comic.scroll(report);
        // Der Java-Code hat Vorrang (Angelo 28.11.2026): links groß; die Ansichten rechts lassen sich ganz zuschieben.
        views.setMinimumSize(new java.awt.Dimension(0, 0));
        code.setMinimumSize(new java.awt.Dimension(0, 0));
        caseSplit.setBorder(null);
        caseSplit.setResizeWeight(1.0);
        caseSplit.setContinuousLayout(true);
        ComicDivider.install(caseSplit, Comic.PALETTE);
        caseSplit.setLeftComponent(code);
        // Die Meldung eines Java-Testfalls steht über der ganzen Mitte, damit der Satz ganz lesbar ist (UX 28.11.2026).
        caseArea.setOpaque(false);
        caseArea.add(javaPlate, BorderLayout.NORTH);
        caseArea.add(caseSplit, BorderLayout.CENTER);
        JSplitPane center = new JSplitPane(JSplitPane.VERTICAL_SPLIT, views, reportArea);
        centerSplit = center;
        center.setResizeWeight(REPORT_WEIGHT);
        center.setBorder(null);
        ComicDivider.install(center, Comic.PALETTE);
        // Der Bericht nimmt nur Platz, solange es einen gibt (Angelo 28.11.2026): Vor dem ersten Lauf war der untere
        // Bereich samt Trenner immer zu sehen und immer leer.
        int divider = center.getDividerSize();
        Runnable fit = () -> {
            boolean any = !report.getText().isBlank();
            if (reportArea.isVisible() != any) {
                reportArea.setVisible(any);
                center.setDividerSize(any ? divider : 0);
                center.resetToPreferredSizes();
                if (any) {
                    javax.swing.SwingUtilities.invokeLater(() -> center.setDividerLocation(REPORT_WEIGHT));
                }
                center.revalidate();
                center.repaint();
            }
        };
        report.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent event) {
                fit.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent event) {
                fit.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent event) {
            }
        });
        reportArea.setVisible(false);
        center.setDividerSize(0);
        offer = new CenterOffer(center, OFFER_PROJECT, CREATE_TIP).onAccept(() -> offerAction.run());
        JPanel content = new JPanel(new BorderLayout());
        content.setOpaque(false);
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        tools.setOpaque(false);
        tools.add(up);
        tools.add(down);
        tools.add(screenshot);
        tools.add(export);
        tools.add(delete);
        tools.add(record);
        tools.add(pause);
        sessionBar.buttons().forEach(tools::add);
        tools.add(loginTest);
        tools.add(run);
        tools.add(stop);
        content.add(DeckBars.head(title, tools), BorderLayout.NORTH);
        // Über der rechten Seite die Artefakt-Zeile (ADR 0056 §6), nur sichtbar, solange ein Artefakt-Reiter offen ist.
        JPanel stageArea = new JPanel(new BorderLayout());
        stageArea.setOpaque(false);
        stageArea.add(offer, BorderLayout.CENTER);
        artifactRow = new com.aresstack.spaceharvester.app.ui.deck.ArtifactRow(stageArea, "Testprojekt",
                "Die Schritte des gewählten Testfalls; die Artefakt-Reiter bleiben offen");
        content.add(stageArea, BorderLayout.CENTER);
        JPanel help = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        help.setOpaque(false);
        for (String[] each : new String[][] {{STEPS, HELP_STEPS}, {HOOKS, HELP_HOOKS},
                {PRECONDITIONS, HELP_PRECONDITIONS}, {WEBSITE, HELP_WEBSITE}}) {
            HelpButton button = new HelpButton(HELP_SIZE, each[0], each[1]);
            helps.put(each[0], button);
            help.add(button);
        }

        findBar.help(help);
        // Die Umschalter der Ansichten stehen unten in der Fußleiste, wie die Reiter der Analysen (Angelo
        // 28.11.2026); oben bleiben nur die Aktionen.
        findBar.tools(viewTabs.bar());
        content.add(findBar, BorderLayout.SOUTH);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke(
                java.awt.event.KeyEvent.VK_F, java.awt.event.InputEvent.CTRL_DOWN_MASK), "find");
        getActionMap().put("find", new javax.swing.AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                findBar.focus();
            }
        });
        showCard(STEPS);
        add(new LeftSidebarPane(sidebar, content, 280).withDividerToggle(), BorderLayout.CENTER);

        String remembered = AppState.shared().get(PROJECT_KEY);
        // Ohne gemerkten Ordner: der Ordner der Testprojekte unter dem Datenordner; das erste heißt „Testprojekt“.
        Path start = remembered != null && !remembered.isBlank() ? Path.of(remembered)
                : dataDirectory.get().resolve("proving-ground");
        folder.path(start);
        open(start);
    }

    /** Die Artefakt-Zeile über der rechten Seite (ADR 0056 §6). */
    private com.aresstack.spaceharvester.app.ui.deck.ArtifactRow artifactRow;

    /**
     * Der Ort der Artefakte im Proving Ground (ADR 0056 §6): Ein Verweis im Chat öffnet das Artefakt als Reiter über
     * der rechten Seite; die Perspektive wechselt nicht. Einmal beim Aufbau der App, auf dem EDT.
     */
    public com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place artifacts(
            com.aresstack.spaceharvester.app.ui.content.ChatPanel chat, java.util.function.Consumer<String> status,
            java.util.function.Supplier<Path> output, Runnable reveal, java.util.function.BooleanSupplier active) {
        return artifactRow.place(chat, findBar, viewTabs.bar(), status, output, reveal, active);
    }

    /** Wie {@link #artifacts}, mit einem Artefaktspeicher ohne Chat (Tests). */
    com.aresstack.spaceharvester.app.ui.content.ArtifactPlaces.Place artifacts(
            com.aresstack.spaceharvester.app.chat.artifact.ChatArtifactStore store) {
        return artifactRow.place(store,
                () -> new com.aresstack.spaceharvester.app.ui.content.ArtifactPane(store, text -> { }, () -> null),
                findBar, viewTabs.bar(), text -> { }, () -> { }, () -> true);
    }

    /** Für Tests: die Artefakt-Zeile. */
    com.aresstack.spaceharvester.app.ui.deck.ArtifactRow artifactRow() {
        return artifactRow;
    }

    /** Die Perspektive mit dieser Arbeitsfläche. */
    public Perspective perspective() {
        return new Perspective(Perspectives.PROVING_GROUND, "Proving Ground",
                "Webtests aufzeichnen, bearbeiten, ausführen und auswerten", true, null, this, null, null, null,
                null, status);
    }

    /** Zählt die Leseaufträge von {@link #open}; nur das Ergebnis des letzten gilt (nur im EDT gelesen/geschrieben). */
    private long openRequests;
    /** Ob das zuletzt angeforderte Öffnen noch liest (dann gibt es kein Angebot in der Mitte). */
    private boolean opening;

    /** Der Ordner des gezeigten Testprojekts. */
    Path directory() {
        return directory;
    }

    /** Liest das Testprojekt im Ordner, im Hintergrund. */
    void open(Path chosen) {
        if (chosen == null) {
            return;
        }
        AppState.shared().put(PROJECT_KEY, chosen.toString());
        long request = ++openRequests;
        // Until the new folder is read, the offer in the middle would act on the folder shown before (CI main
        // ffdd05e: „Testprojekt anlegen“ wrote into the remembered folder while the chosen one was still loading).
        opening = true;
        noOffer();
        CompletableFuture.supplyAsync(() -> {
            try {
                return opened(chosen);
            } catch (IOException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }).whenComplete((openedProject, failure) -> SwingUtilities.invokeLater(() -> {
            if (request != openRequests) {
                return; // a later open() was asked for; an earlier read finishing last must not win
            }
            opening = false;
            directory = chosen;
            TestProject read = null;
            projects.clear();
            glue.clear();
            if (openedProject != null) {
                library = openedProject.library();
                workspace = openedProject.workspace();
                openedProject.projects().forEach((base, each) -> projects.put(base, effective(each)));
                glue.putAll(openedProject.glue());
                if (openedProject.active() != null) {
                    directory = openedProject.active();
                    read = projects.get(directory);
                } else {
                    directory = workspace;
                }
                if (!workspace.equals(chosen)) {
                    folder.path(workspace);
                }
            } else {
                workspace = chosen;
            }
            AppState.shared().put(PROJECT_KEY, directory.toString());
            projectForChat(directory);
            results.clear();
            if (failure != null) {
                show(null, "Testprojekt nicht lesbar: " + cause(failure), StatusNote.Tone.ERROR);
            } else if (read == null) {
                show(null, NO_PROJECT, StatusNote.Tone.WARNING);
            } else {
                List<String> problems = new ArrayList<>(read.problems());
                problems.addAll(openedProject.broken());
                show(read, problems.isEmpty() ? read.name() + ": " + Texts.count(count(read), "Testfall", "Testfälle")
                        : "Testprojekt fehlerhaft: " + String.join(" · ", problems),
                        problems.isEmpty() ? StatusNote.Tone.PLAIN : StatusNote.Tone.ERROR);
            }
        }));
    }

    /**
     * Die gelesenen Testprojekte eines Ordners mit der Webseiten-Bibliothek: {@code active} ist das gewählte (null =
     * keins), {@code broken} sagt, welche nicht lesbar waren.
     */
    private record Opened(Path workspace, Map<Path, TestProject> projects, Map<Path, Map<String, List<String>>> glue,
                          List<Website> library, Path active, List<String> broken) {
    }

    /**
     * Liest die Testprojekte im Ordner {@code chosen}: jeder Unterordner mit projekt.json ist eins (Angelo 01.12.2026:
     * mehrere Testprojekte). Ist {@code chosen} selbst ein Projekt (so merkte es sich die App bisher), sind es die
     * Projekte daneben, und dieses ist gewählt. Ein Projekt von vor der Bibliothek bekommt seine Webseite: Seine Benutzer
     * werden still zu deren Rollen, die Datei behält sie für eine ältere Version (UX 28.11.2026: nichts löschen).
     */
    private Opened opened(Path chosen) throws IOException {
        List<Website> websites = book.read();
        boolean isProject = Files.isRegularFile(chosen.resolve(ProjectFile.FILE_NAME));
        Path folderOfProjects = isProject && chosen.getParent() != null ? chosen.getParent() : chosen;
        List<Path> folders = new ArrayList<>();
        if (isProject && folderOfProjects.equals(chosen)) {
            folders.add(chosen);
        }
        if (Files.isDirectory(folderOfProjects)) {
            try (var children = Files.list(folderOfProjects)) {
                children.filter(each -> Files.isRegularFile(each.resolve(ProjectFile.FILE_NAME))).sorted()
                        .forEach(folders::add);
            }
        }
        Map<Path, TestProject> read = new java.util.LinkedHashMap<>();
        Map<Path, Map<String, List<String>>> glues = new HashMap<>();
        List<String> broken = new ArrayList<>();
        for (Path each : folders) {
            try {
                TestProject project = ProjectFile.read(each);
                WebsiteLibrary.Adoption adoption = WebsiteLibrary.adopt(websites, project);
                if (adoption != null) {
                    if (adoption.added()) {
                        List<Website> more = new ArrayList<>(websites);
                        more.add(adoption.website());
                        websites = List.copyOf(more);
                        book.write(websites);
                    }
                    project = adoption.project();
                    ProjectFile.write(project, each);
                }
                read.put(each, project);
                glues.put(each, glueOf(each, project));
            } catch (IOException unreadable) {
                if (each.equals(chosen)) {
                    throw unreadable;
                }
                broken.add(each.getFileName() + " nicht lesbar: " + unreadable.getMessage());
            }
        }
        Path active = isProject && read.containsKey(chosen) ? chosen : read.isEmpty() ? null
                : read.keySet().iterator().next();
        TestProject shown = active == null ? null : read.get(active);
        if (shown != null && shown.website() != null) {
            WebsiteLibrary.noteUse(book.directory(), active, shown.website());
        }
        return new Opened(folderOfProjects, read, glues, websites, active, List.copyOf(broken));
    }

    /**
     * Je Suite die Schritt-Klassen ihres Glue-Ordners: die, die eine Zeile ihrer Feature-Dateien umsetzen, dazu die, die
     * noch keine Zeile des Projekts umsetzen (eben angelegt, damit sie sichtbar sind). Nur Suiten mit Feature-Datei.
     */
    static Map<String, List<String>> glueOf(Path base, TestProject project) throws IOException {
        Map<String, String> sources = GherkinCode.readSteps(base);
        Map<String, List<String>> result = new HashMap<>();
        java.util.Set<String> usedAnywhere = new java.util.HashSet<>();
        Map<String, java.util.Set<String>> used = new HashMap<>();
        com.aresstack.spaceharvester.provingground.gherkin.StepIndex index =
                new com.aresstack.spaceharvester.provingground.gherkin.StepIndex(List.copyOf(sources.values()));
        for (TestSuite suite : project.suites()) {
            java.util.Set<String> files = new java.util.LinkedHashSet<>();
            if (suite.featureFile() != null) {
                files.add(suite.featureFile());
            }
            suite.cases().stream().filter(TestCaseEntry::gherkin).forEach(each -> files.add(each.featureFile()));
            if (files.isEmpty()) {
                continue;
            }
            java.util.Set<String> mine = new java.util.TreeSet<>();
            for (String file : files) {
                String text;
                try {
                    text = ProjectFile.readText(base, file);
                } catch (IOException missing) {
                    continue;
                }
                for (var line : com.aresstack.spaceharvester.provingground.gherkin.StepIndex.lines(text)) {
                    index.match(line.text()).filter(definition -> !definition.builtIn()).ifPresent(definition ->
                            mine.add(definition.className().substring(definition.className().lastIndexOf('.') + 1)));
                }
            }
            usedAnywhere.addAll(mine);
            used.put(suite.id(), mine);
        }
        for (Map.Entry<String, java.util.Set<String>> suite : used.entrySet()) {
            java.util.Set<String> shown = new java.util.TreeSet<>(suite.getValue());
            sources.keySet().stream().filter(name -> !usedAnywhere.contains(name)).forEach(shown::add);
            result.put(suite.getKey(), List.copyOf(shown));
        }
        return result;
    }

    /** Das Projekt, wie es läuft: mit den Rollen seiner Webseite als Benutzer (die Datei führt sie mit). */
    private TestProject effective(TestProject read) {
        Website own = WebsiteLibrary.find(library, read.website());
        return own == null ? read : read.withRoles(own.roles(), own.defaultRole());
    }

    /** Die Webseite des gezeigten Projekts, oder null. */
    Website currentSite() {
        return project == null ? null : WebsiteLibrary.find(library, project.website());
    }

    /** Der Reiter „Webseite“ zeigt die Webseite des Projekts. */
    private void showSite() {
        List<WebsiteEditor.Recorded> choices = new ArrayList<>();
        if (project != null && directory != null) {
            for (TestSuite suite : project.suites()) {
                for (TestCaseEntry testCase : suite.cases()) {
                    if (!testCase.java()) {
                        choices.add(new WebsiteEditor.Recorded(directory.toAbsolutePath().normalize().toString(),
                                TestProject.reference(suite, testCase), suite.name() + " › " + testCase.name()));
                    }
                }
            }
        }
        site.show(library, currentSite(), choices, project == null ? null : new SiteHost());
        loadVaultEntries();
        updateLoginTest();
    }

    /** Schreibt die Bibliothek (im Hintergrund) und zeigt sie neu. */
    private void saveLibrary(List<Website> websites, String done) {
        library = List.copyOf(websites);
        save(() -> book.write(websites), done);
    }

    private List<Website> replaced(Website website) {
        List<Website> next = new ArrayList<>();
        for (Website each : library) {
            next.add(each.id().equals(website.id()) ? website : each);
        }
        return next;
    }

    /** Was der Reiter „Webseite“ ändert: Bibliothek und Verweis des Projekts. */
    private final class SiteHost implements WebsiteEditor.Host {

        @Override
        public void choose(String id) {
            edit(p -> effective(p.withWebsite(id)));
            Path base = directory;
            io.execute(() -> {
                try {
                    WebsiteLibrary.noteUse(book.directory(), base, id);
                } catch (IOException unnoted) {
                    // only a note for „wie viele Projekte“
                }
            });
            showSite();
            updateUsers();
        }

        @Override
        public void create() {
            String name = Dialogs.askText(ProvingGroundWorkspace.this, "Neue Webseite", "Name der Webseite",
                    project == null ? "" : project.name());
            if (name == null || name.isBlank()) {
                return;
            }
            Website fresh = Website.named(TestProject.newId(name, library.stream().map(Website::id).toList()),
                    name.strip());
            if (project != null && project.website() == null) {
                // the project's own users become the new website's roles: nothing is entered again
                fresh = fresh.withRoles(project.users(), project.defaultUser());
            }
            List<Website> next = new ArrayList<>(library);
            next.add(fresh);
            saveLibrary(next, "Webseite angelegt: " + fresh.name());
            choose(fresh.id());
        }

        @Override
        public void rename(Website website) {
            String name = Dialogs.askText(ProvingGroundWorkspace.this, "Webseite umbenennen", "Name der Webseite",
                    website.name());
            if (name != null && !name.isBlank() && !name.strip().equals(website.name())) {
                saveLibrary(replaced(website.withName(name.strip())), "Webseite umbenannt");
                showSite();
            }
        }

        @Override
        public void delete(Website website) {
            int using;
            try {
                using = WebsiteLibrary.projectsUsing(book.directory(), website.id()).size();
            } catch (IOException unknown) {
                using = 0;
            }
            String question = using == 0 ? "Webseite „" + website.name() + "“ löschen?"
                    : "Webseite „" + website.name() + "“ löschen? " + Texts.count(using, "Projekt verweist",
                    "Projekte verweisen") + " auf sie; sie laufen dann mit ihren eigenen Benutzern.";
            if (!Dialogs.confirm(ProvingGroundWorkspace.this, "Webseite löschen", question)) {
                return;
            }
            List<Website> next = new ArrayList<>(library);
            next.removeIf(each -> each.id().equals(website.id()));
            saveLibrary(next, "Webseite gelöscht: " + website.name());
            if (project != null && website.id().equals(project.website())) {
                edit(p -> p.withWebsite(null));
            }
            showSite();
        }

        @Override
        public void changed(Website website, Map<String, String> renamedRoles) {
            saveLibrary(replaced(website), "Webseite gespeichert");
            if (project != null && website.id().equals(project.website())) {
                edit(p -> p.withUsers(website.roles(), website.defaultRole(), renamedRoles));
                updateUsers();
            }
            updateLoginTest();
        }

        @Override
        public void changePassword(Website website, TestUser role) {
            ProvingGroundWorkspace.this.changePassword(website, role);
        }

        @Override
        public void rolesWithoutWebsite(List<TestUser> roles, String defaultRole) {
            if (project == null) {
                return;
            }
            String name = project.name().isBlank() ? "Webseite" : project.name();
            Website fresh = Website.named(TestProject.newId(name, library.stream().map(Website::id).toList()), name)
                    .withRoles(roles, defaultRole);
            List<Website> next = new ArrayList<>(library);
            next.add(fresh);
            saveLibrary(next, "Webseite angelegt: " + fresh.name());
            choose(fresh.id());
        }

        @Override
        public void editJava(Website website) {
            Website current = WebsiteLibrary.find(library, website.id());
            Website withFile = current.adapter().javaFile() != null ? current
                    : current.withAdapter(current.adapter().withJavaFile(
                    WebsiteLibrary.defaultJavaFile(current, adapterClass(current.name()))));
            if (withFile != current) {
                saveLibrary(replaced(withFile), "Anmelde-Adapter angelegt: " + withFile.adapter().javaFile());
            }
            Path libraryDirectory = book.directory();
            CompletableFuture.supplyAsync(() -> {
                try {
                    Path file = WebsiteLibrary.javaFile(libraryDirectory, withFile);
                    if (!Files.exists(file)) {
                        String name = file.getFileName().toString();
                        WebsiteLibrary.writeJava(libraryDirectory, withFile,
                                LoginAdapters.template(name.substring(0, name.length() - ".java".length())));
                    }
                    return WebsiteLibrary.readJava(libraryDirectory, withFile);
                } catch (IOException broken) {
                    throw new IllegalStateException(broken.getMessage(), broken);
                }
            }, io).whenComplete((text, failure) -> SwingUtilities.invokeLater(() -> {
                if (failure != null) {
                    status.show(new StatusNote("Anmelde-Adapter nicht lesbar: " + cause(failure),
                            StatusNote.Tone.ERROR, null, null));
                } else {
                    showAdapterCode(withFile, text);
                }
            }));
        }

        @Override
        public void problem(String message) {
            status.show(new StatusNote(message, StatusNote.Tone.ERROR, null, null));
        }
    }

    /** Ein Klassenname aus dem Namen der Webseite: Buchstaben und Ziffern, dazu „Anmeldung“. */
    static String adapterClass(String websiteName) {
        StringBuilder name = new StringBuilder();
        boolean upper = true;
        for (char each : websiteName.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae")
                .replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss").toCharArray()) {
            if (Character.isLetterOrDigit(each) && each < 128) {
                name.append(upper ? Character.toUpperCase(each) : each);
                upper = false;
            } else {
                upper = true;
            }
        }
        if (name.length() == 0 || Character.isDigit(name.charAt(0))) {
            name.insert(0, "Webseite");
        }
        return name + "Anmeldung";
    }

    /**
     * Das eigene Java des Anmelde-Adapters in der Mitte (derselbe Editor wie beim Java-Testfall): Strg+S speichert in
     * die Bibliothek, danach stehen Übersetzungsfehler an ihrer Zeile.
     */
    private void showAdapterCode(Website website, String text) {
        javaCase.set(null);
        shownExport = null;
        Path libraryDirectory = book.directory();
        String file = website.adapter().javaFile();
        code.show(WebsiteBook.DIRECTORY + "/" + file, file.substring(file.lastIndexOf('/') + 1), text, true,
                (where, edited) -> {
                    WebsiteLibrary.writeJava(libraryDirectory, website, edited);
                    List<DocumentEditor.LineProblem> problems = new ArrayList<>();
                    LoginAdapters.check(edited).forEach(error -> problems.add(
                            new DocumentEditor.LineProblem((int) error.line(), error.message())));
                    SwingUtilities.invokeLater(() -> {
                        code.problems(problems);
                        status.show(problems.isEmpty() ? StatusNote.plain("Anmelde-Adapter gespeichert und übersetzt")
                                : new StatusNote("Anmelde-Adapter nicht übersetzbar: Zeile " + problems.get(0).line()
                                + ": " + problems.get(0).message(), StatusNote.Tone.ERROR, null, null));
                    });
                }, null);
        layoutCenter(true);
        javaPlate.show("Anmelde-Adapter der Webseite „" + website.name() + "“ (LoginStrategy): Strg+S speichert, "
                + "Fehler stehen an ihrer Zeile.", null, null);
    }

    /** Der Schlüssel oben: an nur, wenn Webseite, Adapter und KeePass-Eintrag der Rolle da sind; sonst sagt er warum. */
    private void updateLoginTest() {
        Website current = currentSite();
        TestUser role = loginRole(current);
        String why = current == null ? LOGIN_TEST_NO_WEBSITE
                : current.adapter().kind() == LoginAdapter.Kind.NONE ? LOGIN_TEST_NO_ADAPTER
                : role == null || role.vaultEntry().isEmpty() ? LOGIN_TEST_NO_ENTRY : null;
        loginTest.setEnabled(why == null && run.isEnabled());
        loginTest.setToolTipText(why == null ? LOGIN_TEST_TIP : why);
        String sessionWhy = why == null ? null : SESSION_PREFIX + why.substring(why.indexOf(':') + 1).strip();
        sessionBar.start.setEnabled(sessionWhy == null && directory != null && run.isEnabled());
        sessionBar.start.setToolTipText(sessionWhy == null ? SessionBar.START_TIP : sessionWhy);
        sessionBar.cut.setEnabled(project != null && directory != null);
        sessionBar.proposal.setEnabled(project != null && directory != null);
        updatePasswordChange();
    }

    /** Tooltips von „Passwort ändern“, wenn es nicht geht (UX 30.11.2026). */
    static final String PASSWORD_NO_ROLE = "Wähl zuerst eine Rolle in der Tabelle.";
    static final String PASSWORD_NO_ENTRY = "Die Rolle hat keinen KeePass-Eintrag.";
    static final String PASSWORD_BUSY = "Während einer Aufnahme oder Testsitzung geht das nicht.";

    /**
     * „Passwort ändern“ an der gewählten Rolle (Auftrag 3b): nur bedienbar, wenn die Rolle einen KeePass-Eintrag hat,
     * die Webseite eine Wechselseite und nichts läuft; sonst sagt der Tooltip warum.
     */
    private void updatePasswordChange() {
        Website current = currentSite();
        String chosen = site.roles().selectedName();
        TestUser role = current == null || chosen == null ? null : current.role(chosen);
        String why = role == null ? PASSWORD_NO_ROLE
                : role.vaultEntry().isEmpty() ? PASSWORD_NO_ENTRY
                : current.passwordChange().missing() != null ? current.passwordChange().missing()
                : runs.busy() || !run.isEnabled() ? PASSWORD_BUSY : null;
        site.changePasswordButton().setEnabled(why == null);
        site.changePasswordButton().setToolTipText(why == null
                ? com.aresstack.spaceharvester.app.ui.sites.RolesEditor.CHANGE_PASSWORD_TIP : why);
    }

    /**
     * Wechselt das Passwort von {@code role} (Auftrag 3b), im Ablauf von WD4J: Browser, Anmeldung über den Adapter,
     * Wechselseite, aktuelles Passwort, dann der Dialog mit dem Vorschlag, absenden, Rückfrage. Erst bei Ja wird
     * KeePass geändert; scheitert das oder war es Nein, hält ein Dialog das neue Passwort, bis man schließt.
     */
    void changePassword(Website website, TestUser role) {
        updatePasswordChange();
        if (!site.changePasswordButton().isEnabled()) {
            return;
        }
        com.aresstack.spaceharvester.provingground.site.PasswordChange change = website.passwordChange();
        String[] submitted = {null};
        // das gewählte Passwort, auch wenn danach etwas scheitert: das Absenden kann schon angekommen sein
        String[] chosen = {null};
        boolean[] accepted = {false};
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        updatePasswordChange();
        status.show(StatusNote.plain("Passwortwechsel der Rolle " + role.name() + ": Anmeldung …"));
        java.security.SecureRandom random = new java.security.SecureRandom();
        runs.changePassword(website, role, this::setup, () -> new KeePassTestCredentials(keePass),
                () -> book.login(website, true), new ProvingGroundRuns.PasswordAnswers() {
                    @Override
                    public String newPassword(String userName, String oldPassword) {
                        chosen[0] = onSwing(() -> com.aresstack.spaceharvester.app.ui.PasswordDialogs.askNew(
                                ProvingGroundWorkspace.this, change.rules(), userName, oldPassword, () -> {
                                    try {
                                        return change.rules().suggest(userName, oldPassword,
                                                java.time.LocalDate.now(), random);
                                    } catch (IllegalStateException none) {
                                        status.show(new StatusNote(none.getMessage(), StatusNote.Tone.WARNING,
                                                null, null));
                                        return "";
                                    }
                                }));
                        return chosen[0];
                    }

                    @Override
                    public void submitted(String newPassword) {
                        submitted[0] = newPassword;
                        accepted[0] = Boolean.TRUE.equals(onSwing(() -> com.aresstack.spaceharvester.app.ui
                                .PasswordDialogs.askAccepted(ProvingGroundWorkspace.this,
                                        change.confirmDelaySeconds())));
                    }
                },
                sent -> SwingUtilities.invokeLater(() -> {
                    finishedRun();
                    if (!sent) {
                        status.show(StatusNote.plain(PASSWORD_CANCELLED));
                    } else if (accepted[0]) {
                        savePassword(role, submitted[0]);
                    } else {
                        keepPassword(role, submitted[0], null, false);
                    }
                    submitted[0] = null;
                    chosen[0] = null;
                }),
                problem -> SwingUtilities.invokeLater(() -> {
                    finishedRun();
                    String held = chosen[0];
                    chosen[0] = null;
                    if (held != null) {
                        // nach der Wahl gescheitert (etwa beim Absenden): ob die Webseite es schon hat, weiß niemand;
                        // das Passwort bleibt im Dialog, gespeichert wird nur auf „Doch in KeePass speichern“
                        keepPassword(role, held, "Passwortwechsel: " + problem, false);
                    } else {
                        status.show(new StatusNote("Passwortwechsel: " + problem, StatusNote.Tone.ERROR, null, null));
                    }
                }));
    }

    static final String PASSWORD_CANCELLED = "Passwortwechsel abgebrochen. Nichts wurde abgeschickt.";
    static final String PASSWORD_NOTHING_SAVED = "Nichts gespeichert. In KeePass steht weiter das alte Passwort.";

    static String passwordSaved(TestUser role) {
        return "Das neue Passwort der Rolle " + role.name() + " steht in KeePass.";
    }

    /** Bei Ja: nur das Passwort des Eintrags ändern, im Hintergrund; scheitert es, hält ein Dialog das Passwort. */
    private void savePassword(TestUser role, String password) {
        io.execute(() -> {
            String why = null;
            char[] value = password.toCharArray();
            try {
                pairedKeePass().changePassword(role.vaultEntry(), value);
            } catch (Exception failed) {
                why = failed.getMessage() == null ? failed.getClass().getSimpleName()
                        : failed.getMessage().replace(password,
                        com.aresstack.spaceharvester.provingground.site.PasswordChange.HIDDEN);
            } finally {
                java.util.Arrays.fill(value, '\0');
            }
            String reason = why;
            SwingUtilities.invokeLater(() -> {
                if (reason == null) {
                    status.show(StatusNote.plain(passwordSaved(role)));
                } else {
                    keepPassword(role, password, reason, true);
                }
            });
        });
    }

    /**
     * Hält das neue Passwort, bis man schließt (nach Nein, einem Schreibfehler oder einem Fehler nach der Wahl);
     * Statuszeile erst danach. {@code retry}: KeePass hat das Schreiben schon versucht („Erneut speichern“).
     */
    private void keepPassword(TestUser role, String password, String reason, boolean retry) {
        boolean saved = com.aresstack.spaceharvester.app.ui.PasswordDialogs.keep(this, password, reason, retry,
                value -> pairedKeePass().changePassword(role.vaultEntry(), value));
        status.show(StatusNote.plain(saved ? passwordSaved(role) : PASSWORD_NOTHING_SAVED));
    }

    private KeePassLink pairedKeePass() {
        KeePassLink link = keePass.get();
        if (link == null || !link.paired()) {
            throw new IllegalStateException("KeePass ist nicht gekoppelt");
        }
        return link;
    }

    /** {@code ask} auf dem EDT, aus dem Lauf-Thread, mit seiner Antwort. */
    private static <T> T onSwing(java.util.function.Supplier<T> ask) {
        java.util.concurrent.atomic.AtomicReference<T> answer = new java.util.concurrent.atomic.AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> answer.set(ask.get()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.lang.reflect.InvocationTargetException broken) {
            throw new IllegalStateException(broken.getCause().getMessage(), broken.getCause());
        }
        return answer.get();
    }

    /** Vor dem Grund, warum keine Testsitzung starten kann (derselbe wie beim Schlüssel). */
    static final String SESSION_PREFIX = "Testsitzung starten: ";

    /** Die Rolle für „Anmeldung testen“: die gewählte Zeile im Reiter Webseite, sonst die Standardrolle. */
    private TestUser loginRole(Website current) {
        if (current == null) {
            return null;
        }
        String chosen = site.roles().selectedName();
        TestUser role = chosen == null ? null : current.role(chosen);
        return role != null ? role : current.role(current.defaultRole());
    }

    /** „Anmeldung testen“: Adresse aus KeePass öffnen, über den Adapter anmelden, Ergebnis ohne geheime Werte. */
    void testLogin() {
        Website current = currentSite();
        TestUser role = loginRole(current);
        if (current == null || role == null) {
            return;
        }
        Path probe = dataDirectory.get().resolve("proving-ground").resolve("anmeldung-testen")
                .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        siteBusy.setText("Anmeldung als Rolle " + role.name() + " wird getestet …");
        siteBusy.setBusy(true);
        status.show(StatusNote.plain("Anmeldung als Rolle " + role.name() + " wird getestet …"));
        io.execute(() -> {
            TestProject written;
            try {
                written = LoginProbe.write(current, role, probe);
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> loginTested("Anmeldung testen: " + broken.getMessage(), false));
                return;
            }
            SwingUtilities.invokeLater(() -> runs.run(written, probe, List.of(), this::setup,
                    () -> new KeePassTestCredentials(keePass), null, null, () -> book.login(current, true),
                    result -> SwingUtilities.invokeLater(() -> loginTested(LoginProbe.report(result, role),
                            result.passed())),
                    problem -> SwingUtilities.invokeLater(() -> loginTested("Anmeldung testen: " + problem,
                            false))));
        });
    }

    private void loginTested(String message, boolean passed) {
        siteBusy.setBusy(false);
        finishedRun();
        updateLoginTest();
        status.show(new StatusNote(message, passed ? StatusNote.Tone.PLAIN : StatusNote.Tone.ERROR, null, null));
    }

    private void show(TestProject read, String note, StatusNote.Tone tone) {
        project = read;
        create.setToolTipText(read == null && projects.isEmpty() ? CREATE_TIP : PLUS_TIP);
        if (read != null && directory != null) {
            projects.put(directory, read);
        }
        rebuildTree();
        DefaultMutableTreeNode active = findNode(each -> each.kind() == Kind.PROJECT
                && each.base().equals(directory));
        if (active != null) {
            tree.setSelectionPath(new TreePath(active.getPath()));
        } else {
            tree.clearSelection();
            selected();
        }
        status.show(new StatusNote(note, tone, null, null));
        if (read != null && read.suites().isEmpty() && tone == StatusNote.Tone.PLAIN) {
            status.show(StatusNote.plain(NO_SUITE));
        }
        updateOffer();
    }

    /**
     * Baut den Baum aus allen Testprojekten neu: Projekt › Suite (Ordner, zugleich Feature-Datei) › Testfälle und der
     * Ordner „Glue“ mit den Java-Schritten (Angelo 01.12.2026: Features und Glue getrennt, wie bei Cucumber).
     */
    private void rebuildTree() {
        root.removeAllChildren();
        for (Map.Entry<Path, TestProject> each : projects.entrySet()) {
            Path base = each.getKey();
            TestProject read = each.getValue();
            DefaultMutableTreeNode projectNode = new DefaultMutableTreeNode(Node.project(read.name().isEmpty()
                    ? DEFAULT_PROJECT : read.name(), base), true);
            Map<String, List<String>> steps = glue.getOrDefault(base, Map.of());
            for (TestSuite suite : read.suites()) {
                DefaultMutableTreeNode suiteNode = new DefaultMutableTreeNode(Node.suite(base, suite), true);
                for (TestCaseEntry testCase : suite.cases()) {
                    suiteNode.add(new DefaultMutableTreeNode(Node.testCase(base, suite, testCase), false));
                }
                if (steps.containsKey(suite.id())) {
                    DefaultMutableTreeNode glueNode = new DefaultMutableTreeNode(Node.glue(base, suite), true);
                    for (String step : steps.get(suite.id())) {
                        glueNode.add(new DefaultMutableTreeNode(Node.step(base, suite, step), false));
                    }
                    suiteNode.add(glueNode);
                }
                projectNode.add(suiteNode);
            }
            root.add(projectNode);
        }
        treeModel.reload();
        for (int row = 0; row < tree.getRowCount(); row++) {
            tree.expandRow(row);
        }
    }

    /** Der erste Knoten im Baum, auf den {@code wanted} zutrifft, oder null. */
    private DefaultMutableTreeNode findNode(java.util.function.Predicate<Node> wanted) {
        java.util.Enumeration<javax.swing.tree.TreeNode> all = root.preorderEnumeration();
        while (all.hasMoreElements()) {
            if (all.nextElement() instanceof DefaultMutableTreeNode each && each.getUserObject() instanceof Node node
                    && wanted.test(node)) {
                return each;
            }
        }
        return null;
    }

    /** Wählt den Knoten mit diesem {@link Node#key}, sonst den nächsten darüber, der noch da ist. */
    private void selectKey(Node wanted) {
        DefaultMutableTreeNode found = findNode(each -> each.key().equals(wanted.key()));
        if (found == null && wanted.suite() != null) {
            found = findNode(each -> each.kind() == Kind.SUITE && each.base().equals(wanted.base())
                    && each.suite().id().equals(wanted.suite().id()));
        }
        if (found == null) {
            found = findNode(each -> each.kind() == Kind.PROJECT && each.base().equals(wanted.base()));
        }
        if (found != null) {
            TreePath path = new TreePath(found.getPath());
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        }
    }

    /** Das Angebot in der Mitte führt Schritt für Schritt: Projekt anlegen, Suite anlegen, Testfall aufnehmen. */
    private void updateOffer() {
        Node node = selectedNode();
        boolean busy = recording != null || !run.isEnabled() || opening;
        if (directory == null || busy) {
            noOffer();
        } else if (project == null) {
            offer(OFFER_PROJECT, CREATE_TIP, this::createProject);
        } else if (project.suites().isEmpty()) {
            offer(OFFER_SUITE, SUITE_TIP, this::askSuite);
        } else if (node != null && node.kind() == Kind.GLUE) {
            offer(OFFER_STEP_FILE, STEP_FILE_TIP, this::askStepFile);
        } else if (node != null && node.kind() != Kind.PROJECT) {
            noOffer(); // Testfall, Suite (ihre Feature-Datei) und Schritt-Datei zeigen sich selbst
        } else if (node != null && count(project) > 0) {
            noOffer();
        } else {
            offer(OFFER_RECORD, RECORD_TIP, this::startRecording);
        }
    }

    private void offer(String label, String tip, Runnable action) {
        offer.button().setText(label);
        offer.button().setToolTipText(tip);
        offerAction = action;
        offer.offer(true);
        // solange der Weg geführt wird: leere Schrittansicht, keine Editoren
        viewTabs.bar().setVisible(false);
        showCard(STEPS);
    }

    private void noOffer() {
        offer.offer(false);
        viewTabs.bar().setVisible(currentViews != null);
        if (currentViews != null) {
            showCard(viewTabs.tabs().selected());
        }
    }

    private void askSuite() {
        String name = Dialogs.askText(this, "Neue Suite", "Name der Suite", "");
        if (name != null && !name.isBlank()) {
            createSuite(name.strip());
        }
    }

    /** Wählt im gezeigten Projekt den Knoten des Testfalls oder (ohne {@code caseId}) der Suite. */
    private void select(String suiteId, String caseId) {
        DefaultMutableTreeNode found = findNode(node -> node.base().equals(directory) && node.suite() != null
                && node.suite().id().equals(suiteId) && (caseId == null ? node.kind() == Kind.SUITE
                : node.kind() == Kind.CASE && node.testCase().id().equals(caseId)));
        if (found != null) {
            TreePath path = new TreePath(found.getPath());
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
        }
    }

    /** „Testprojekt anlegen“ in der Mitte: das erste Projekt im Ordner heißt „Testprojekt“. */
    void createProject() {
        createProject(DEFAULT_PROJECT);
    }

    /** Fragt den Namen und legt im Ordner der Testprojekte ein neues an (Angelo 01.12.2026: mehrere Projekte). */
    private void askProject() {
        String name = Dialogs.askText(this, "Neues Testprojekt", "Name des Testprojekts", "");
        if (name != null && !name.isBlank()) {
            createProject(name.strip());
        }
    }

    /**
     * Ein leeres Testprojekt {@code name} in einem eigenen Unterordner des Ordners der Testprojekte. Ist der Ordner
     * selbst noch leer und hat kein Projekt, und wurde er so gewählt, entsteht das Projekt wie bisher direkt darin.
     */
    void createProject(String name) {
        Path folderOfProjects = workspace != null ? workspace : directory;
        if (folderOfProjects == null) {
            return;
        }
        boolean here = projects.isEmpty() && directory != null && !directory.equals(dataDirectory.get()
                .resolve("proving-ground")) && isEmptyFolder(directory);
        CompletableFuture.supplyAsync(() -> {
            try {
                List<String> taken = taken(folderOfProjects);
                // das erste heißt wie bisher „Testprojekt“, weitere bekommen eine lesbare ID ihres Namens
                Path target = here ? directory : folderOfProjects.resolve(DEFAULT_PROJECT.equals(name)
                        && !taken.contains(name) ? name : TestProject.newId(name, taken));
                ProjectFile.write(TestProject.of(here && directory.getFileName() != null
                        && DEFAULT_PROJECT.equals(name) ? directory.getFileName().toString() : name, List.of()), target);
                return target;
            } catch (IOException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }).whenComplete((target, failure) -> SwingUtilities.invokeLater(() -> {
            if (failure != null) {
                status.show(new StatusNote("Anlegen fehlgeschlagen: " + cause(failure), StatusNote.Tone.ERROR,
                        null, null));
            } else {
                open(target);
            }
        }));
    }

    /** Die Namen der Unterordner, die schon vergeben sind. */
    private static List<String> taken(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (var children = Files.list(folder)) {
            return children.map(each -> each.getFileName().toString()).toList();
        }
    }

    private static boolean isEmptyFolder(Path folder) {
        try (var children = Files.list(folder)) {
            return children.findAny().isEmpty();
        } catch (IOException missing) {
            return true;
        }
    }

    /** Zeigt die Schritte des gewählten Testfalls; Suite und Projekt zeigen keine Schritte. */
    private void selected() {
        Node node = selectedNode();
        if (node != null && directory != null && !node.base().equals(directory)) {
            if (recording != null || session != null || !run.isEnabled()) {
                // Aufnahme, Sitzung und Lauf gehören zum gezeigten Projekt: erst beenden
                status.show(new StatusNote("Erst Aufnahme, Testsitzung oder Lauf beenden, dann das Projekt wechseln",
                        StatusNote.Tone.WARNING, null, null));
                TreePath back = lastSelection;
                SwingUtilities.invokeLater(() -> tree.setSelectionPath(back));
                return;
            }
            activate(node.base());
        }
        lastSelection = tree.getSelectionPath();
        title.setText(node == null ? "Proving Ground" : node.label());
        steps.show(null, null, null);
        shownCase = null;
        shownEntry = null;
        shownExport = null;
        javaCase.set(null);
        code.clear();
        gherkin.clear();
        stepCode.clear();
        if (caseSplit.getLeftComponent() != code) {
            int location = caseSplit.getDividerLocation();
            caseSplit.setLeftComponent(code);
            caseSplit.setDividerLocation(location);
        }
        showJava(false);
        Kind kind = node == null || directory == null ? null : node.kind();
        layoutTop(kind == Kind.CASE || kind == Kind.SUITE ? caseArea : kind == Kind.STEP ? stepCode : views);
        shownSuite = node == null ? null : node.suite();
        // Project and suite show the report of the last run, a test case its own result (below)
        report.setText(node == null || node.testCase() == null ? lastRun : "");
        updateUsers();
        showEditors(node);
        updateOffer();
        if (kind == Kind.SUITE) {
            showSuiteFeature(node.suite());
            return;
        }
        if (kind == Kind.STEP) {
            showStepFile(node.step());
            return;
        }
        if (node == null || node.testCase() == null || directory == null) {
            return;
        }
        TestCaseEntry entry = node.testCase();
        String reference = TestProject.reference(node.suite(), entry);
        Path base = directory;
        TestProject current = project;
        JUnitExport.Launch launch = junitLaunch();
        CompletableFuture.supplyAsync(() -> {
            try {
                TestCase read = ProjectFile.readCase(base, entry);
                if (entry.gherkin()) {
                    return new Shown(read, ProjectFile.readFeature(base, entry), null, GherkinCode.readSteps(base));
                }
                if (entry.java()) {
                    return new Shown(read, ProjectFile.readJava(base, entry), null, Map.of());
                }
                ProjectRunner.CaseExport export = ProjectRunner.export(current, ProjectRunner.files(base), reference,
                        launch);
                return new Shown(read, export.export().source(), export, Map.of());
            } catch (IOException | RuntimeException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }, io).whenComplete((shown, failure) -> SwingUtilities.invokeLater(() -> {
            if (selectedNode() != node) {
                return;
            }
            if (failure != null) {
                report.setText("Testfall nicht lesbar: " + cause(failure));
                return;
            }
            CaseRunResult result = results.get(reference);
            shownCase = shown.testCase();
            shownEntry = project.suite(node.suite().id()).testCase(entry.id());
            shownExport = shown.export();
            steps.show(shownCase, shownEntry, result);
            report.setText(result == null ? "" : result.render());
            if (shownEntry.gherkin()) {
                showGherkin(shownEntry, shown.code(), shown.steps());
            } else {
                showCode(node.suite(), shownEntry, shown.code());
            }
        }));
    }

    /** Macht das Projekt im Ordner {@code base} zum gezeigten (Wahl im Baum). */
    private void activate(Path base) {
        if (directory != null && project != null) {
            projects.put(directory, project); // Änderungen des bisherigen Projekts bleiben beim Zurückwechseln
        }
        TestProject chosen = projects.get(base);
        directory = base;
        projectForChat(base);
        project = chosen;
        results.clear();
        lastRun = "";
        report.setText("");
        AppState.shared().put(PROJECT_KEY, base.toString());
        if (chosen != null && chosen.website() != null) {
            Path folderOfProject = base;
            String website = chosen.website();
            io.execute(() -> {
                try {
                    WebsiteLibrary.noteUse(book.directory(), folderOfProject, website);
                } catch (IOException notNoted) {
                    // nur eine Notiz, welche Projekte die Webseite nutzen; das Projekt läuft ohne sie
                }
            });
        }
    }

    /**
     * Zeigt die Feature-Datei der Suite statt der leeren Hooks (Angelo 01.12.2026): Die Suite ist das Feature, ihre
     * Gherkin-Testfälle sind die Szenarien darin; darunter der Java-Schritt der gewählten Zeile. Eine Suite ohne Datei
     * (von vor dieser Version) bekommt sie mit dem ersten Speichern.
     */
    private void showSuiteFeature(TestSuite suite) {
        Path base = directory;
        TestSuite current = project == null ? null : project.suite(suite.id());
        if (current == null || base == null) {
            return;
        }
        String location = current.featureFile() != null ? current.featureFile()
                : ProjectFile.defaultSuiteFeature(base, current.id(), featureFiles(project));
        boolean fresh = current.featureFile() == null;
        Node node = selectedNode();
        CompletableFuture.supplyAsync(() -> {
            try {
                String text = Files.exists(base.resolve(location)) ? ProjectFile.readText(base, location)
                        : com.aresstack.spaceharvester.provingground.gherkin.FeatureTemplate.feature(current.name());
                return Map.entry(text, GherkinCode.readSteps(base));
            } catch (IOException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }, io).whenComplete((read, failure) -> SwingUtilities.invokeLater(() -> {
            if (selectedNode() != node) {
                return;
            }
            if (failure != null) {
                report.setText("Feature-Datei nicht lesbar: " + cause(failure));
                return;
            }
            int location0 = caseSplit.getDividerLocation();
            caseSplit.setLeftComponent(gherkin);
            caseSplit.setDividerLocation(location0);
            gherkin.show(base, location, read.getKey(), read.getValue(), -1, (where, edited) -> {
                ProjectFile.writeText(base, location, edited);
                if (fresh) {
                    SwingUtilities.invokeLater(() -> {
                        TestSuite now = project == null || !base.equals(directory) ? null : project.suite(current.id());
                        if (now != null && now.featureFile() == null) {
                            editSuite(now.id(), each -> each.withFeatureFile(location));
                            refreshTree();
                        }
                    });
                }
            });
        }));
    }

    /** Die Feature-Dateien, die im Projekt schon vergeben sind (Suiten und Testfälle). */
    private static List<String> featureFiles(TestProject read) {
        List<String> files = new ArrayList<>();
        for (TestSuite suite : read.suites()) {
            if (suite.featureFile() != null) {
                files.add(suite.featureFile());
            }
            suite.cases().stream().filter(TestCaseEntry::gherkin).forEach(each -> files.add(each.featureFile()));
        }
        return files;
    }

    /** Zeigt eine Java-Schritt-Datei groß in der Mitte; Strg+S speichert sie. */
    private void showStepFile(String simple) {
        Path base = directory;
        Node node = selectedNode();
        CompletableFuture.supplyAsync(() -> {
            try {
                return Files.readString(ProjectFile.stepFile(base, simple), java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }, io).whenComplete((text, failure) -> SwingUtilities.invokeLater(() -> {
            if (selectedNode() != node) {
                return;
            }
            if (failure != null) {
                status.show(new StatusNote("Schritt-Datei nicht lesbar: " + cause(failure), StatusNote.Tone.ERROR,
                        null, null));
                return;
            }
            stepCode.show(ProjectFile.STEPS_FOLDER + "/" + simple + ".java", simple + ".java", text, true,
                    (where, edited) -> ProjectFile.writeStep(base, simple, edited), null);
        }));
    }

    /** Liest Projekt und Glue des gezeigten Projekts neu ein und baut den Baum neu; die Auswahl bleibt. */
    private void refreshTree() {
        Node chosen = selectedNode();
        if (gherkin.shown()) {
            gherkin.saveDirty();
        }
        if (stepCode.shown() && stepCode.dirty()) {
            stepCode.save();
        }
        if (project != null && directory != null) {
            projects.put(directory, project);
            try {
                glue.put(directory, glueOf(directory, project));
            } catch (IOException unreadable) {
                glue.remove(directory);
            }
        }
        rebuildTree();
        if (chosen != null) {
            selectKey(chosen);
        }
    }

    /** Zeigt einen Gherkin-Testfall: Text oben, Java-Schritt der gewählten Zeile darunter; Tabelle nur zum Ansehen. */
    private void showGherkin(TestCaseEntry entry, String text, Map<String, String> stepSources) {
        int divider = caseSplit.getDividerLocation();
        caseSplit.setLeftComponent(gherkin);
        caseSplit.setDividerLocation(divider);
        Path base = directory;
        String location = entry.featureFile();
        gherkin.show(base, location, text, stepSources,
                com.aresstack.spaceharvester.provingground.gherkin.FeatureText.scenarioLine(text, entry.name()),
                (where, edited) -> ProjectFile.writeText(base, location, edited));
        steps.readOnly(true);
        for (IconButton stepTool : new IconButton[] {up, down, delete, screenshot}) {
            stepTool.setEnabled(false);
        }
    }

    /** Was zu einem Testfall gelesen wird: seine Schritte und sein Java-Code (beim aufgenommenen der Export). */
    private record Shown(TestCase testCase, String code, ProjectRunner.CaseExport export, Map<String, String> steps) {
    }

    /** Zeigt den Java-Code des Testfalls; die erste Änderung an einem aufgenommenen macht ihn zum Java-Testfall. */
    private void showCode(TestSuite suite, TestCaseEntry entry, String text) {
        if (entry.java()) {
            javaCase.set(entry);
        }
        String className = JavaTestClass.className(text);
        String simple = className == null ? JUnitExport.className(entry.name())
                : className.substring(className.lastIndexOf('.') + 1);
        String location = entry.java() ? entry.javaFile() : ProjectFile.defaultJavaFile(suite.id(), simple);
        Path base = directory;
        // A recorded test case others use as a precondition stays recorded (a Java test case cannot be one): its code
        // is only shown, with the offer to copy it as a new Java test case (Nachtrag 1b, A1).
        List<String> usedBy = entry.java() ? List.of()
                : project.usedAsPrecondition(TestProject.reference(suite, entry));
        code.show(location, simple + ".java", text, entry.java(),
                (where, edited) -> {
                    TestCaseEntry target = javaCase.get();
                    if (target == null) {
                        throw new IOException("Testfall ist noch nicht in Java geschrieben");
                    }
                    ProjectFile.writeJava(base, target, edited);
                },
                usedBy.isEmpty() ? edited -> becomeJava(suite, entry, simple, edited) : null);
        showJava(entry.java());
        if (!usedBy.isEmpty()) {
            javaPlate.show("Vorbedingung von " + String.join(", ", usedBy) + "." + USED_NOTE, COPY_AS_JAVA,
                    () -> copyAsJava(suite, entry, simple, text));
        }
    }

    /**
     * Ein aufgenommener Testfall, den andere als Vorbedingung benutzen, als neuer Java-Testfall daneben: eigene
     * Aufnahme (Kopie der Schritte), eigene .java-Datei mit dem gezeigten Code; der aufgenommene bleibt, wie er ist.
     */
    void copyAsJava(TestSuite suite, TestCaseEntry entry, String className, String text) {
        if (project == null || directory == null || project.suite(suite.id()) == null) {
            return;
        }
        TestSuite current = project.suite(suite.id());
        TestCaseEntry fresh = newCase(current, entry.name() + " Java");
        TestCaseEntry copy = new TestCaseEntry(fresh.id(), entry.name() + " (Java)", fresh.file(), entry.user(),
                entry.scope(), entry.preconditions(), entry.steps(), entry.description(),
                freeJavaFile(current, className + "Java"));
        TestProject changed = project.withSuite(current.withCase(copy));
        Path base = directory;
        List<String> lost = notTaken(shownExport);
        io.execute(() -> {
            try {
                TestCaseFile.write(ProjectFile.readCase(base, entry), base.resolve(copy.file()));
                // the copy compares like its original: the reference images go with it (Nachtrag 1b, C2)
                copyTree(ProjectFile.screenshotReferences(base, entry), ProjectFile.screenshotReferences(base, copy));
                ProjectFile.writeJava(base, copy, text);
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> {
                    reopen(base, suite.id(), copy.id());
                    status.show(new StatusNote("Java-Testfall angelegt: " + copy.javaFile() + notTakenText(lost),
                            tone(lost), null, null));
                });
            } catch (IOException | RuntimeException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Kopieren fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /**
     * Ein Java-Testfall, der aus einer Aufnahme entstand, wird nach Rückfrage wieder der aufgenommene (Nachtrag 1b,
     * A3); die Schritte sind noch da, die .java-Datei bleibt im Ordner liegen.
     */
    void backToRecording(boolean ask) {
        TestCaseEntry entry = javaCase.get();
        TestSuite suite = shownSuite;
        if (entry == null || suite == null || project == null || directory == null
                || project.suite(suite.id()) == null) {
            return;
        }
        if (ask && !Dialogs.confirm(this, BACK_TO_RECORDING, "„" + entry.name() + "“ wieder aus seiner Aufnahme "
                + "abspielen? Die Datei " + entry.javaFile() + " bleibt im Ordner liegen.")) {
            return;
        }
        String javaFile = entry.javaFile();
        TestCaseEntry recorded = entry.withJavaFile(null);
        javaCase.set(null);
        TestProject changed = project.withSuite(project.suite(suite.id()).withCase(recorded));
        Path base = directory;
        io.execute(() -> {
            try {
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> {
                    reopen(base, suite.id(), recorded.id());
                    status.show(StatusNote.plain("Wieder aufgenommener Testfall; " + javaFile + " bleibt liegen"));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /**
     * Die erste Änderung am Code eines aufgenommenen Testfalls (Angelo 28.11.2026, „Code wird ab dann die Quelle“):
     * Er wird ein Java-Testfall mit eigener .java-Datei, die Schritte bleiben zum Ansehen.
     */
    private void becomeJava(TestSuite suite, TestCaseEntry entry, String className, String edited) {
        if (project == null || directory == null || project.suite(suite.id()) == null) {
            return;
        }
        TestCaseEntry java = entry.withJavaFile(freeJavaFile(suite, className));
        List<String> lost = notTaken(shownExport);
        javaCase.set(java);
        shownEntry = java;
        shownExport = null;
        TestProject changed = project.withSuite(project.suite(suite.id()).withCase(java));
        project = changed;
        replaceNode(suite.id(), java);
        Path base = directory;
        save(() -> {
            ProjectFile.writeJava(base, java, edited);
            ProjectFile.write(changed, base);
        }, "Java-Testfall angelegt: " + java.javaFile() + notTakenText(lost), tone(lost));
        code.save();
        steps.show(shownCase, java, null);
        showJava(true);
    }

    /**
     * Was beim Wechsel zu Java nicht übernommen wird (Nachtrag 1b, C3): die Schritte, die nur Kommentar bleiben, und
     * die Anmeldung über den Anmelde-Adapter der Webseite (Nachtrag 2b A: sie läuft nur, wenn Space Harvester den Test
     * ausführt).
     */
    private List<String> notTaken(ProjectRunner.CaseExport export) {
        List<String> lost = new ArrayList<>(export == null ? List.of() : export.export().notExported());
        if (export != null && hasLoginAdapter()) {
            lost.add(LOGIN_NOT_TAKEN);
        }
        return lost;
    }

    /** Ob die Webseite des Projekts einen Anmelde-Adapter hat. */
    private boolean hasLoginAdapter() {
        Website site = currentSite();
        return site != null && site.adapter() != null && site.adapter().kind() != LoginAdapter.Kind.NONE;
    }

    /** In der Meldung beim Export: die Anmeldung über den Adapter ist nicht Teil der Klasse (Nachtrag 2b A). */
    static final String LOGIN_NOT_TAKEN = "Anmeldung über den Anmelde-Adapter (nur beim Ausführen in Space Harvester)";

    /** Hinter der Meldung: welche Schritte nicht übernommen wurden, oder nichts. */
    static String notTakenText(List<String> lost) {
        return lost.isEmpty() ? "" : NOT_TAKEN + String.join(" · ", lost);
    }

    private static StatusNote.Tone tone(List<String> lost) {
        return lost.isEmpty() ? StatusNote.Tone.PLAIN : StatusNote.Tone.WARNING;
    }

    /** Kopiert einen Ordner samt Inhalt, wenn es ihn gibt; vorhandene Dateien im Ziel bleiben. */
    private static void copyTree(Path from, Path to) throws IOException {
        if (from == null || to == null || !Files.isDirectory(from)) {
            return;
        }
        try (var files = Files.walk(from)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else if (!Files.exists(target)) {
                    Files.copy(file, target);
                }
            }
        }
    }

    /** {@code <suite>/<Klasse>.java}, mit Zähler, falls schon ein anderer Testfall die Datei hat. */
    private String freeJavaFile(TestSuite suite, String className) {
        java.util.Set<String> taken = new java.util.HashSet<>();
        project.suites().forEach(s -> s.cases().forEach(c -> {
            if (c.java()) {
                taken.add(c.javaFile());
            }
        }));
        String file = ProjectFile.defaultJavaFile(suite.id(), className);
        for (int n = 2; taken.contains(file) || directory != null && Files.exists(directory.resolve(file)); n++) {
            file = ProjectFile.defaultJavaFile(suite.id(), className + n);
        }
        return file;
    }

    /** Ersetzt im Baum den Knoten des Testfalls (gleiche ID), ohne die Auswahl zu verlieren. */
    private void replaceNode(String suiteId, TestCaseEntry entry) {
        DefaultMutableTreeNode found = find(root, suiteId, entry.id());
        if (found != null && found.getUserObject() instanceof Node old) {
            found.setUserObject(Node.testCase(old.base(), project.suite(suiteId), entry));
            treeModel.nodeChanged(found);
        }
    }

    private DefaultMutableTreeNode find(DefaultMutableTreeNode parent, String suiteId, String caseId) {
        return findNode(node -> node.kind() == Kind.CASE && node.base().equals(directory)
                && node.suite().id().equals(suiteId) && node.testCase().id().equals(caseId));
    }

    /** Ein Java-Testfall: Hinweis über den Schritten, Tabelle nur zum Ansehen, Knöpfe für Schritte aus. */
    private void showJava(boolean java) {
        steps.readOnly(java);
        table.setToolTipText(java ? JAVA_NOTE : null);
        if (java) {
            // only one that came from a recording can go back to it (Nachtrag 1b, A3)
            boolean recorded = shownCase != null && shownCase.size() > 0;
            javaPlate.show(JAVA_NOTE, recorded ? BACK_TO_RECORDING : null,
                    recorded ? () -> backToRecording(true) : null);
        } else {
            javaPlate.dismiss();
        }
        for (IconButton stepTool : new IconButton[] {up, down, delete, screenshot}) {
            stepTool.setEnabled(!java);
        }
    }

    /** Mit gewähltem Testfall: Code links, Ansichten rechts; sonst füllen die Ansichten die Mitte. */
    private void layoutCenter(boolean withCode) {
        layoutTop(withCode ? caseArea : views);
    }

    /**
     * Was die Mitte über dem Bericht zeigt: {@code caseArea} (Code bzw. Feature-Datei links, Ansichten rechts),
     * {@code views} allein, oder eine Schritt-Datei ({@code stepCode}) allein.
     */
    private void layoutTop(java.awt.Component top) {
        boolean withCode = top == caseArea;
        helps.forEach((card, button) -> button.popup().text(card, withCode && CASE_VIEWS.contains(card)
                ? "Java-Code links: " + HELP_JAVA + "\n\n" + card + " rechts: " + HELP_TEXTS.get(card)
                : HELP_TEXTS.get(card)));
        if (centerSplit.getTopComponent() == top) {
            return;
        }
        int location = centerSplit.getDividerLocation();
        if (withCode) {
            caseSplit.setRightComponent(views);
            centerSplit.setTopComponent(caseArea);
            restoreCodeShare();
        } else {
            caseSplit.remove(views);
            centerSplit.setTopComponent(top);
        }
        if (centerSplit.getBottomComponent().isVisible()) {
            centerSplit.setDividerLocation(location);
        }
        centerSplit.revalidate();
        centerSplit.repaint();
        findBar.areaChanged();
    }

    private void restoreCodeShare() {
        codeShare.restore();
    }

    /** Der Code des gezeigten Testfalls (für Tests). */
    CaseCode code() {
        return code;
    }

    /** Die Ansichten des gewählten Knotens, null ohne (für Tests). */
    List<String> currentViews() {
        return currentViews;
    }

    /** Die gezeigte Schritt-Datei (für Tests). */
    CaseCode stepCode() {
        return stepCode;
    }

    /** Die Meldung über den Schritten (für Tests). */
    MessagePlate javaPlate() {
        return javaPlate;
    }

    /** Fragt den Namen und legt in der gewählten Suite einen leeren Java-Testfall an. */
    private void askJavaCase() {
        String name = Dialogs.askText(this, "Neuer Java-Testfall", "Name des Testfalls", "");
        if (name != null && !name.isBlank()) {
            createJavaCase(name.strip());
        }
    }

    /** Fragt den Namen und legt in der gewählten Suite einen Gherkin-Testfall an. */
    private void askGherkinCase() {
        String name = Dialogs.askText(this, "Neuer Gherkin-Testfall", "Name des Testfalls", "");
        if (name != null && !name.isBlank()) {
            createGherkinCase(name.strip());
        }
    }

    /**
     * Ein neuer Gherkin-Testfall (ADR 0050, Schritt 5): eine {@code .feature}-Datei mit Funktionalität und Szenario
     * seines Namens, in der gewählten Suite (sonst der ersten); die Schritte schreibt der Tester darunter.
     */
    void createGherkinCase(String name) {
        if (project == null || directory == null) {
            status.show(new StatusNote(NO_PROJECT, StatusNote.Tone.WARNING, null, null));
            return;
        }
        Node node = selectedNode();
        TestSuite suite = node != null && node.suite() != null ? project.suite(node.suite().id())
                : project.suites().isEmpty() ? TestSuite.of(TestProject.newId(FIRST_SUITE, List.of()), FIRST_SUITE,
                List.of()) : project.suites().get(0);
        // Die Suite ist das Feature, der neue Testfall ein Szenario darin (Angelo 01.12.2026, wie bei Cucumber).
        Path base = directory;
        String location = suite.featureFile() != null ? suite.featureFile()
                : ProjectFile.defaultSuiteFeature(base, suite.id(), featureFiles(project));
        boolean showing = gherkin.shown() && location.equals(gherkin.featureLocation());
        if (showing) {
            gherkin.saveAll();
        }
        if (scenarioTaken(location, name, null)) {
            status.show(new StatusNote(scenarioTakenNote(name), StatusNote.Tone.WARNING, null, null));
            return;
        }
        String edited = showing ? gherkin.featureText() : null;
        TestCaseEntry entry = newCase(suite, name).withFeatureFile(location);
        TestProject changed = project.withSuite(suite.withFeatureFile(location).withCase(entry));
        // sofort im Speicher: ein noch ausstehendes Speichern der Suite-Datei schreibt sonst das alte Projekt zurück
        project = changed;
        projects.put(base, changed);
        String suiteName = suite.name();
        io.execute(() -> {
            try {
                String before = edited != null ? edited : Files.exists(base.resolve(location))
                        ? ProjectFile.readText(base, location)
                        : com.aresstack.spaceharvester.provingground.gherkin.FeatureTemplate.feature(suiteName);
                ProjectFile.writeText(base, location,
                        com.aresstack.spaceharvester.provingground.gherkin.FeatureText.withScenario(before, name));
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> {
                    reopen(base, suite.id(), entry.id());
                    status.show(StatusNote.plain("Szenario „" + name + "“ angelegt in " + entry.featureFile()));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** Ein neuer Java-Testfall: die leere JUnit-Klasse des Exports, in der gewählten Suite (sonst der ersten). */
    void createJavaCase(String name) {
        if (project == null || directory == null) {
            status.show(new StatusNote(NO_PROJECT, StatusNote.Tone.WARNING, null, null));
            return;
        }
        Node node = selectedNode();
        TestSuite suite = node != null && node.suite() != null ? project.suite(node.suite().id())
                : project.suites().isEmpty() ? TestSuite.of(TestProject.newId(FIRST_SUITE, List.of()), FIRST_SUITE,
                List.of()) : project.suites().get(0);
        JUnitExport.Result empty = JUnitExport.export(new TestCase(name), junitLaunch());
        TestCaseEntry entry = newCase(suite, name).withJavaFile(freeJavaFile(suite, empty.className()));
        TestProject changed = project.withSuite(suite.withCase(entry));
        Path base = directory;
        io.execute(() -> {
            try {
                ProjectFile.writeJava(base, entry, empty.source());
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> {
                    reopen(base, suite.id(), entry.id());
                    status.show(StatusNote.plain("Java-Testfall angelegt: " + entry.javaFile()));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /**
     * Startet einen Lauf; ist ein Java-Testfall gewählt, wird sein Code vorher gespeichert und übersetzt, und
     * Übersetzungsfehler stehen an ihrer Zeile statt eines Laufs.
     */
    private void startChecked(List<String> only, JUnitExport.Launch junit) {
        if (gherkin.shown() && directory != null) {
            startGherkin(only);
            return;
        }
        TestCaseEntry java = javaCase.get();
        if (java == null || !code.shown() || directory == null) {
            start(only, junit);
            return;
        }
        String text = code.text();
        Path base = directory;
        status.show(StatusNote.plain("Java-Code wird übersetzt …"));
        CompletableFuture.supplyAsync(() -> {
            try {
                ProjectFile.writeJava(base, java, text);
            } catch (IOException broken) {
                throw new IllegalStateException("Speichern fehlgeschlagen: " + broken.getMessage(), broken);
            }
            return JavaTestClass.check(text);
        }, io).whenComplete((errors, failure) -> SwingUtilities.invokeLater(() -> {
            if (failure != null) {
                status.show(new StatusNote(cause(failure), StatusNote.Tone.ERROR, null, null));
                return;
            }
            code.save();
            if (errors.isEmpty()) {
                start(only, junit);
                return;
            }
            code.problems(errors.stream().map(e -> new DocumentEditor.LineProblem((int) e.line(), e.message()))
                    .toList());
            status.show(new StatusNote("Nicht übersetzbar: " + Texts.count(errors.size(), "Fehler", "Fehler")
                    + " – im Code unterstrichen", StatusNote.Tone.ERROR, null, null));
        }));
    }

    /**
     * Startet einen Gherkin-Testfall: Text und Schritte werden vorher gespeichert und die Schritte übersetzt;
     * Übersetzungsfehler stehen an ihrer Zeile im Schritt statt eines Laufs.
     */
    private void startGherkin(List<String> only) {
        String location = gherkin.featureLocation();
        String text = gherkin.featureText();
        Map<String, String> stepFiles = gherkin.stepFiles();
        List<String> sources = List.copyOf(stepFiles.values());
        Path base = directory;
        status.show(StatusNote.plain("Gherkin-Schritte werden übersetzt …"));
        CompletableFuture.supplyAsync(() -> {
            try {
                // Text und Schritte stehen vor dem Lauf auf der Platte: der Lauf liest sie dort
                ProjectFile.writeText(base, location, text);
                for (Map.Entry<String, String> step : stepFiles.entrySet()) {
                    ProjectFile.writeStep(base, step.getKey(), step.getValue());
                }
            } catch (IOException broken) {
                throw new IllegalStateException("Speichern fehlgeschlagen: " + broken.getMessage(), broken);
            }
            return com.aresstack.spaceharvester.provingground.gherkin.GherkinRun.check(sources);
        }, io).whenComplete((errors, failure) -> SwingUtilities.invokeLater(() -> {
            if (failure != null) {
                status.show(new StatusNote(cause(failure), StatusNote.Tone.ERROR, null, null));
                return;
            }
            gherkin.saveAll();
            if (errors.isEmpty()) {
                start(only, null);
                return;
            }
            gherkin.compileErrors(errors);
            status.show(new StatusNote(Texts.count(errors.size(), "Fehler", "Fehler") + " beim Übersetzen. "
                    + (errors.size() == 1 ? "Er ist" : "Sie sind") + " im Schritt unterstrichen.", StatusNote.Tone.ERROR,
                    null, null));
        }));
    }

    /** Führt aus, was im Baum gewählt ist. */
    void runSelection() {
        if (project == null || directory == null) {
            status.show(new StatusNote(NO_PROJECT, StatusNote.Tone.WARNING, null, null));
            return;
        }
        if (count(project) == 0) {
            status.show(new StatusNote(project.suites().isEmpty() ? NO_SUITE : NO_CASES, StatusNote.Tone.WARNING,
                    null, null));
            return;
        }
        Node node = selectedNode();
        List<String> only = new ArrayList<>();
        if (node != null && node.testCase() != null) {
            only.add(TestProject.reference(node.suite(), node.testCase()));
            startChecked(only, null);
            return;
        } else if (node != null && node.suite() != null) {
            node.suite().cases().forEach(c -> only.add(TestProject.reference(node.suite(), c)));
        }
        if (node != null && node.suite() != null && only.isEmpty()) {
            status.show(StatusNote.plain("Diese Suite hat keine Testfälle"));
            return;
        }
        if (gherkin.shown()) {
            // die Feature-Datei der Suite (und ihre Schritte) steht vor dem Lauf auf der Platte
            startGherkin(only);
            return;
        }
        if (stepCode.shown() && stepCode.dirty()) {
            stepCode.save();
            // nach dem Speichern in derselben Warteschlange starten: der Lauf liest die Schritt-Datei dort
            io.execute(() -> SwingUtilities.invokeLater(() -> start(only, null)));
            return;
        }
        start(only, null);
    }

    private void start(List<String> only, JUnitExport.Launch junit) {
        Path output = dataDirectory.get().resolve("proving-ground")
                .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        offer.offer(false);
        status.show(StatusNote.plain("Test läuft …"));
        TestProject current = project;
        Path base = directory;
        Website currentSite = currentSite();
        runs.run(current, base, only, this::setup,
                () -> new KeePassTestCredentials(keePass), output, junit, () -> book.login(currentSite, false),
                result -> SwingUtilities.invokeLater(() -> finished(result, output)),
                problem -> SwingUtilities.invokeLater(() -> {
                    finishedRun();
                    status.show(new StatusNote("Test nicht gestartet: " + problem, StatusNote.Tone.ERROR, null,
                            null));
                }));
    }

    /** Browser aus Einstellungen › Browser, sichtbar; Playwrights Zeitgrenzen für die Schritte. */
    private ProvingGroundRuns.Setup setup() {
        BrowserSettings settings = BrowserSettings.shared();
        String channel = settings.channel();
        return new ProvingGroundRuns.Setup(channel, settings.executable(channel), dataDirectory.get(),
                AppTimeouts.shared().get(AppTimeouts.Value.BROWSER_START), Duration.ZERO, false);
    }

    private void finished(ProjectRunResult result, Path output) {
        finishedRun();
        result.cases().forEach(c -> results.put(c.reference(), c));
        long failed = result.cases().stream().filter(c -> !c.passed()).count();
        status.show(new StatusNote(result.passed() ? "Bestanden: " + Texts.count(result.cases().size(), "Testfall", "Testfälle")
                : failed + " von " + result.cases().size() + " Testfällen fehlgeschlagen",
                result.passed() ? StatusNote.Tone.PLAIN : StatusNote.Tone.ERROR, null, null));
        lastRun = result.render() + "\nTraces und Bildschirmfotos: " + output;
        offerCleaning(result.cases().stream().filter(c -> !c.secretChecks().isEmpty()).toList());
        selected();
        tree.repaint();
    }

    /** Text des Knopfs in der Meldung zu gespeicherten Prüfungen mit Passwort. */
    static final String CLEAN = "Bereinigen";

    /**
     * Gespeicherte Prüfungen des Seitenzustands, die ein Passwort enthalten (aufgenommen vor #1836): die Meldung nennt
     * die Schritte, nie den Wert; „Bereinigen“ ersetzt auf Klick. Ohne Klick bleibt die Datei, wie sie ist.
     */
    private void offerCleaning(List<CaseRunResult> affected) {
        if (affected.isEmpty()) {
            return;
        }
        String text = String.join(" · ", affected.stream()
                .map(c -> StoredSecrets.notice(c.name(), c.secretChecks())).toList());
        status.show(new StatusNote(text, StatusNote.Tone.WARNING, CLEAN, () -> clean(affected)));
    }

    /**
     * Bereinigt die Prüfungen wie der Recorder heute (Passwörter aus dem Tresor, nur im Speicher). Bleibt danach etwas,
     * fragt es je Testfall nach dem Entfernen der Prüfung und nennt die Schritte; ohne Ja ändert sich die Datei nicht.
     */
    private void clean(List<CaseRunResult> affected) {
        Path base = directory;
        TestProject current = project;
        if (base == null || current == null) {
            return;
        }
        io.execute(() -> {
            List<String> done = new ArrayList<>();
            for (CaseRunResult result : affected) {
                TestCaseEntry entry = entryOf(current, result.reference());
                if (entry == null) {
                    continue;
                }
                try {
                    Path file = ProjectFile.caseFile(base, entry);
                    TestCase saved = TestCaseFile.read(file);
                    List<TestUser> users = current.users();
                    // passwords typed before it count too (a login precondition); a check the run named and the
                    // cleaning left alone is never reported clean
                    java.util.Set<String> fields = StoredSecrets.fields(current, result.reference(), reference -> {
                        TestCaseEntry each = current.testCase(reference);
                        try {
                            return each == null ? null : TestCaseFile.read(ProjectFile.caseFile(base, each));
                        } catch (IOException unreadable) {
                            return null;
                        }
                    });
                    StoredSecrets.Cleaned cleaned = StoredSecrets.clean(saved,
                            StoredSecrets.values(fields, users, new KeePassTestCredentials(keePass)),
                            result.secretChecks());
                    if (cleaned.remaining().isEmpty()) {
                        TestCaseFile.write(cleaned.testCase(), file);
                        done.add(entry.name() + ": bereinigt");
                        continue;
                    }
                    String steps = String.join(", ", cleaned.remaining().stream().map(String::valueOf).toList());
                    boolean remove = askOnEdt(() -> Dialogs.confirm(this, "Prüfung entfernen",
                            (cleaned.remaining().size() == 1 ? "Die Prüfung in Schritt " : "Die Prüfungen in den Schritten ")
                                    + steps + " von „" + entry.name() + "“ " + (cleaned.remaining().size() == 1
                                    ? "lässt" : "lassen") + " sich nicht sicher bereinigen. Entfernen?"));
                    if (remove) {
                        TestCaseFile.write(StoredSecrets.without(cleaned.testCase(), cleaned.remaining()), file);
                        done.add(entry.name() + ": Schritt " + steps + " entfernt");
                    } else {
                        done.add(entry.name() + ": unverändert");
                    }
                } catch (IOException | RuntimeException broken) {
                    done.add(entry.name() + ": " + (broken.getMessage() == null ? broken.toString() : broken.getMessage()));
                }
            }
            SwingUtilities.invokeLater(() -> {
                reopen(base, null, null);
                status.show(StatusNote.plain("Prüfungen mit Passwort – " + String.join(" · ", done)));
            });
        });
    }

    private static TestCaseEntry entryOf(TestProject project, String reference) {
        for (TestSuite suite : project.suites()) {
            for (TestCaseEntry entry : suite.cases()) {
                if (TestProject.reference(suite, entry).equals(reference)) {
                    return entry;
                }
            }
        }
        return null;
    }

    /** Fragt auf dem Swing-Thread und wartet auf die Antwort (aus dem Hintergrund-Thread). */
    private static boolean askOnEdt(java.util.function.BooleanSupplier question) {
        if (SwingUtilities.isEventDispatchThread()) {
            return question.getAsBoolean();
        }
        boolean[] answer = new boolean[1];
        try {
            SwingUtilities.invokeAndWait(() -> answer[0] = question.getAsBoolean());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (java.lang.reflect.InvocationTargetException failed) {
            throw new IllegalStateException(failed.getCause());
        }
        return answer[0];
    }

    private void finishedRun() {
        session = null;
        sessionBar.recording(null);
        run.setEnabled(true);
        record.setEnabled(true);
        stop.setEnabled(false);
        stop.setToolTipText(STOP_TIP);
        pause.setEnabled(false);
        updateOffer();
        updateLoginTest();
    }

    /** Die Benutzer des Projekts als Auswahl in der Spalte „Benutzer“ (leer = der des Testfalls). */
    private void updateUsers() {
        JComboBox<String> users = Comic.combo();
        users.addItem("");
        if (project != null) {
            project.users().forEach(user -> users.addItem(user.name()));
        }
        table.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(users));
    }

    private static Map<String, javax.swing.Icon> viewIcons() {
        Map<String, javax.swing.Icon> icons = new java.util.LinkedHashMap<>();
        icons.put(STEPS, ProvingTabIcons.steps());
        icons.put(HOOKS, ProvingTabIcons.hooks());
        icons.put(PRECONDITIONS, ProvingTabIcons.preconditions());
        icons.put(WEBSITE, ProvingTabIcons.website());
        return icons;
    }

    /** Die Umschalter der Ansichten in der Fußleiste (für Tests). */
    com.aresstack.spaceharvester.app.ui.FootTabs viewTabs() {
        return viewTabs;
    }

    /** Zeigt den Reiter {@code name}; Hilfe und Suche folgen ihm. */
    private void showCard(String name) {
        shownCard = name;
        cards.show(views, name);
        helps.forEach((card, button) -> button.setVisible(card.equals(name)));
        findBar.areaChanged();
    }

    /** Der gezeigte Reiter, in dem die Lupe sucht. */
    private JComponent shownView() {
        JComponent artifact = artifactRow == null ? null : artifactRow.shownArtifact();
        if (artifact != null) {
            return artifact; // ein Artefakt-Reiter vorn: die Lupe sucht in ihm (ADR 0056 §6)
        }
        if (code.shown() && centerSplit != null && centerSplit.getTopComponent() == caseArea) {
            return code.editor();
        }
        if (stepCode.shown() && centerSplit != null && centerSplit.getTopComponent() == stepCode) {
            return stepCode.editor();
        }
        for (java.awt.Component card : views.getComponents()) {
            if (card.isVisible() && card instanceof JComponent view) {
                return view;
            }
        }
        return views;
    }

    /** Worin die Lupe gerade sucht (für Tests). */
    JComponent searchRoot() {
        return shownView();
    }

    /** Der gezeigte Reiter (für Tests). */
    String shownCard() {
        return shownCard;
    }

    /** Die „?“-Hilfe des gezeigten Reiters (für Tests). */
    HelpButton shownHelp() {
        return helps.get(shownCard);
    }

    /** Der Bericht des letzten Laufs unter den Ansichten (für Tests). */
    JTextArea report() {
        return report;
    }

    /** Die Leiste mit der Lupe (für Tests). */
    FindBar findBar() {
        return findBar;
    }

    /** Zeigt zum gewählten Knoten die passenden Ansichten: Projekt, Suite oder Testfall. */
    private void showEditors(Node node) {
        currentViews = null;
        if (project == null || node == null || node.kind() == Kind.GLUE || node.kind() == Kind.STEP) {
            showCard(STEPS);
            viewTabs.bar().setVisible(false);
            return;
        }
        List<String> toggle;
        if (node.kind() == Kind.CASE) {
            toggle = withHooks(CASE_VIEWS, project.suite(node.suite().id()).testCase(node.testCase().id()).scope(),
                    node);
            TestCaseEntry entry = project.suite(node.suite().id()).testCase(node.testCase().id());
            String self = TestProject.reference(node.suite(), entry);
            hooks.show(entry.scope(), true, scope -> editCase(entry.id(), c -> c.withScope(scope)));
            preconditions.show(project, entry.preconditions(), self,
                    list -> editCase(entry.id(), c -> c.withPreconditions(list)));
            fillCaseUser(entry);
        } else if (node.kind() == Kind.SUITE) {
            TestSuite suite = project.suite(node.suite().id());
            toggle = withHooks(SUITE_VIEWS, suite.scope(), node);
            hooks.show(suite.scope(), false, scope -> editSuite(suite.id(), s -> s.withScope(scope)));
            preconditions.show(project, suite.preconditions(), null,
                    list -> editSuite(suite.id(), s -> s.withPreconditions(list)));
        } else {
            toggle = withHooks(PROJECT_VIEWS, project.scope(), node);
            hooks.show(project.scope(), false, scope -> edit(p -> p.withScope(scope)));
            preconditions.show(project, project.preconditions(), null, list -> edit(p -> p.withPreconditions(list)));
            showSite();
        }
        currentViews = toggle;
        String chosen = node.key().equals(hooksWanted) ? HOOKS : chosenViews.getOrDefault(toggle, toggle.get(0));
        if (!toggle.contains(chosen)) {
            chosen = toggle.get(0);
        }
        switchingViews = true;
        try {
            viewTabs.tabs().showOnly(toggle);
            viewTabs.tabs().select(chosen);
        } finally {
            switchingViews = false;
        }
        viewTabs.bar().setVisible(true);
        showCard(chosen);
    }

    /**
     * Die Ansichten eines Knotens; „Hooks“ nur, wenn er welche hat oder „Hooks bearbeiten“ gewählt wurde (Angelo
     * 01.12.2026: die leere Tabelle an der Suite brachte nichts).
     */
    private List<String> withHooks(List<String> all, com.aresstack.spaceharvester.provingground.model.Scope scope,
                                   Node node) {
        if (!scope.isEmpty() || node.key().equals(hooksWanted)) {
            return all;
        }
        return all.stream().filter(view -> !HOOKS.equals(view)).toList();
    }

    /** „Hooks bearbeiten“ im Kontextmenü: zeigt die Hooks des Knotens, auch solange sie leer sind. */
    private void editHooks(Node node) {
        hooksWanted = node.key();
        selected();
    }

    /** Die Auswahl „Testfall läuft als“: Standard des Projekts oder einer der Benutzer. */
    private void fillCaseUser(TestCaseEntry entry) {
        filling = true;
        try {
            caseUser.removeAllItems();
            caseUser.addItem(STANDARD_USER);
            project.users().forEach(user -> caseUser.addItem(user.name()));
            caseUser.setSelectedItem(entry.user() == null ? STANDARD_USER : entry.user());
        } finally {
            filling = false;
        }
    }

    private void caseUserChosen() {
        if (filling || shownSuite == null || selectedNode() == null || selectedNode().testCase() == null) {
            return;
        }
        Object chosen = caseUser.getSelectedItem();
        String user = chosen == null || STANDARD_USER.equals(chosen) ? null : chosen.toString();
        String caseId = selectedNode().testCase().id();
        editCase(caseId, c -> c.withUser(user));
        if (shownEntry != null && shownEntry.id().equals(caseId)) {
            steps.show(shownCase, shownEntry, results.get(TestProject.reference(shownSuite, shownEntry)));
        }
    }

    /** Die Titel der KeePass-Einträge für die Benutzer-Tabelle, still gelesen; ohne Kopplung bleibt nur Eintippen. */
    private void loadVaultEntries() {
        CompletableFuture.supplyAsync(() -> {
            KeePassLink link = keePass.get();
            if (link == null || !link.paired()) {
                return List.<String>of();
            }
            try {
                return link.entriesSilently().stream().map(e -> e.title())
                        .filter(t -> t != null && !t.isBlank()).sorted().toList();
            } catch (Exception unavailable) {
                return List.<String>of();
            }
        }).thenAccept(titles -> SwingUtilities.invokeLater(() -> site.entries(titles)));
    }

    /** Ändert das Projekt und speichert es; der gezeigte Testfall folgt der Änderung. */
    void edit(UnaryOperator<TestProject> change) {
        if (project == null || directory == null) {
            return;
        }
        TestProject changed = change.apply(project);
        project = changed;
        projects.put(directory, changed);
        if (shownSuite != null) {
            shownSuite = changed.suite(shownSuite.id());
            if (shownEntry != null && shownSuite != null) {
                shownEntry = shownSuite.testCase(shownEntry.id());
            }
        }
        Path base = directory;
        List<String> problems = changed.problems();
        save(() -> ProjectFile.write(changed, base), problems.isEmpty() ? "Gespeichert"
                : "Gespeichert – noch offen: " + String.join(" · ", problems));
    }

    private void editSuite(String suiteId, UnaryOperator<TestSuite> change) {
        edit(p -> p.withSuite(change.apply(p.suite(suiteId))));
    }

    private void editCase(String caseId, UnaryOperator<TestCaseEntry> change) {
        Node node = selectedNode();
        if (node == null || node.suite() == null) {
            return;
        }
        String suiteId = node.suite().id();
        editSuite(suiteId, s -> s.withCase(change.apply(s.testCase(caseId))));
    }

    // ---- Kontextmenü, Umbenennen, Löschen (Angelo 01.12.2026: an allen Knoten) ----

    private static Node nodeOf(TreePath path) {
        Object value = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
        return value instanceof Node node ? node : null;
    }

    /** Das Kontextmenü des Knotens (null = freie Fläche): Neu …, Umbenennen, Löschen. */
    JPopupMenu menu(Node node) {
        JPopupMenu menu = new JPopupMenu();
        if (node == null) {
            menu.add(item(NEW_PROJECT, this::askProject));
            return menu;
        }
        switch (node.kind()) {
            case PROJECT -> {
                menu.add(item(NEW_SUITE, this::askSuite));
                menu.add(item(NEW_PROJECT, this::askProject));
            }
            case SUITE, CASE -> {
                menu.add(item(NEW_GHERKIN_CASE, this::askGherkinCase));
                menu.add(item(NEW_JAVA_CASE, this::askJavaCase));
                menu.add(item(OFFER_RECORD, this::startRecording));
                if (node.kind() == Kind.SUITE) {
                    menu.add(item(NEW_STEP_FILE, this::askStepFile));
                }
            }
            case GLUE, STEP -> menu.add(item(NEW_STEP_FILE, this::askStepFile));
        }
        if (node.kind() == Kind.GLUE) {
            return menu;
        }
        menu.addSeparator();
        if (node.kind() != Kind.STEP) {
            menu.add(item(EDIT_HOOKS, () -> editHooks(node)));
        }
        menu.add(item(RENAME, () -> tree.rename(tree.getSelectionPath(), null)));
        menu.add(item(DELETE_NODE, () -> askDelete(node)));
        return menu;
    }

    private static JMenuItem item(String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(event -> action.run());
        return item;
    }

    /** Neuer Name aus dem Baum (F2, Klick auf den gewählten Namen, Kontextmenü). */
    void rename(Node node, String name) {
        if (directory == null || !node.base().equals(directory) || project == null && node.kind() != Kind.PROJECT) {
            return;
        }
        Path base = directory;
        switch (node.kind()) {
            case PROJECT -> {
                edit(p -> p.withName(name));
                refreshTree();
            }
            case SUITE -> {
                TestSuite suite = project.suite(node.suite().id());
                if (suite == null) {
                    return;
                }
                editSuite(suite.id(), each -> each.withName(name));
                if (suite.featureFile() != null) {
                    rewriteFeature(base, suite.featureFile(),
                            text -> com.aresstack.spaceharvester.provingground.gherkin.FeatureText.renameFeature(text,
                                    name));
                }
                refreshTree();
            }
            case CASE -> {
                TestSuite suite = project.suite(node.suite().id());
                TestCaseEntry entry = suite == null ? null : suite.testCase(node.testCase().id());
                if (entry == null) {
                    return;
                }
                if (entry.gherkin() && scenarioTaken(entry.featureFile(), name, entry.id())) {
                    status.show(new StatusNote(scenarioTakenNote(name), StatusNote.Tone.WARNING, null, null));
                    refreshTree();
                    return;
                }
                editSuite(suite.id(), each -> each.withCase(entry.withName(name)));
                if (entry.gherkin()) {
                    String old = entry.name();
                    rewriteFeature(base, entry.featureFile(),
                            text -> com.aresstack.spaceharvester.provingground.gherkin.FeatureText.renameScenario(text,
                                    old, name));
                }
                refreshTree();
            }
            case STEP -> renameStep(node, name);
            default -> {
            }
        }
    }

    /**
     * Ob in der Feature-Datei {@code location} schon ein anderer Testfall so heißt: Testfälle finden ihr Szenario über
     * den Namen, zwei gleiche träfen beide das erste.
     */
    private boolean scenarioTaken(String location, String name, String exceptId) {
        String wanted = name.replace('\n', ' ').strip();
        return project.suites().stream().flatMap(each -> each.cases().stream())
                .anyMatch(other -> other.gherkin() && location.equals(other.featureFile())
                        && !other.id().equals(exceptId) && other.name().replace('\n', ' ').strip().equals(wanted));
    }

    private static String scenarioTakenNote(String name) {
        return "In dieser Suite gibt es schon ein Szenario „" + name.strip() + "“";
    }

    /** Ändert eine Feature-Datei auf der Platte; zeigt der Editor sie, wird erst sein Text gespeichert. */
    private void rewriteFeature(Path base, String location, UnaryOperator<String> change) {
        if (gherkin.shown() && location.equals(gherkin.featureLocation())) {
            gherkin.saveDirty();
        }
        io.execute(() -> {
            try {
                if (Files.exists(base.resolve(location))) {
                    ProjectFile.writeText(base, location, change.apply(ProjectFile.readText(base, location)));
                }
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Feature-Datei nicht gespeichert: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** Eine Schritt-Klasse heißt anders: Datei und Klassenname (samt Konstruktoren) folgen. */
    private void renameStep(Node node, String name) {
        String wanted = javaName(name);
        if (wanted == null) {
            status.show(new StatusNote("Kein gültiger Java-Klassenname: " + name, StatusNote.Tone.ERROR, null, null));
            refreshTree();
            return;
        }
        Path base = directory;
        String old = node.step();
        if (gherkin.shown()) {
            gherkin.saveDirty();
        }
        if (stepCode.shown() && stepCode.dirty()) {
            stepCode.save();
        }
        io.execute(() -> {
            try {
                Path from = ProjectFile.stepFile(base, old);
                if (Files.exists(ProjectFile.stepFile(base, wanted))) {
                    throw new IOException(wanted + ".java gibt es schon");
                }
                String source = Files.readString(from, java.nio.charset.StandardCharsets.UTF_8)
                        .replaceAll("\\bclass\\s+" + old + "\\b", "class " + wanted)
                        .replaceAll("\\b" + old + "\\s*\\(", wanted + "(");
                ProjectFile.writeStep(base, wanted, source);
                Files.delete(from);
                SwingUtilities.invokeLater(() -> {
                    refreshTree();
                    DefaultMutableTreeNode found = findNode(each -> each.kind() == Kind.STEP
                            && each.base().equals(base) && wanted.equals(each.step()));
                    if (found != null) {
                        tree.setSelectionPath(new TreePath(found.getPath()));
                    }
                    status.show(StatusNote.plain("Umbenannt: " + ProjectFile.STEPS_FOLDER + "/" + wanted + ".java"));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> {
                    refreshTree();
                    status.show(new StatusNote("Umbenennen fehlgeschlagen: " + broken.getMessage(),
                            StatusNote.Tone.ERROR, null, null));
                });
            }
        });
    }

    /** {@code name} als Klassenname (erster Buchstabe groß), oder null, wenn es keiner sein kann. */
    static String javaName(String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.endsWith(".java")) {
            trimmed = trimmed.substring(0, trimmed.length() - ".java".length());
        }
        if (trimmed.isEmpty() || !Character.isJavaIdentifierStart(trimmed.charAt(0))
                || !trimmed.chars().allMatch(Character::isJavaIdentifierPart)
                || javax.lang.model.SourceVersion.isKeyword(trimmed)) {
            return null;
        }
        return Character.toUpperCase(trimmed.charAt(0)) + trimmed.substring(1);
    }

    /** Fragt den Namen und legt eine leere Schritt-Klasse in {@code schritte/} an. */
    void askStepFile() {
        if (project == null || directory == null) {
            return;
        }
        String name = Dialogs.askText(this, "Neue Schritt-Datei", "Name der Klasse (z. B. AnmeldungSchritte)", "");
        if (name != null && !name.isBlank()) {
            createStepFile(name);
        }
    }

    /** Eine leere Schritt-Klasse {@code name} (cucumber-java, Paket schritte); danach gewählt. */
    void createStepFile(String name) {
        String simple = javaName(name);
        if (simple == null) {
            status.show(new StatusNote("Kein gültiger Java-Klassenname: " + name, StatusNote.Tone.ERROR, null, null));
            return;
        }
        Path base = directory;
        Node at = selectedNode();
        io.execute(() -> {
            try {
                if (Files.exists(ProjectFile.stepFile(base, simple))) {
                    throw new IOException(simple + ".java gibt es schon");
                }
                ProjectFile.writeStep(base, simple,
                        com.aresstack.spaceharvester.provingground.gherkin.StepWriter.emptyClass(simple));
                SwingUtilities.invokeLater(() -> {
                    refreshTree();
                    DefaultMutableTreeNode found = findNode(each -> each.kind() == Kind.STEP
                            && each.base().equals(base) && simple.equals(each.step())
                            && (at == null || at.suite() == null || each.suite().id().equals(at.suite().id())));
                    if (found != null) {
                        tree.setSelectionPath(new TreePath(found.getPath()));
                    }
                    status.show(StatusNote.plain("Schritt-Datei angelegt: " + ProjectFile.STEPS_FOLDER + "/"
                            + simple + ".java"));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Anlegen fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** Fragt nach und löscht den Knoten samt seinen Dateien. */
    private void askDelete(Node node) {
        String question = switch (node.kind()) {
            case PROJECT -> "Testprojekt „" + node.label() + "“ samt allen Dateien wirklich löschen?";
            case SUITE -> "Suite „" + node.label() + "“ samt Feature-Datei und allen Testfällen wirklich löschen?";
            case CASE -> "Testfall „" + node.label() + "“ wirklich löschen?";
            case STEP -> "Schritt-Datei „" + node.label() + "“ wirklich löschen?";
            default -> null;
        };
        if (question != null && Dialogs.confirm(this, DELETE_NODE.replace(" …", ""), question)) {
            delete(node);
        }
    }

    /** Löscht den Knoten samt seinen Dateien (die Rückfrage ist erfolgt). */
    void delete(Node node) {
        if (directory == null || !node.base().equals(directory)) {
            return;
        }
        Path base = directory;
        if (gherkin.shown()) {
            gherkin.saveDirty();
        }
        switch (node.kind()) {
            case PROJECT -> io.execute(() -> {
                try {
                    deleteTree(base);
                    SwingUtilities.invokeLater(() -> {
                        projects.remove(base);
                        glue.remove(base);
                        open(projects.isEmpty() ? workspace : projects.keySet().iterator().next());
                        status.show(StatusNote.plain("Testprojekt gelöscht: " + node.label()));
                    });
                } catch (IOException broken) {
                    SwingUtilities.invokeLater(() -> status.show(new StatusNote("Löschen fehlgeschlagen: "
                            + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
                }
            });
            case SUITE -> {
                String suiteId = node.suite().id();
                edit(p -> p.withoutSuite(suiteId));
                Path folderOfSuite = base.resolve(suiteId).normalize();
                if (folderOfSuite.startsWith(base.normalize()) && !folderOfSuite.equals(base.normalize())) {
                    io.execute(() -> {
                        try {
                            deleteTree(folderOfSuite);
                        } catch (IOException broken) {
                            SwingUtilities.invokeLater(() -> status.show(new StatusNote("Ordner nicht gelöscht: "
                                    + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
                        }
                    });
                }
                refreshTree();
                selectKey(Node.project(project.name(), base));
            }
            case CASE -> {
                TestSuite suite = project.suite(node.suite().id());
                TestCaseEntry entry = suite == null ? null : suite.testCase(node.testCase().id());
                if (entry == null) {
                    return;
                }
                boolean shared = entry.gherkin() && featureShared(entry);
                editSuite(suite.id(), each -> each.withoutCase(entry.id()));
                if (shared) {
                    rewriteFeature(base, entry.featureFile(),
                            text -> com.aresstack.spaceharvester.provingground.gherkin.FeatureText.removeScenario(text,
                                    entry.name()));
                }
                io.execute(() -> {
                    try {
                        ProjectFile.deleteFile(base, entry.file());
                        if (entry.java()) {
                            ProjectFile.deleteFile(base, entry.javaFile());
                        }
                        if (entry.gherkin() && !shared && !entry.featureFile().equals(suite.featureFile())) {
                            ProjectFile.deleteFile(base, entry.featureFile());
                        }
                    } catch (IOException broken) {
                        SwingUtilities.invokeLater(() -> status.show(new StatusNote("Datei nicht gelöscht: "
                                + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
                    }
                });
                refreshTree();
                select(suite.id(), null);
            }
            case STEP -> {
                if ((ProjectFile.STEPS_FOLDER + "/" + node.step() + ".java").equals(stepCode.shownLocation())) {
                    // nicht mehr speichern: sonst schriebe das Neuaufbauen des Baums die gelöschte Datei wieder
                    stepCode.clear();
                }
                deleteStep(base, node);
            }
            default -> {
            }
        }
    }

    private void deleteStep(Path base, Node node) {
        io.execute(() -> {
            try {
                Files.deleteIfExists(ProjectFile.stepFile(base, node.step()));
                SwingUtilities.invokeLater(() -> {
                    refreshTree();
                    select(node.suite().id(), null);
                    status.show(StatusNote.plain("Schritt-Datei gelöscht: " + node.label()));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Löschen fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** Ob die Feature-Datei des Gherkin-Testfalls auch die der Suite oder eines anderen Testfalls ist. */
    private boolean featureShared(TestCaseEntry entry) {
        for (TestSuite suite : project.suites()) {
            if (entry.featureFile().equals(suite.featureFile())) {
                return true;
            }
            for (TestCaseEntry other : suite.cases()) {
                if (!other.id().equals(entry.id()) && entry.featureFile().equals(other.featureFile())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Löscht einen Ordner samt Inhalt. */
    private static void deleteTree(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (var all = Files.walk(folder)) {
            for (Path each : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }

    /** Die Zeilen des Baums: Ordner für Projekt, Suite und Glue, von Anfang an (auch leer), Seiten sonst. */
    private static final class NodeRenderer extends com.aresstack.spaceharvester.app.ui.controls.NavigationTreeRenderer {
        @Override
        protected javax.swing.Icon icon(Object item, boolean leaf, boolean expanded) {
            if (item instanceof Node node) {
                return node.kind() == Kind.CASE || node.kind() == Kind.STEP
                        ? com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons.PAGE
                        : com.aresstack.spaceharvester.app.ui.controls.NavigationTreeIcons.FOLDER;
            }
            return super.icon(item, leaf, expanded);
        }

        @Override
        protected String iconTip(Object item) {
            if (!(item instanceof Node node)) {
                return super.iconTip(item);
            }
            return switch (node.kind()) {
                case PROJECT -> "Testprojekt";
                case SUITE -> "Suite: Ordner und Feature-Datei " + (node.suite().featureFile() == null ? ""
                        : node.suite().featureFile()) + "; ihre Gherkin-Testfälle sind die Szenarien darin";
                case CASE -> node.testCase().gherkin() ? "Gherkin-Szenario"
                        : node.testCase().java() ? "Java-Test (JUnit)" : "Aufnahme";
                case GLUE -> "Glue: die Java-Schritte, die die Zeilen dieser Feature-Datei umsetzen";
                case STEP -> "Java-Schritt-Datei in " + ProjectFile.STEPS_FOLDER + "/";
            };
        }
    }

    ScopeEditor hooks() {
        return hooks;
    }

    PreconditionsEditor preconditions() {
        return preconditions;
    }

    IconButton loginTest() {
        return loginTest;
    }

    IconButton runButton() {
        return run;
    }

    SessionBar sessionBar() {
        return sessionBar;
    }

    WebsiteEditor site() {
        return site;
    }

    TestProject project() {
        return project;
    }

    // ---- Testsitzung (Auftrag 3) ----

    /**
     * „Testsitzung starten“: die Webseite des Projekts, als die gewählte Rolle (sonst die Standardrolle); der Browser
     * öffnet die Adresse aus KeePass, der Adapter meldet an, dann nimmt der Recorder auf, bis ■ oder das Schließen des
     * Browsers. Das Protokoll liegt im Projekt unter {@code sitzungen/}.
     */
    void startSession() {
        Website current = currentSite();
        TestUser role = loginRole(current);
        if (project == null || directory == null || current == null || role == null) {
            return;
        }
        if (runs.busy()) {
            return; // ein Test, eine Aufnahme oder eine Sitzung läuft; deren Knöpfe bleiben, wie sie sind
        }
        TestProject running = project;
        Path base = directory;
        Path log = SessionCutPanel.newLog(base.resolve(SessionCutPanel.FOLDER), LocalDateTime.now());
        SessionSettings settings = SessionSettings.shared();
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        offer.offer(false);
        status.show(StatusNote.plain("Testsitzung startet: Anmeldung als Rolle " + role.name() + " …"));
        io.execute(() -> {
            java.util.Set<String> fields = secretFields(running, base);
            SwingUtilities.invokeLater(() -> session = runs.session(running, current.name(), role, log, this::setup,
                    () -> new KeePassTestCredentials(keePass), () -> book.login(current, true), fields,
                    settings.otpWindows(), settings.warnAt(), null,
                    size -> SwingUtilities.invokeLater(() -> status.show(new StatusNote("Das Sitzungsprotokoll ist "
                            + Texts.bytes(size) + " groß. Die Aufnahme läuft weiter.", StatusNote.Tone.WARNING, null,
                            null))),
                    notice -> SwingUtilities.invokeLater(() -> status.show(new StatusNote(notice,
                            StatusNote.Tone.WARNING, null, null))),
                    () -> SwingUtilities.invokeLater(this::sessionRecording),
                    () -> SwingUtilities.invokeLater(() -> {
                        sessionBar.stopping();
                        // ■ bleibt bedienbar und sagt, was es jetzt tut (Architekt 29.11.2026, H)
                        if (sessionBar.speechPending()) {
                            stop.setToolTipText(SessionBar.DISCARD_TIP);
                        }
                    }),
                    file -> SwingUtilities.invokeLater(() -> sessionEnded(file)),
                    problem -> SwingUtilities.invokeLater(() -> {
                        finishedRun();
                        status.show(new StatusNote("Testsitzung beendet: " + problem, StatusNote.Tone.ERROR, null,
                                null));
                    })));
        });
    }

    private void sessionRecording() {
        if (session == null) {
            return;
        }
        sessionBar.recording(session);
        title.setText((project == null ? "" : project.name() + " · ") + "Testsitzung");
        status.show(StatusNote.plain(SessionBar.TOOLBAR_HINT));
    }

    private void sessionEnded(Path file) {
        lastSessionLog = file;
        finishedRun();
        selected();
        // der Chat macht daraus den Gherkin-Vorschlag (ADR 0050, Schritt 8); der Abschnitt bleibt über die Schere
        status.show(new StatusNote("Testsitzung beendet. Der Chat kann daraus jetzt Gherkin vorschlagen.",
                StatusNote.Tone.PLAIN, PROPOSAL_ACTION, () -> openProposal(file)));
    }

    // ---- Gherkin-Vorschlag aus einer Sitzung (ADR 0050, Schritt 8) ----

    static final String OTHER_PROJECT = "Dieser Vorschlag gehört zu einem anderen Testprojekt. Öffne es wieder, dann "
            + "kannst du ihn ausführen.";
    /** Text des Knopfs in der Meldung nach der Sitzung. */
    static final String PROPOSAL_ACTION = "Vorschlag öffnen";
    /** Wie groß die Ansicht des Vorschlags ohne gemerkte Größe ist (Anteil am Bildschirm). */
    private static final double PROPOSAL_SHARE = 0.7;
    static final String PROPOSAL_SIZE_KEY = "provingGround.proposal";
    /** Stellt dem Chat eine Frage; false, wenn er gerade antwortet. */
    private java.util.function.Function<String, Boolean> chat = question -> false;
    /** Das offene Projekt für die Werkzeuge des Chats (die laufen nicht auf dem Swing-Thread). */
    private volatile Path chatProject;
    private com.aresstack.spaceharvester.app.chat.ProvingGroundChatTools chatTools;
    private GherkinProposalPanel proposal;
    private javax.swing.JDialog proposalWindow;

    /** Wohin „Mit dem Chat erzeugen“ die Frage stellt (der Chat des Fensters). */
    public void chat(java.util.function.Function<String, Boolean> ask) {
        chat = ask == null ? question -> false : ask;
    }

    /**
     * Die Werkzeuge des Chats für Gherkin aus einer Testsitzung, gebunden an das offene Testprojekt; jede Änderung am
     * Vorschlag zeigt die Ansicht sofort (und öffnet sie).
     */
    public com.aresstack.spaceharvester.app.ui.content.ChatPanel.ExtraTools chatTools() {
        if (chatTools == null) {
            chatTools = new com.aresstack.spaceharvester.app.chat.ProvingGroundChatTools(() -> chatProject,
                    System::currentTimeMillis, log -> SwingUtilities.invokeLater(() -> openProposal(log)));
        }
        return new com.aresstack.spaceharvester.app.ui.content.ChatPanel.ExtraTools(chatTools,
                com.aresstack.spaceharvester.app.chat.ProvingGroundChatTools.RULES);
    }

    /** Öffnet die Ansicht des Vorschlags für {@code log} (null: die letzte Sitzung) oder zeigt ihn in der offenen. */
    void openProposal(Path log) {
        if (project == null || directory == null) {
            return;
        }
        if (proposal != null && proposalWindow != null && proposalWindow.isDisplayable()
                && directory.equals(proposalBase)) {
            if (log != null) {
                proposal.reload(log);
            }
            proposalWindow.toFront();
            return;
        }
        Path base = directory;
        io.execute(() -> {
            List<Path> files;
            try {
                files = SessionCutPanel.logs(base.resolve(SessionCutPanel.FOLDER));
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Sitzungsprotokolle nicht lesbar: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
                return;
            }
            SwingUtilities.invokeLater(() -> showProposal(base, files, log != null ? log : lastSessionLog));
        });
    }

    private Path proposalBase;

    private void showProposal(Path base, List<Path> files, Path chosen) {
        if (!base.equals(directory)) {
            return;
        }
        if (files.isEmpty()) {
            status.show(new StatusNote("Noch kein Sitzungsprotokoll in diesem Projekt. Starte zuerst eine "
                    + "Testsitzung und erzähl dabei, was du tust.", StatusNote.Tone.WARNING, null, null));
            return;
        }
        if (proposalWindow != null) {
            proposalWindow.dispose();
        }
        proposalBase = base;
        proposal = new GherkinProposalPanel(base, files, chosen, io, System::currentTimeMillis,
                new GherkinProposalPanel.Actions() {
                    @Override
                    public boolean ask(String question) {
                        return chat.apply(question);
                    }

                    @Override
                    public void run(Path log, com.aresstack.spaceharvester.provingground.session.GherkinDraft draft) {
                        runProposal(log, draft);
                    }
                });
        proposalWindow = com.aresstack.spaceharvester.app.ui.Dialogs.openView(this, GherkinProposalPanel.TITLE,
                proposal, PROPOSAL_SIZE_KEY, PROPOSAL_SHARE);
    }

    /**
     * ▶ im Vorschlag: führt das Feature mit den Schritten der Sitzung aus wie einen Gherkin-Testfall des Projekts (der
     * Adapter meldet die Rolle der Sitzung an), ohne Feature oder Schritte ins Projekt zu schreiben.
     */
    private void runProposal(Path log, com.aresstack.spaceharvester.provingground.session.GherkinDraft draft) {
        if (project == null || directory == null || runs.busy()) {
            proposal.result(runs.busy() ? "Es läuft schon ein Test." : NO_PROJECT);
            return;
        }
        if (!directory.equals(proposalBase)) {
            // nie die Aufnahme eines Projekts mit Rollen und Anmeldung eines anderen ausführen
            proposal.result(OTHER_PROJECT);
            return;
        }
        TestProject current = project;
        Path base = directory;
        Website currentSite = currentSite();
        Path output = dataDirectory.get().resolve("proving-ground")
                .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        offer.offer(false);
        status.show(StatusNote.plain("Gherkin-Vorschlag läuft …"));
        io.execute(() -> {
            com.aresstack.spaceharvester.provingground.session.DraftProject runnable;
            try {
                var timeline = com.aresstack.spaceharvester.provingground.session.SessionTimeline.of(
                        com.aresstack.spaceharvester.provingground.session.SessionLog.read(log));
                runnable = com.aresstack.spaceharvester.provingground.session.DraftProject.of(current, base,
                        com.aresstack.spaceharvester.provingground.session.SessionLog.name(log), draft, timeline,
                        com.aresstack.spaceharvester.provingground.session.DraftProject.role(timeline),
                        output.resolve("vorschlag"));
            } catch (IOException | RuntimeException broken) {
                SwingUtilities.invokeLater(() -> {
                    finishedRun();
                    proposal.result("Nicht gestartet: " + broken.getMessage());
                });
                return;
            }
            SwingUtilities.invokeLater(() -> runs.run(runnable.project(), runnable.source(),
                    List.of(runnable.reference()), this::setup, () -> new KeePassTestCredentials(keePass), output,
                    null, () -> book.login(currentSite, false),
                    result -> SwingUtilities.invokeLater(() -> {
                        finishedRun();
                        status.show(new StatusNote(result.passed() ? "Gherkin-Vorschlag bestanden"
                                : "Gherkin-Vorschlag fehlgeschlagen", result.passed() ? StatusNote.Tone.PLAIN
                                : StatusNote.Tone.ERROR, null, null));
                        if (proposal != null) {
                            proposal.result(result.render() + "\nTraces und Bildschirmfotos: " + output);
                        }
                    }),
                    problem -> SwingUtilities.invokeLater(() -> {
                        finishedRun();
                        if (proposal != null) {
                            proposal.result("Nicht gestartet: " + problem);
                        }
                    })));
        });
    }

    /**
     * Die Namen geheimer Felder des KeePass-Eintrags, die die aufgenommenen Testfälle des Projekts als Passwort
     * tippen; ihre Werte ersetzt die Sitzung wie das Passwort. Ein unlesbarer Testfall zählt nicht (im Hintergrund).
     */
    private static java.util.Set<String> secretFields(TestProject running, Path base) {
        java.util.Set<String> fields = new java.util.LinkedHashSet<>();
        for (TestSuite suite : running.suites()) {
            for (TestCaseEntry entry : suite.cases()) {
                if (entry.java()) {
                    continue;
                }
                try {
                    fields.addAll(StoredSecrets.fields(TestCaseFile.read(ProjectFile.caseFile(base, entry))));
                } catch (IOException | RuntimeException unreadable) {
                    // ohne diesen Testfall; das Passwort der Rolle ersetzt die Sitzung immer
                }
            }
        }
        return fields;
    }

    /** Wie groß das Fenster „Abschnitt als Testfall übernehmen“ ohne gemerkte Größe ist (Anteil am Bildschirm). */
    private static final double CUT_SHARE = 0.6;
    static final String CUT_SIZE_KEY = "provingGround.cut";

    /** „Abschnitt als Testfall übernehmen“: aus einem Protokoll des Projekts, auch nach der Sitzung. */
    void cutSection() {
        if (project == null || directory == null) {
            return;
        }
        Path folder = directory.resolve(SessionCutPanel.FOLDER);
        // Ordner und Protokoll werden im Hintergrund gelesen, nie auf dem Swing-Thread
        io.execute(() -> {
            List<Path> files;
            try {
                files = SessionCutPanel.logs(folder);
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Sitzungsprotokolle nicht lesbar: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
                return;
            }
            SwingUtilities.invokeLater(() -> cutFrom(files));
        });
    }

    private void cutFrom(List<Path> files) {
        if (project == null || directory == null) {
            return;
        }
        if (files.isEmpty()) {
            status.show(new StatusNote("Noch kein Sitzungsprotokoll in diesem Projekt. Starte zuerst eine "
                    + "Testsitzung.", StatusNote.Tone.WARNING, null, null));
            return;
        }
        SessionCutPanel panel = new SessionCutPanel(files, lastSessionLog, java.time.ZoneId.systemDefault(), io);
        if (Dialogs.formOverlaySized(this, SessionBar.CUT_TIP, panel, SessionCutPanel.ACCEPT, CUT_SIZE_KEY,
                CUT_SHARE, panel::accept)) {
            TestCase cut = panel.testCase();
            if (cut != null) {
                takeOver(cut, panel.role());
            }
        }
    }

    /** Legt {@code cut} als neuen Testfall in der gewählten Suite an (sonst in der ersten), als {@code role}. */
    private void takeOver(TestCase cut, String role) {
        Node node = selectedNode();
        TestSuite suite = node != null && node.suite() != null ? node.suite()
                : project.suites().isEmpty() ? TestSuite.of(TestProject.newId(FIRST_SUITE, List.of()), FIRST_SUITE,
                List.of()) : project.suites().get(0);
        TestCaseEntry entry = newCase(suite, cut.name());
        if (role != null && project.user(role) != null) {
            entry = entry.withUser(role);
        }
        TestSuite base = project.suite(suite.id()) != null ? project.suite(suite.id()) : suite;
        saveCase(entry, cut, project.withSuite(base.withCase(entry)), "Aus der Sitzung übernommen: "
                + Texts.count(cut.size(), "Schritt", "Schritte"), suite.id(), entry.id());
    }

    // ---- Aufnehmen ----

    /** ● : in den gezeigten Testfall (anhängen) oder, bei gewählter Suite, in einen neuen Testfall. */
    void startRecording() {
        Node node = selectedNode();
        if (project == null || directory == null) {
            status.show(new StatusNote(NO_PROJECT, StatusNote.Tone.WARNING, null, null));
            return;
        }
        if (node == null || node.suite() == null) {
            // Projekt gewählt: in die erste Suite, oder in eine neue, wenn es noch keine gibt
            TestSuite suite = project.suites().isEmpty()
                    ? TestSuite.of(TestProject.newId(FIRST_SUITE, List.of()), FIRST_SUITE, List.of())
                    : project.suites().get(0);
            recordNew(suite);
            return;
        }
        if (node.testCase() != null) {
            if (shownCase == null) {
                return;
            }
            if (shownEntry.gherkin()) {
                // in den Schritt der gewählten Zeile (ADR 0050, Schritt 5): ohne Schritt wird er angelegt
                if (!rememberRecordingLine()) {
                    return;
                }
                record(node.suite(), shownEntry, new TestCase(shownCase.name()), null);
                return;
            }
            if (shownEntry.java()) {
                // ins Java an der Schreibmarke (ADR 0050): neue Schritte, deren Code eingefügt wird
                rememberRecordingPlace();
                record(node.suite(), shownEntry, new TestCase(shownCase.name()), null);
                return;
            }
            record(node.suite(), shownEntry, new TestCase(shownCase.name(), shownCase.steps()), null);
        } else {
            recordNew(node.suite());
        }
    }

    /** Ein neuer Testfall in {@code suite} mit eigener Datei {@code <suite>/<id>.jsonl}. */
    static TestCaseEntry newCase(TestSuite suite, String name) {
        String id = TestProject.newId(name, suite.cases().stream().map(TestCaseEntry::id).toList());
        return TestCaseEntry.of(id, name, ProjectFile.defaultCaseFile(suite.id(), id));
    }

    /** Fragt Name und Startadresse des neuen Testfalls und nimmt auf. */
    private void recordNew(TestSuite suite) {
        String name = Dialogs.askText(this, "Neuer Testfall", "Name des Testfalls", "");
        if (name == null || name.isBlank()) {
            return;
        }
        String remembered = AppState.shared().get(START_URL_KEY);
        String url = Dialogs.askOptionalText(this, "Neuer Testfall",
                "Startadresse – leer lassen, um sie im Browser einzugeben",
                remembered == null ? "" : remembered);
        if (url == null) {
            return;
        }
        if (!url.isBlank()) {
            AppState.shared().put(START_URL_KEY, url.strip());
        }
        record(suite, newCase(suite, name.strip()), new TestCase(name.strip()), url);
    }

    /** Was der Recorder in der laufenden Aufnahme nicht übernommen hat (Texte ohne Wert). */
    private final List<String> recordingNotices = new ArrayList<>();

    private void record(TestSuite suite, TestCaseEntry entry, TestCase target, String startUrl) {
        run.setEnabled(false);
        record.setEnabled(false);
        loginTest.setEnabled(false);
        sessionBar.start.setEnabled(false);
        stop.setEnabled(true);
        pause.setEnabled(true);
        title.setText(entry.name() + " · Aufnahme");
        offer.offer(false);
        status.show(StatusNote.plain(RECORDING));
        recordingNotices.clear();
        recording = runs.record(target, startUrl, this::setup,
                live -> SwingUtilities.invokeLater(() -> steps.show(new TestCase(target.name(), live), entry, null)),
                notice -> SwingUtilities.invokeLater(() -> {
                    recordingNotices.add(notice);
                    status.show(new StatusNote(notice, StatusNote.Tone.WARNING, null, null));
                }),
                recorded -> SwingUtilities.invokeLater(() -> recorded(suite, entry, recorded)),
                problem -> SwingUtilities.invokeLater(() -> {
                    recording = null;
                    finishedRun();
                    status.show(new StatusNote("Aufnahme nicht gestartet: " + problem, StatusNote.Tone.ERROR,
                            null, null));
                }));
    }

    private void togglePause() {
        if (recording == null) {
            return;
        }
        if (recording.paused()) {
            recording.resume();
            status.show(StatusNote.plain("Aufnahme läuft"));
        } else {
            recording.pause();
            status.show(StatusNote.plain(RECORDING_PAUSED));
        }
    }

    /** Speichert die Aufnahme (Aktionen und, bei einem neuen Testfall, den Eintrag im Projekt). */
    private void recorded(TestSuite suite, TestCaseEntry entry, TestCase recorded) {
        recording = null;
        finishedRun();
        if (entry.gherkin()) {
            insertRecordedStep(entry, recorded);
            return;
        }
        if (entry.java()) {
            insertRecorded(entry, recorded);
            return;
        }
        TestCase snapshot = new TestCase(recorded.name(), recorded.steps());
        TestSuite base = project.suite(suite.id()) != null ? project.suite(suite.id()) : suite;
        TestProject changed = project.withSuite(base.withCase(entry));
        // was der Recorder wegen eines Passworts nicht übernommen hat, bleibt nach dem Speichern sichtbar
        String notices = recordingNotices.isEmpty() ? "" : " – " + String.join(" ", new java.util.LinkedHashSet<>(
                recordingNotices));
        saveCase(entry, snapshot, changed, "Aufnahme gespeichert: " + snapshot.size() + " Schritte" + notices,
                suite.id(), entry.id(), recordingNotices.isEmpty() ? StatusNote.Tone.PLAIN : StatusNote.Tone.WARNING);
    }

    /** Die Spalte {@code column} so breit wie Kopf und längster Inhalt. */
    private void fitColumn(int column) {
        javax.swing.table.TableColumn shown = table.getColumnModel().getColumn(column);
        javax.swing.table.TableCellRenderer head = shown.getHeaderRenderer() != null ? shown.getHeaderRenderer()
                : table.getTableHeader().getDefaultRenderer();
        int width = head.getTableCellRendererComponent(table, shown.getHeaderValue(), false, false, -1, column)
                .getPreferredSize().width;
        for (int row = 0; row < table.getRowCount(); row++) {
            width = Math.max(width, table.prepareRenderer(table.getCellRenderer(row, column), row, column)
                    .getPreferredSize().width);
        }
        width += table.getIntercellSpacing().width + 8;
        shown.setMinWidth(width);
        shown.setMaxWidth(width);
        shown.setPreferredWidth(width);
    }

    /** Merkt die Schreibmarke: dort fügt die Aufnahme in einen Java-Testfall ihren Code ein. */
    void rememberRecordingPlace() {
        recordAt = code.caret();
    }

    /** Die Tabelle der Schritte (für Tests). */
    JTable stepsTable() {
        return table;
    }

    /** Fügt den Code der aufgenommenen Schritte in den Java-Testfall ein, an der Schreibmarke beim Start. */
    void insertRecorded(TestCaseEntry entry, TestCase recorded) {
        TestCaseEntry shown = javaCase.get();
        int at = recordAt;
        recordAt = -1;
        title.setText(entry.name());
        steps.show(shownCase, shownEntry, null);
        if (shown == null || !shown.id().equals(entry.id()) || !code.shown()) {
            status.show(new StatusNote("Aufnahme nicht eingefügt: der Java-Testfall ist nicht mehr gezeigt",
                    StatusNote.Tone.WARNING, null, null));
            return;
        }
        if (recorded.size() == 0) {
            status.show(StatusNote.plain("Nichts aufgenommen"));
            return;
        }
        String snippet = JUnitExport.snippet(recorded.steps(), code.text());
        code.insert(at < 0 ? code.caret() : at, snippet);
        code.save();
        List<String> lost = snippet.lines().map(String::strip).filter(line -> line.startsWith(JUnitExport.NOT_EXPORTED))
                .map(line -> line.substring(JUnitExport.NOT_EXPORTED.length())).toList();
        status.show(new StatusNote("Aufnahme eingefügt: " + Texts.count(recorded.size(), "Schritt", "Schritte")
                + notTakenText(lost), tone(lost), null, null));
    }

    /** Merkt die Zeile des Gherkin-Testfalls, in deren Schritt aufgenommen wird; false mit Hinweis, wenn keine passt. */
    boolean rememberRecordingLine() {
        var line = gherkin.chosenLine();
        if (line == null || gherkin.builtIn(line)) {
            status.show(new StatusNote(line == null ? RECORD_NEEDS_LINE : RECORD_BUILT_IN, StatusNote.Tone.WARNING,
                    null, null));
            return false;
        }
        recordLine = line;
        return true;
    }

    GherkinCode gherkin() {
        return gherkin;
    }

    /** Schreibt den Code der aufgenommenen Schritte in den Schritt der Zeile, die beim Start gewählt war. */
    void insertRecordedStep(TestCaseEntry entry, TestCase recorded) {
        var line = recordLine;
        recordLine = null;
        title.setText(entry.name());
        steps.show(shownCase, shownEntry, null);
        if (line == null || !gherkin.shown() || !java.util.Objects.equals(gherkin.featureLocation(), entry.featureFile())) {
            status.show(new StatusNote("Aufnahme nicht eingefügt: der Gherkin-Testfall ist nicht mehr gezeigt",
                    StatusNote.Tone.WARNING, null, null));
            return;
        }
        if (recorded.size() == 0) {
            status.show(StatusNote.plain("Nichts aufgenommen"));
            return;
        }
        String snippet = JUnitExport.snippet(recorded.steps(),
                com.aresstack.spaceharvester.provingground.gherkin.StepWriter.PREAMBLE);
        if (!gherkin.takeRecorded(line, snippet)) {
            status.show(new StatusNote("Aufnahme nicht eingefügt: die Zeile „" + line.text()
                    + "“ steht nicht mehr im Testfall", StatusNote.Tone.WARNING, null, null));
            return;
        }
        List<String> lost = snippet.lines().map(String::strip).filter(each -> each.startsWith(JUnitExport.NOT_EXPORTED))
                .map(each -> each.substring(JUnitExport.NOT_EXPORTED.length())).toList();
        status.show(new StatusNote(Texts.count(recorded.size(), "Aktion", "Aktionen") + " in den Schritt aufgenommen."
                + notTakenText(lost), tone(lost), null, null));
    }

    // ---- Bearbeiten ----

    /** Rolle, Benutzer oder Beschreibung eines Schritts geändert (Tabelle). */
    private void bindingEdited(String stepId, StepBinding binding) {
        if (shownEntry == null || shownSuite == null) {
            return;
        }
        TestCaseEntry entry = shownEntry.withBinding(stepId, binding);
        shownEntry = entry;
        TestProject changed = project.withSuite(project.suite(shownSuite.id()).withCase(entry));
        project = changed;
        steps.show(shownCase, entry, null);
        Path base = directory;
        save(() -> ProjectFile.write(changed, base), "Gespeichert");
    }

    void moveSelected(int delta) {
        int row = table.getSelectedRow();
        if (shownCase == null || row < 0 || row + delta < 0 || row + delta >= shownCase.size()) {
            return;
        }
        shownCase.move(row, row + delta);
        steps.show(shownCase, shownEntry, null);
        table.setRowSelectionInterval(row + delta, row + delta);
        writeShownCase(project);
    }

    private void askScreenshotCheck() {
        if (shownCase == null || shownCase.size() == 0) {
            status.show(new StatusNote(SCREENSHOT_NO_STEP, StatusNote.Tone.WARNING, null, null));
            return;
        }
        int row = table.getSelectedRow() >= 0 ? table.getSelectedRow() : shownCase.size() - 1;
        String name = Dialogs.askText(this, "Bildvergleich", "Name des Referenzbilds",
                shownCase.name() + "-" + (row + 2));
        if (name != null) {
            insertScreenshotCheck(row, name);
        }
    }

    /**
     * Fügt nach Schritt {@code row} einen Bildvergleich der ganzen Seite dieses Schritts ein; der erste Lauf legt das
     * Referenzbild an, jeder weitere vergleicht.
     */
    void insertScreenshotCheck(int row, String name) {
        if (shownCase == null || row < 0 || row >= shownCase.size() || name == null || name.isBlank()) {
            return;
        }
        shownCase.insert(row + 1, TestStep.assertScreenshot(shownCase.step(row).pageGuid(), null, name.strip()));
        steps.show(shownCase, shownEntry, null);
        table.setRowSelectionInterval(row + 1, row + 1);
        writeShownCase(project);
    }

    private void askExport() {
        if (shownCase == null) {
            status.show(new StatusNote(EXPORT_NO_CASE, StatusNote.Tone.WARNING, null, null));
            return;
        }
        JUnitExport.Result result = exportShownCase();
        JFileChooser chooser = new JFileChooser(directory == null ? null : directory.toFile());
        chooser.setSelectedFile(new java.io.File(chooser.getCurrentDirectory(), result.className() + ".java"));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            writeExport(result, chooser.getSelectedFile().toPath());
        }
    }

    /**
     * Der gezeigte Testfall als JUnit-Test, mit dem Browser aus Einstellungen › Browser; Schritte anderer Benutzer
     * laufen darin in deren eigenem Browser-Kontext.
     */
    JUnitExport.Result exportShownCase() {
        List<String> users = new ArrayList<>();
        for (int i = 0; i < shownCase.size(); i++) {
            users.add(project == null || shownEntry == null ? null : project.userName(shownEntry, shownCase.step(i)));
        }
        return JUnitExport.export(new TestCase(shownCase.name(), shownCase.steps()), users, junitLaunch());
    }

    private JUnitExport.Launch junitLaunch() {
        ProvingGroundRuns.Setup current = setup();
        BrowserChannel channel = BrowserChannel.of(current.channel());
        return new JUnitExport.Launch(channel.firefoxFamily(), channel.launchChannel(),
                BrowserExecutables.effective(channel.id(), current.executable()));
    }

    /**
     * Führt den gezeigten Testfall als seinen exportierten JUnit-Test aus; Benutzer, Passwörter und Einmalcodes
     * übergibt Space Harvester aus KeePass, der Test liest KeePass nie selbst.
     */
    void runShownCaseAsJUnit() {
        if (shownCase == null || shownSuite == null || shownEntry == null) {
            status.show(new StatusNote(EXPORT_NO_CASE, StatusNote.Tone.WARNING, null, null));
            return;
        }
        startChecked(List.of(TestProject.reference(shownSuite, shownEntry)), junitLaunch());
    }

    /** Fragt den Zielordner und speichert die Gherkin-Testfälle des Projekts als Cucumber-Paket (ADR 0050, 6). */
    private void askCucumberExport() {
        if (project == null || directory == null) {
            status.show(new StatusNote(NO_PROJECT, StatusNote.Tone.WARNING, null, null));
            return;
        }
        JFileChooser chooser = new JFileChooser(directory.toFile());
        chooser.setDialogTitle("Ordner für das Cucumber-Paket");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            writeCucumberExport(chooser.getSelectedFile().toPath());
        }
    }

    /** Speichert die Gherkin-Testfälle des Projekts als Cucumber-Paket nach {@code target}. */
    void writeCucumberExport(Path target) {
        if (gherkin.shown()) {
            gherkin.saveAll(); // speichert über dieselbe Warteschlange (io), vor dem Lesen des Exports
        }
        TestProject current = project;
        Path base = directory;
        JUnitExport.Launch launch = junitLaunch();
        boolean adapter = hasLoginAdapter();
        CompletableFuture.supplyAsync(() -> {
            try {
                var exported = com.aresstack.spaceharvester.provingground.gherkin.CucumberExport.export(current, base,
                        launch);
                exported.write(target);
                return exported.notExported();
            } catch (IOException broken) {
                throw new IllegalStateException(broken.getMessage(), broken);
            }
        }, io).whenComplete((notExported, failure) -> SwingUtilities.invokeLater(() -> {
            if (failure != null) {
                status.show(new StatusNote("Export fehlgeschlagen: " + cause(failure), StatusNote.Tone.ERROR, null,
                        null));
                return;
            }
            List<String> lost = new ArrayList<>(notExported);
            if (adapter) {
                lost.add(LOGIN_NOT_TAKEN);
            }
            status.show(new StatusNote(exported("Cucumber-Paket gespeichert: " + target.getFileName(), lost),
                    lost.isEmpty() ? StatusNote.Tone.PLAIN : StatusNote.Tone.WARNING, null, null));
        }));
    }

    /** Die Meldung nach einem Export: {@code done} und, falls etwas fehlt, was nicht übernommen wurde. */
    static String exported(String done, List<String> lost) {
        return lost.isEmpty() ? done : done + ". " + NOT_TAKEN_EXPORT + String.join(" · ", lost);
    }

    void writeExport(JUnitExport.Result result, Path target) {
        List<String> lost = new ArrayList<>(result.notExported());
        if (hasLoginAdapter()) {
            lost.add(LOGIN_NOT_TAKEN);
        }
        String done = exported("Exportiert: " + target.getFileName(), lost);
        save(() -> Files.writeString(target, result.source(), java.nio.charset.StandardCharsets.UTF_8), done);
    }

    void deleteStep(int row) {
        if (shownCase == null || row < 0 || row >= shownCase.size()) {
            return;
        }
        shownCase.remove(row);
        shownEntry = shownEntry.prunedTo(shownCase);
        TestProject changed = project.withSuite(project.suite(shownSuite.id()).withCase(shownEntry));
        project = changed;
        steps.show(shownCase, shownEntry, null);
        writeShownCase(changed);
    }

    private void writeShownCase(TestProject changed) {
        TestCase snapshot = new TestCase(shownCase.name(), shownCase.steps());
        TestCaseEntry entry = shownEntry;
        Path base = directory;
        save(() -> {
            TestCaseFile.write(snapshot, ProjectFile.caseFile(base, entry));
            ProjectFile.write(changed, base);
        }, "Gespeichert");
    }

    /**
     * Neue Suite im Projekt: von Anfang an ein Ordner mit ihrer Feature-Datei (Angelo 01.12.2026: eine Suite ist ein
     * Ordner, nicht erst mit dem ersten Testfall; die Suite ist das Feature).
     */
    void createSuite(String name) {
        if (project == null) {
            return;
        }
        String id = TestProject.newId(name, project.suites().stream().map(TestSuite::id).toList());
        Path base = directory;
        String location = ProjectFile.defaultSuiteFeature(base, id, featureFiles(project));
        TestProject changed = project.withSuite(TestSuite.of(id, name, List.of()).withFeatureFile(location));
        io.execute(() -> {
            try {
                ProjectFile.writeText(base, location,
                        com.aresstack.spaceharvester.provingground.gherkin.FeatureTemplate.feature(name));
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> reopen(base, id, null));
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    private void saveCase(TestCaseEntry entry, TestCase snapshot, TestProject changed, String done, String suiteId,
                          String caseId) {
        saveCase(entry, snapshot, changed, done, suiteId, caseId, StatusNote.Tone.PLAIN);
    }

    private void saveCase(TestCaseEntry entry, TestCase snapshot, TestProject changed, String done, String suiteId,
                          String caseId, StatusNote.Tone tone) {
        Path base = directory;
        io.execute(() -> {
            try {
                TestCaseFile.write(snapshot, ProjectFile.caseFile(base, entry));
                ProjectFile.write(changed, base);
                SwingUtilities.invokeLater(() -> {
                    reopen(base, suiteId, caseId);
                    status.show(new StatusNote(done, tone, null, null));
                });
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    private interface Write {
        void run() throws IOException;
    }

    private void save(Write write, String done) {
        save(write, done, StatusNote.Tone.PLAIN);
    }

    private void save(Write write, String done, StatusNote.Tone tone) {
        io.execute(() -> {
            try {
                write.run();
                SwingUtilities.invokeLater(() -> status.show(new StatusNote(done, tone, null, null)));
            } catch (IOException broken) {
                SwingUtilities.invokeLater(() -> status.show(new StatusNote("Speichern fehlgeschlagen: "
                        + broken.getMessage(), StatusNote.Tone.ERROR, null, null)));
            }
        });
    }

    /** Das gezeigte Projekt auch für die Chat-Werkzeuge; ein offener Gherkin-Vorschlag eines anderen schließt sich. */
    private void projectForChat(Path base) {
        chatProject = base;
        if (proposalWindow != null && !base.equals(proposalBase)) {
            proposalWindow.dispose(); // der Vorschlag gehört zum vorigen Projekt
        }
    }

    /** Liest das Projekt neu und wählt danach Suite und Testfall. */
    private void reopen(Path base, String suiteId, String caseId) {
        try {
            TestProject read = effective(ProjectFile.read(base));
            directory = base;
            glue.put(base, glueOf(base, read));
            projectForChat(base);
            show(read, read.name() + ": " + Texts.count(count(read), "Testfall", "Testfälle"), StatusNote.Tone.PLAIN);
            select(suiteId, caseId);
        } catch (IOException broken) {
            status.show(new StatusNote("Testprojekt nicht lesbar: " + broken.getMessage(), StatusNote.Tone.ERROR,
                    null, null));
        }
    }

    /** Wartet, bis alles geschrieben ist (für Tests). */
    void flush() throws Exception {
        io.submit(() -> { }).get();
    }

    private Node selectedNode() {
        TreePath path = tree.getSelectionPath();
        if (path == null) {
            return null;
        }
        Object value = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
        return value instanceof Node node ? node : null;
    }

    /** Die Stand-Anzeige der Perspektive in der Statuszeile (für Tests). */
    JComponent statusLine() {
        return status;
    }

    /** Das Angebot in der Mitte (für Tests). */
    CenterOffer offer() {
        return offer;
    }

    StepsModel steps() {
        return steps;
    }

    private static int count(TestProject read) {
        return read.suites().stream().mapToInt(s -> s.cases().size()).sum();
    }

    private static String cause(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage() == null ? root.toString() : root.getMessage();
    }

    /** Was ein Knoten im Baum ist (Angelo 01.12.2026: wie bei Cucumber Features und Glue getrennt). */
    enum Kind {
        /** Ein Testprojekt (Ordner mit projekt.json). */
        PROJECT,
        /** Eine Suite: Ordner und zugleich ihre Feature-Datei, deren Szenarien ihre Gherkin-Testfälle sind. */
        SUITE,
        /** Ein Testfall: Gherkin-Szenario, Aufnahme oder Java-Test. */
        CASE,
        /** Der Ordner „Glue“ einer Suite: die Java-Schritte, die die Zeilen ihrer Feature-Datei umsetzen. */
        GLUE,
        /** Eine Java-Schritt-Datei in {@code schritte/}. */
        STEP
    }

    /**
     * Ein Knoten im Baum: ein Projekt (Suite und Testfall null), eine Suite, ein Testfall, der Glue-Ordner einer Suite
     * oder eine Schritt-Datei ({@code step} = ihr Klassenname); {@code base} ist der Ordner seines Projekts.
     */
    record Node(String label, Kind kind, Path base, TestSuite suite, TestCaseEntry testCase, String step) {

        static Node project(String label, Path base) {
            return new Node(label, Kind.PROJECT, base, null, null, null);
        }

        static Node suite(Path base, TestSuite suite) {
            return new Node(suite.name(), Kind.SUITE, base, suite, null, null);
        }

        static Node testCase(Path base, TestSuite suite, TestCaseEntry testCase) {
            return new Node(testCase.name(), Kind.CASE, base, suite, testCase, null);
        }

        static Node glue(Path base, TestSuite suite) {
            return new Node(GLUE, Kind.GLUE, base, suite, null, null);
        }

        static Node step(Path base, TestSuite suite, String step) {
            return new Node(step + ".java", Kind.STEP, base, suite, null, step);
        }

        /** Woran der Knoten nach einem Neuaufbau wiedererkannt wird. */
        String key() {
            return kind + "|" + base + "|" + (suite == null ? "" : suite.id()) + "|"
                    + (testCase == null ? "" : testCase.id()) + "|" + (step == null ? "" : step);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * Die Schritte eines Testfalls: Nr., Rolle, Benutzer, Schritt (Beschreibung, sonst Playwrights Aktion), Ergebnis.
     * Rolle, Benutzer und Schritt sind bearbeitbar; eine Änderung geht als neues Fachliches des Schritts hinaus.
     */
    static final class StepsModel extends AbstractTableModel {

        private static final String[] COLUMNS = {"Nr.", "Rolle", "Benutzer", "Schritt", "Ergebnis"};
        private final List<Object[]> rows = new ArrayList<>();
        private TestCase testCase;
        private TestCaseEntry entry;
        private java.util.function.BiConsumer<String, StepBinding> onEdit = (id, binding) -> { };

        void onEdit(java.util.function.BiConsumer<String, StepBinding> listener) {
            onEdit = listener;
        }

        void show(TestCase shown, TestCaseEntry shownEntry, CaseRunResult result) {
            rows.clear();
            testCase = shown;
            entry = shownEntry;
            if (shown != null) {
                List<StepResult> played = result == null || result.steps() == null ? List.of()
                        : result.steps().steps();
                for (int i = 0; i < shown.size(); i++) {
                    TestStep step = shown.step(i);
                    StepBinding binding = shownEntry.binding(step.id());
                    StepRole role = binding.role() != null ? binding.role() : StepRole.of(step);
                    String user = binding.user() != null ? binding.user()
                            : shownEntry.user() != null ? shownEntry.user() : "";
                    String what = !binding.description().isEmpty() ? binding.description()
                            : step.code() != null ? step.code().strip() : step.describe();
                    String outcome = i < played.size() ? outcome(played.get(i)) : "";
                    rows.add(new Object[]{i + 1, label(role), user, what, outcome});
                }
            }
            fireTableDataChanged();
        }

        private boolean readOnly;

        /** Ein Java-Testfall: die Schritte sind nur Anzeige. */
        void readOnly(boolean value) {
            readOnly = value;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return entry != null && !readOnly && column >= 1 && column <= 3;
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            if (entry == null || testCase == null || row >= testCase.size()) {
                return;
            }
            TestStep step = testCase.step(row);
            StepBinding binding = entry.binding(step.id());
            String text = value == null ? "" : value.toString().strip();
            StepBinding changed = switch (column) {
                case 1 -> binding.withRole(role(text));
                case 2 -> binding.withUser(text.isEmpty() || text.equals(entry.user()) ? null : text);
                case 3 -> binding.withDescription(text.equals(step.describe()) ? "" : text);
                default -> binding;
            };
            if (!changed.equals(binding)) {
                onEdit.accept(step.id(), changed);
            }
        }

        private static StepRole role(String text) {
            return switch (text) {
                case "Given" -> StepRole.GIVEN;
                case "When" -> StepRole.WHEN;
                case "Then" -> StepRole.THEN;
                default -> null;
            };
        }

        private static String outcome(StepResult step) {
            return switch (step.status()) {
                case PASSED -> "OK, " + step.durationMillis() + " ms";
                case FAILED -> "Fehler: " + step.error();
                case SKIPPED -> "übersprungen" + (step.error() == null ? "" : ": " + step.error());
                case ABORTED -> "abgebrochen" + (step.error() == null ? "" : ": " + step.error());
            };
        }

        private static String label(StepRole role) {
            return switch (role) {
                case GIVEN -> "Given";
                case WHEN -> "When";
                case THEN -> "Then";
            };
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            return rows.get(row)[column];
        }
    }
}
