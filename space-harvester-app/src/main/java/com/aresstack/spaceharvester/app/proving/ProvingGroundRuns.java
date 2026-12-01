package com.aresstack.spaceharvester.app.proving;

import com.aresstack.spaceharvester.browser.runtime.BrowserChannel;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntime;
import com.aresstack.spaceharvester.browser.runtime.BrowserRuntimeConfig;
import com.aresstack.spaceharvester.browser.runtime.RunningBrowser;
import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestProject;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.recorder.Recorder;
import com.aresstack.spaceharvester.provingground.recorder.RecorderOptions;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.PlaywrightException;
import com.aresstack.spaceharvester.provingground.run.Credentials;
import com.aresstack.spaceharvester.provingground.run.ProjectRunResult;
import com.aresstack.spaceharvester.provingground.player.JUnitExport;
import com.aresstack.spaceharvester.provingground.run.ProjectRunner;
import com.aresstack.spaceharvester.provingground.run.RunOptions;
import com.aresstack.spaceharvester.provingground.model.TestUser;
import com.aresstack.spaceharvester.provingground.session.Placeholders;
import com.aresstack.spaceharvester.provingground.session.SessionEntry;
import com.aresstack.spaceharvester.provingground.session.SessionLog;
import com.aresstack.spaceharvester.provingground.session.TestSession;
import com.aresstack.spaceharvester.provingground.site.PasswordChange;
import com.aresstack.spaceharvester.provingground.site.SiteLogin;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Testläufe und Aufnahmen des Proving Ground: eins nach dem anderen in einem eigenen Thread (Playwright Java will einen Thread je
 * Verbindung), jeder in einem frischen Browser mit Wegwerfprofil über die Browser-Laufzeit, mit dem Browser aus
 * Einstellungen › Browser (Vorgabe: der installierte Firefox). Abbrechen trennt den Browser
 * ({@link RunningBrowser#abandon()}, gedacht für einen anderen Thread); der Lauf endet dann mit Fehlern an den offenen
 * Schritten.
 */
public final class ProvingGroundRuns implements AutoCloseable {

    /** Wie ein Lauf gestartet wird: Browser und Einstellungen, ausgewertet erst beim Start. */
    public record Setup(String channel, String executable, Path dataDirectory, Duration browserStart,
                        Duration actionTimeout, boolean headless) {
    }

    private final ExecutorService thread = Executors.newSingleThreadExecutor(runnable -> {
        Thread worker = new Thread(runnable, "proving-ground-run");
        worker.setDaemon(true);
        return worker;
    });
    private final AtomicReference<RunningBrowser> running = new AtomicReference<>();
    /** Playwright of the exported JUnit test that runs now: Abbrechen schließt es. */
    private final AtomicReference<AutoCloseable> junitRunning = new AtomicReference<>();
    private volatile boolean busy;

    public boolean busy() {
        return busy;
    }

    /**
     * Startet einen Lauf von {@code project} (Dateien in {@code directory}); {@code only} leer = alles. Ergebnis oder
     * Fehler kommen im Lauf-Thread.
     */
    public void run(TestProject project, Path directory, List<String> only, Supplier<Setup> setup,
                    Supplier<Credentials> credentials, Path outputDirectory, Consumer<ProjectRunResult> done,
                    Consumer<String> failed) {
        run(project, directory, only, setup, credentials, outputDirectory, null, done, failed);
    }

    /**
     * Wie {@link #run(TestProject, Path, List, Supplier, Supplier, Path, Consumer, Consumer)}; mit {@code junit} läuft
     * jeder Testfall als sein exportierter JUnit-Test (startet seinen Browser selbst), Benutzer, Passwörter und
     * Einmalcodes übergibt Space Harvester aus {@code credentials} (KeePass).
     */
    public void run(TestProject project, Path directory, List<String> only, Supplier<Setup> setup,
                    Supplier<Credentials> credentials, Path outputDirectory, JUnitExport.Launch junit,
                    Consumer<ProjectRunResult> done, Consumer<String> failed) {
        run(project, directory, only, setup, credentials, outputDirectory, junit, () -> null, done, failed);
    }

    /**
     * Wie oben; {@code login} sagt im Lauf-Thread, wie die Schritte an der Webseite des Projekts anmelden (null = nie,
     * ADR 0050 Abschnitt 6). Scheitert das (eigenes Java nicht übersetzbar …), startet der Lauf nicht.
     */
    public void run(TestProject project, Path directory, List<String> only, Supplier<Setup> setup,
                    Supplier<Credentials> credentials, Path outputDirectory, JUnitExport.Launch junit,
                    java.util.concurrent.Callable<SiteLogin> login, Consumer<ProjectRunResult> done,
                    Consumer<String> failed) {
        run(project, ProjectRunner.files(directory), only, setup, credentials, outputDirectory, junit, login, done,
                failed);
    }

    /**
     * Wie oben, die Testfälle aus {@code source} statt aus den Dateien des Projekts: so läuft ein Gherkin-Vorschlag
     * einer Sitzung, ohne Feature oder Schritte ins Projekt zu schreiben (ADR 0050, Schritt 8).
     */
    public void run(TestProject project, ProjectRunner.CaseSource source, List<String> only, Supplier<Setup> setup,
                    Supplier<Credentials> credentials, Path outputDirectory, JUnitExport.Launch junit,
                    java.util.concurrent.Callable<SiteLogin> login, Consumer<ProjectRunResult> done,
                    Consumer<String> failed) {
        if (busy) {
            failed.accept("Es läuft schon ein Test");
            return;
        }
        busy = true;
        thread.execute(() -> {
            try {
                Setup current = setup.get();
                SiteLogin siteLogin = login.call();
                if (junit != null) {
                    try {
                        done.accept(new ProjectRunner().run(project, source, user -> {
                            throw new IllegalStateException("Der JUnit-Test startet seinen Browser selbst");
                        }, credentials.get(), RunOptions.defaults().withOnly(only)
                                .withActionTimeout(current.actionTimeout()).withOutputDirectory(outputDirectory)
                                .withJunit(junit, junitRunning::set)));
                    } finally {
                        junitRunning.set(null);
                    }
                    return;
                }
                BrowserRuntime runtime = new BrowserRuntime(BrowserRuntimeConfig.of(BrowserChannel.of(current.channel()),
                        current.executable(), current.dataDirectory(), current.browserStart()));
                // ein Fenster: das Startfenster von Firefox schließt, sobald das Fenster des Tests offen ist
                try (RunningBrowser browser = runtime.forTestRun(current.headless(), false)) {
                    running.set(browser);
                    ProjectRunResult result = new ProjectRunner().run(project, source,
                            user -> browser.newTestContext(), credentials.get(),
                            RunOptions.defaults().withOnly(only).withActionTimeout(current.actionTimeout())
                                    .withOutputDirectory(outputDirectory).withLogin(siteLogin));
                    done.accept(result);
                } finally {
                    running.set(null);
                }
            } catch (Exception | LinkageError broken) {
                failed.accept(broken.getMessage() == null ? broken.toString() : broken.getMessage());
            } finally {
                busy = false;
            }
        });
    }

    /** Eine laufende Aufnahme: Pause und Ende kommen aus der Oberfläche, die Arbeit geschieht im Lauf-Thread. */
    public static final class Recording {
        private volatile boolean stopRequested;
        private volatile Recorder recorder;
        private volatile boolean paused;

        /** Nimmt bis {@link #resume()} nichts auf. */
        public void pause() {
            paused = true;
            Recorder current = recorder;
            if (current != null) {
                current.pause();
            }
        }

        public void resume() {
            paused = false;
            Recorder current = recorder;
            if (current != null) {
                current.resume();
            }
        }

        public boolean paused() {
            return paused;
        }

        /** Beendet die Aufnahme; der Browser schließt, die Schritte bleiben. */
        public void stop() {
            stopRequested = true;
        }
    }

    /**
     * Startet eine Aufnahme mit dem originalen Playwright-Recorder in einem sichtbaren Browser; die Schritte kommen an
     * {@code target} hinzu. {@code steps} erhält nach jeder Änderung den ganzen Stand, {@code done} das Ergebnis, wenn
     * die Aufnahme endet ({@link Recording#stop()} oder der Benutzer schließt das Browserfenster); beides im
     * Lauf-Thread.
     */
    public Recording record(TestCase target, Supplier<Setup> setup, Consumer<List<TestStep>> steps,
                            Consumer<TestCase> done, Consumer<String> failed) {
        return record(target, null, setup, steps, done, failed);
    }

    /**
     * Wie oben; mit {@code startUrl} öffnet der Browser gleich diese Adresse (Playwright nimmt sie als Schritt
     * „navigate“ auf), sonst eine leere Seite, in der man die Adresse selbst eingibt.
     */
    public Recording record(TestCase target, String startUrl, Supplier<Setup> setup, Consumer<List<TestStep>> steps,
                            Consumer<TestCase> done, Consumer<String> failed) {
        return record(target, startUrl, setup, steps, notice -> { }, done, failed);
    }

    /**
     * Wie oben; {@code notices} erhält im Lauf-Thread, was der Recorder nicht übernommen hat, weil ein Passwort darin
     * geblieben wäre (der Text nennt den Wert nie).
     */
    public Recording record(TestCase target, String startUrl, Supplier<Setup> setup, Consumer<List<TestStep>> steps,
                            Consumer<String> notices, Consumer<TestCase> done, Consumer<String> failed) {
        Recording recording = new Recording();
        if (busy) {
            failed.accept("Es läuft schon ein Test oder eine Aufnahme");
            return recording;
        }
        busy = true;
        thread.execute(() -> {
            try {
                Setup current = setup.get();
                BrowserRuntime runtime = new BrowserRuntime(BrowserRuntimeConfig.of(BrowserChannel.of(current.channel()),
                        current.executable(), current.dataDirectory(), current.browserStart()));
                try (RunningBrowser browser = runtime.forTestRun(false, false)) {
                    running.set(browser);
                    BrowserContext context = browser.newTestContext();
                    try (Recorder recorder = Recorder.start(context, target, RecorderOptions.defaults())) {
                        recording.recorder = recorder;
                        if (recording.paused) {
                            recorder.pause();
                        }
                        recorder.onStep(step -> steps.accept(List.copyOf(target.steps())));
                        recorder.onNotice(notices);
                        com.microsoft.playwright.Page page = context.newPage();
                        if (startUrl != null && !startUrl.isBlank()) {
                            try {
                                page.navigate(startUrl.strip());
                            } catch (PlaywrightException unreachable) {
                                // Adresse falsch oder langsam: die Aufnahme läuft weiter, die Adresse lässt sich im
                                // Browser korrigieren, Stopp speichert, was bis dahin aufgenommen ist
                            }
                        }
                        try {
                            recorder.pump(() -> recording.stopRequested || context.pages().isEmpty());
                        } catch (PlaywrightException browserClosed) {
                            // der Benutzer hat den Browser geschlossen: die Schritte bis dahin bleiben
                        }
                    }
                    done.accept(target);
                } finally {
                    running.set(null);
                }
            } catch (Exception | LinkageError broken) {
                failed.accept(broken.getMessage() == null ? broken.toString() : broken.getMessage());
            } finally {
                busy = false;
            }
        });
        return recording;
    }

    /**
     * Eine laufende Testsitzung (Auftrag 3): Rückmeldungen und Bemerkungen kommen aus der Oberfläche und gehen in einem
     * eigenen Thread ins Protokoll (nie auf dem EDT), mit der Uhr der Sitzung; das Ende kommt ebenfalls von dort.
     */
    public static class Session {
        private volatile boolean stopRequested;
        private volatile TestSession session;
        private final Object speech = new Object();
        private int hearing;
        private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
            Thread worker = new Thread(runnable, "proving-ground-session");
            worker.setDaemon(true);
            return worker;
        });

        /** Ob die Aufnahme schon läuft (angemeldet); vorher gehen Rückmeldungen verloren. */
        public boolean recording() {
            return session != null;
        }

        /** „bestanden“ jetzt; false, wenn die Sitzung schon endet und nichts mehr annimmt. */
        public boolean passed() {
            return later(session -> session.feedback(true, null));
        }

        /** „nicht bestanden“, geklickt um {@code at} (Uhr der Sitzung), mit dem, was der Tester erwartet hätte. */
        public boolean failed(long at, String expected) {
            return later(session -> session.feedback(at, false, expected));
        }

        /** Eine Bemerkung, begonnen um {@code at} (Klick auf den Knopf, Uhr der Sitzung), danach getippt. */
        public boolean remark(long at, String text) {
            return later(session -> session.remark(at, text));
        }

        /**
         * Das Mikrofon läuft oder seine Erkennung ist noch nicht fertig: Die Sitzung endet erst, wenn {@link #heard()}
         * gekommen ist, damit nichts Gesprochenes verloren geht. Ohne Zeitgrenze.
         */
        public void hearing() {
            synchronized (speech) {
                hearing++;
            }
        }

        /** Die Erkennung nach {@link #hearing()} ist fertig (geschrieben oder gescheitert). */
        public void heard() {
            synchronized (speech) {
                hearing = Math.max(0, hearing - 1);
                speech.notifyAll();
            }
        }

        /** Wartet im Lauf-Thread, bis alles Gesprochene erkannt ist. */
        private void awaitSpeech() throws InterruptedException {
            synchronized (speech) {
                while (hearing > 0) {
                    speech.wait();
                }
            }
        }

        /** Eine gesprochene Bemerkung, Anfang und Ende schon auf der Uhr der Sitzung. */
        public boolean spoken(long start, long end, String text) {
            return later(session -> session.spoken(start, end, text));
        }

        /** Die Uhrzeit der Sitzung jetzt (für das Mikrofon: wann es geöffnet wurde). */
        public long now() {
            TestSession current = session;
            return current == null ? System.currentTimeMillis() : current.clock().millis();
        }

        /** Beendet die Sitzung; der Browser schließt, das Protokoll bleibt. */
        public void stop() {
            stopRequested = true;
        }

        /** Gibt {@code write} an den Schreib-Thread; false, wenn die Sitzung schon endet (nichts angenommen). */
        private boolean later(Consumer<TestSession> write) {
            TestSession current = session;
            if (current == null) {
                return false;
            }
            try {
                writer.execute(() -> write.accept(current));
                return true;
            } catch (java.util.concurrent.RejectedExecutionException ended) {
                return false;
            }
        }
    }

    /**
     * Startet eine Testsitzung mit Daueraufnahme (Auftrag 3) in einem sichtbaren Browser: als {@code role} des Projekts,
     * angemeldet über den Adapter der Webseite ({@code login}, im Lauf-Thread gefragt), dann nimmt der vorhandene
     * Recorder auf, bis {@link Session#stop()} oder der Tester das Browserfenster schließt. Das Protokoll geht nach
     * {@code logFile}; {@code written} hört jeden Eintrag, {@code large} einmal ab {@code warnAt} Bytes,
     * {@code recording}, sobald angemeldet ist und aufgenommen wird (erst ab dann kommen Rückmeldungen an),
     * {@code notices} Hinweise des Recorders und fehlgeschlagene Schreibvorgänge (die Sitzung läuft weiter),
     * {@code stopping}, sobald die Aufnahme endet (das Mikrofon schließt; die Sitzung wartet auf {@link Session#heard()}),
     * {@code done} die Datei am Ende, {@code failed} einen Fehler, mit dem die Sitzung endet (alles im Lauf- oder
     * Schreib-Thread).
     *
     * @param website      Name der Webseite, steht am Anfang des Protokolls
     * @param secretFields Namen geheimer Felder des KeePass-Eintrags, die das Projekt nutzt
     * @param otpWindows   Zeitfenster des Einmalcodes vor und nach dem aktuellen, die verglichen werden
     */
    public Session session(TestProject project, String website, TestUser role, Path logFile, Supplier<Setup> setup,
                           Supplier<Credentials> credentials, java.util.concurrent.Callable<SiteLogin> login,
                           java.util.Collection<String> secretFields, int otpWindows, long warnAt,
                           Consumer<SessionEntry> written, java.util.function.LongConsumer large,
                           Consumer<String> notices, Runnable recording, Runnable stopping, Consumer<Path> done,
                           Consumer<String> failed) {
        Session handle = new Session();
        if (busy) {
            failed.accept("Es läuft schon ein Test oder eine Aufnahme");
            return handle;
        }
        busy = true;
        thread.execute(() -> {
            try {
                Setup current = setup.get();
                SiteLogin siteLogin = login.call();
                Credentials vault = credentials.get();
                Clock clock = Clock.systemDefaultZone();
                BrowserRuntime runtime = new BrowserRuntime(BrowserRuntimeConfig.of(BrowserChannel.of(current.channel()),
                        current.executable(), current.dataDirectory(), current.browserStart()));
                try (RunningBrowser browser = runtime.forTestRun(false, false);
                     SessionLog log = SessionLog.open(logFile, warnAt, large)) {
                    running.set(browser);
                    BrowserContext context = browser.newTestContext();
                    Placeholders placeholders = new Placeholders(vault.of(role), secretFields, clock, otpWindows);
                    TestSession session = TestSession.start(context, log, clock, placeholders, website,
                            role.name(), written, broken -> notices.accept("Sitzungsprotokoll: " + broken.getMessage()));
                    try {
                        session.onNotice(notices);
                        com.microsoft.playwright.Page page = new ProjectRunner().logIn(project, role, context, vault,
                                RunOptions.defaults().withActionTimeout(current.actionTimeout()).withLogin(siteLogin));
                        session.record(page);
                        handle.session = session;
                        recording.run();
                        try {
                            session.recorder().pump(() -> handle.stopRequested || context.pages().isEmpty());
                        } catch (PlaywrightException browserClosed) {
                            // der Tester hat den Browser geschlossen: das Protokoll bis dahin bleibt
                        }
                    } finally {
                        if (handle.session != null) {
                            stopping.run();
                            handle.awaitSpeech(); // was gesprochen wurde, steht vor dem Ende im Protokoll
                        }
                        handle.session = null;
                        handle.writer.close(); // was der Tester noch geschickt hat, steht vor dem Ende
                        session.end();
                    }
                    done.accept(logFile);
                } finally {
                    running.set(null);
                }
            } catch (Exception | LinkageError broken) {
                failed.accept(broken.getMessage() == null ? broken.toString() : broken.getMessage());
            } finally {
                handle.writer.shutdown(); // auch wenn die Sitzung vor der Aufnahme scheiterte
                busy = false;
            }
        });
        return handle;
    }

    /** Was der Passwortwechsel einer Rolle (Auftrag 3b) im Lauf-Thread fragt; beides blockiert bis zur Antwort. */
    public interface PasswordAnswers {

        /** Das neue Passwort, wenn die Wechselseite offen ist (Vorschlag nach den Regeln), oder null = abgebrochen. */
        String newPassword(String userName, String oldPassword);

        /** Abgeschickt: Der Browser bleibt offen, bis der Tester gesagt hat, ob die Webseite es angenommen hat. */
        void submitted(String newPassword);
    }

    /**
     * Wechselt das Passwort von {@code role} auf {@code website} (Auftrag 3b), nur auf Klick: sichtbarer Browser,
     * Anmeldung über den Adapter der Webseite ({@code login}), dann der Ablauf aus WD4J ({@link PasswordChange#run}).
     * Gespeichert wird hier nichts; {@code answers} bekommt das neue Passwort und entscheidet. {@code done} kommt nach
     * dem Schließen des Browsers (true = abgeschickt), {@code failed} mit einem Grund ohne geheimen Wert.
     */
    public void changePassword(com.aresstack.spaceharvester.provingground.site.Website website, TestUser role,
                               Supplier<Setup> setup, Supplier<Credentials> credentials,
                               java.util.concurrent.Callable<SiteLogin> login, PasswordAnswers answers,
                               Consumer<Boolean> done, Consumer<String> failed) {
        if (busy) {
            failed.accept("Es läuft schon ein Test oder eine Aufnahme");
            return;
        }
        busy = true;
        thread.execute(() -> {
            // Passwörter, die eine Fehlermeldung von Playwright enthalten könnte: nie in die Meldung
            List<String> secrets = new java.util.ArrayList<>();
            try {
                Setup current = setup.get();
                SiteLogin siteLogin = login.call();
                Credentials vault = credentials.get();
                com.aresstack.spaceharvester.provingground.run.UserCredentials access = vault.of(role);
                if (access == null) {
                    throw new IllegalStateException("Die Rolle " + role.name() + " hat keinen KeePass-Eintrag");
                }
                TestProject project = new TestProject(website.name(), null, List.of(), List.of(role), role.name(),
                        List.of(), website.id());
                BrowserRuntime runtime = new BrowserRuntime(BrowserRuntimeConfig.of(BrowserChannel.of(current.channel()),
                        current.executable(), current.dataDirectory(), current.browserStart()));
                boolean submitted;
                try (RunningBrowser browser = runtime.forTestRun(false, false)) {
                    running.set(browser);
                    BrowserContext context = browser.newTestContext();
                    com.microsoft.playwright.Page page = new ProjectRunner().logIn(project, role, context, vault,
                            RunOptions.defaults().withActionTimeout(current.actionTimeout()).withLogin(siteLogin));
                    String oldPassword = access.password().get();
                    secrets.add(oldPassword);
                    String newPassword = website.passwordChange().run(page, access.address().get(), access.login(),
                            oldPassword, (user, old) -> {
                                String chosen = answers.newPassword(user, old);
                                secrets.add(chosen);
                                return chosen;
                            });
                    submitted = newPassword != null;
                    if (submitted) {
                        answers.submitted(newPassword);
                    }
                } finally {
                    running.set(null);
                }
                done.accept(submitted);
            } catch (Exception | LinkageError broken) {
                String message = broken.getMessage() == null ? broken.getClass().getSimpleName() : broken.getMessage();
                for (String secret : secrets) {
                    if (secret != null && !secret.isEmpty()) {
                        message = message.replace(secret, PasswordChange.HIDDEN);
                    }
                }
                failed.accept(message);
            } finally {
                busy = false;
            }
        });
    }

    /** Bricht den laufenden Test ab (trennt seinen Browser); kehrt sofort zurück. */
    public void stop() {
        RunningBrowser browser = running.getAndSet(null);
        if (browser != null) {
            browser.abandon();
        }
        AutoCloseable junit = junitRunning.getAndSet(null);
        if (junit != null) {
            // like RunningBrowser.abandon: from another thread, the test then ends with an error at its open step
            Thread cutter = new Thread(() -> {
                try {
                    junit.close();
                } catch (Exception ignored) {
                    // already gone
                }
            }, "proving-ground-junit-abandon");
            cutter.setDaemon(true);
            cutter.start();
        }
    }

    @Override
    public void close() {
        stop();
        thread.shutdownNow();
    }
}
