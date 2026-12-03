package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.proving.ProvingGroundRuns;
import com.aresstack.spaceharvester.app.ui.content.DictationControl;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.swing.SwingUtilities;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Die Knöpfe der Testsitzung (Auftrag 3): Wortlaut vom UX-Manager, ohne Sitzung ausgegraut; eine gesprochene Bemerkung
 * bekommt Anfang und Ende auf der Uhr der Sitzung (dieselbe wie die der Aktionen), auch wenn die Erkennung erst nach
 * dem Ausschalten fertig wird.
 */
class SessionBarTest {

    /** Eine Sitzung, die nur mitschreibt, was ankommt, mit einer Uhr, die der Test stellt. */
    private static final class Written extends ProvingGroundRuns.Session {
        final AtomicLong clock = new AtomicLong(1_000);
        final List<String> entries = new ArrayList<>();
        int hearing;
        boolean accepting = true;

        @Override
        public boolean passed() {
            entries.add("bestanden");
            return accepting;
        }

        @Override
        public boolean spoken(long start, long end, String text) {
            if (accepting) {
                entries.add(start + "-" + end + " " + text);
            }
            return accepting;
        }

        @Override
        public boolean failed(long at, String expected) {
            if (accepting) {
                entries.add("nicht bestanden " + expected);
            }
            return accepting;
        }

        @Override
        public boolean remark(long at, String text) {
            if (accepting) {
                entries.add("Bemerkung " + text);
            }
            return accepting;
        }

        @Override
        public long now() {
            return clock.get();
        }

        @Override
        public void hearing() {
            hearing++;
        }

        @Override
        public void heard() {
            hearing--;
        }
    }

    /** Ein Mikrofon, dessen Ergebnis der Test liefert. */
    private static final class Microphone implements DictationControl {
        Result result;
        boolean finished;
        boolean cancelled;
        boolean available = true;

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public String description() {
            return "Kein Modell geladen";
        }

        @Override
        public void start(Result result) {
            this.result = result;
        }

        @Override
        public void finish() {
            finished = true;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        @Override
        public int level() {
            return 0;
        }

        @Override
        public boolean clipping() {
            return false;
        }

        @Override
        public boolean canRetry() {
            return false;
        }

        @Override
        public void retry(Result result) {
        }

        @Override
        public void addListener(Listener listener) {
        }
    }

    @Test
    void withoutASessionTheButtonsAreGreyedOutAndSayWhatTheyDo() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SessionBar bar = new SessionBar(null, note -> { }, Microphone::new);
            assertThat(bar.buttons().stream().map(javax.swing.AbstractButton::getToolTipText)).containsExactly(
                    "Testsitzung starten: Browser öffnen, anmelden und aufzeichnen, bis du stoppst",
                    "Bestanden: Dieser Schritt hat getan, was er soll",
                    "Nicht bestanden: Sagen, was du erwartet hättest",
                    "Bemerkung zu dieser Stelle schreiben",
                    "Bemerkung sprechen: Mikrofon einschalten",
                    "Abschnitt als Testfall übernehmen",
                    "Gherkin-Vorschlag aus der Sitzung");
            for (javax.swing.AbstractButton each : List.<javax.swing.AbstractButton>of(bar.passed, bar.failed, bar.remark, bar.mic)) {
                assertThat(each.isEnabled()).as(each.getToolTipText()).isFalse();
                assertThat(each.isVisible()).as("ausgegraut, nicht ausgeblendet").isTrue();
            }
            Written session = new Written();
            bar.recording(session);
            assertThat(bar.passed.isEnabled()).isTrue();
            bar.passed.doClick();
            assertThat(session.entries).containsExactly("bestanden");
            bar.recording(null);
            assertThat(bar.passed.isEnabled()).isFalse();
        });
    }

    @Test
    void aSpokenRemarkRunsFromSwitchingOnToSwitchingOffOnTheSessionsClock() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            List<StatusNote> notes = new ArrayList<>();
            SessionBar bar = new SessionBar(null, notes::add, () -> microphone);
            Written session = new Written();
            bar.recording(session);

            bar.mic.doClick();
            assertThat(bar.mic.isSelected()).as("an: gefüllt wie ein gewählter Knopf").isTrue();
            assertThat(bar.mic.getToolTipText()).isEqualTo("Mikrofon läuft. Klicken zum Ausschalten");
            session.clock.set(4_000);
            bar.mic.doClick();
            assertThat(microphone.finished).isTrue();
            assertThat(bar.mic.isSelected()).isFalse();

            // die Erkennung braucht noch (eine Spracheingabe ohne Abschnitte): das Ende bleibt das Ausschalten
            session.clock.set(9_000);
            microphone.result.recognized(" Die Summe stimmt nicht ");
            assertThat(session.entries).containsExactly("1000-4000 Die Summe stimmt nicht");
            assertThat(bar.mic.getToolTipText()).isEqualTo("Bemerkung sprechen: Mikrofon einschalten");
        });
    }

    @Test
    void eachRecognizedSegmentIsWrittenAtOnceWithItsTimeWhileTheMicrophoneStaysOn() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            SessionBar bar = new SessionBar(null, note -> { }, () -> microphone);
            Written session = new Written();
            bar.recording(session);
            bar.mic.doClick();
            assertThat(session.hearing).as("die Sitzung wartet auf das Gesprochene").isEqualTo(1);

            microphone.result.segment(500, 1_500, "Der Knopf fehlt");
            microphone.result.segment(60_000, 62_000, "Jetzt ist er da");
            assertThat(bar.mic.isSelected()).as("läuft weiter").isTrue();
            assertThat(session.entries).containsExactly("1500-2500 Der Knopf fehlt", "61000-63000 Jetzt ist er da");

            session.clock.set(70_000);
            bar.mic.doClick();
            microphone.result.recognized("Der Knopf fehlt Jetzt ist er da");
            assertThat(session.entries).as("der ganze Text kommt nicht noch einmal").hasSize(2);
            assertThat(session.hearing).isZero();
        });
    }

    @Test
    void whenTheSessionEndsWithTheMicrophoneOnTheRestIsStillWrittenBeforeItEnds() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            List<StatusNote> notes = new ArrayList<>();
            SessionBar bar = new SessionBar(null, notes::add, () -> microphone);
            Written session = new Written();
            bar.recording(session);
            bar.mic.doClick();
            session.clock.set(5_000);

            bar.stopping();
            assertThat(microphone.finished).as("das Mikrofon schließt, nichts wird verworfen").isTrue();
            assertThat(microphone.cancelled).isFalse();
            assertThat(bar.mic.isSelected()).isFalse();
            assertThat(notes).extracting(StatusNote::text)
                    .contains("Gesprochenes wird noch erkannt. Die Sitzung endet danach.");
            assertThat(session.hearing).as("die Sitzung wartet noch").isEqualTo(1);

            microphone.result.segment(1_000, 3_000, "Zum Schluss");
            microphone.result.recognized("Zum Schluss");
            assertThat(session.entries).containsExactly("2000-4000 Zum Schluss");
            assertThat(session.hearing).isZero();
            bar.recording(null);
            assertThat(bar.mic.isEnabled()).isFalse();
        });
    }

    @Test
    void whileTheLastRecordingIsRecognizedTheMicrophoneWaits() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            SessionBar bar = new SessionBar(null, note -> { }, () -> microphone);
            Written session = new Written();
            bar.recording(session);
            bar.mic.doClick();
            bar.mic.doClick();
            assertThat(bar.mic.isEnabled()).isFalse();
            assertThat(bar.mic.getToolTipText()).isEqualTo("Bemerkung wird erkannt. Danach kannst du wieder sprechen.");

            microphone.result.failed("Erkennung abgebrochen");
            assertThat(microphone.cancelled).as("die Aufnahme wird nicht aufbewahrt").isTrue();
            assertThat(session.hearing).isZero();
            assertThat(bar.mic.isEnabled()).isTrue();
            assertThat(bar.mic.getToolTipText()).isEqualTo("Bemerkung sprechen: Mikrofon einschalten");
        });
    }

    @Test
    void withoutSpeechRecognitionTheMicrophoneIsOffAndSaysWhy() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            microphone.available = false;
            SessionBar bar = new SessionBar(null, note -> { }, () -> microphone);
            bar.recording(new Written());
            assertThat(bar.mic.isEnabled()).isFalse();
            assertThat(bar.mic.getToolTipText()).isEqualTo("Bemerkung sprechen geht gerade nicht: Die Spracheingabe ist nicht eingerichtet.");
            assertThat(bar.passed.isEnabled()).as("der Rest geht trotzdem").isTrue();
        });
    }

    @Test
    void anEntryTheEndingSessionNoLongerTakesIsNotReportedAsWritten() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            List<StatusNote> notes = new ArrayList<>();
            SessionBar bar = new SessionBar(null, notes::add, () -> microphone);
            Written session = new Written();
            bar.recording(session);
            bar.mic.doClick();
            microphone.result.segment(0, 1_000, "angenommen");
            assertThat(notes.get(notes.size() - 1).text()).isEqualTo("Gesprochene Bemerkung steht im Protokoll.");
            session.accepting = false;
            microphone.result.segment(1_000, 2_000, "zu spät");
            assertThat(notes.get(notes.size() - 1).text())
                    .isEqualTo("Die Sitzung ist schon beendet. Deine Eingabe steht nicht im Protokoll.");
            bar.passed.doClick();
            assertThat(notes.get(notes.size() - 1).text())
                    .isEqualTo("Die Sitzung ist schon beendet. Deine Eingabe steht nicht im Protokoll.");
        });
    }

    @Test
    void stopWhileTheRestIsRecognizedDiscardsItOnlyAfterAskingAndWithoutTimeLimit() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            List<StatusNote> notes = new ArrayList<>();
            SessionBar bar = new SessionBar(null, notes::add, () -> microphone);
            List<String> asked = new ArrayList<>();
            boolean[] yes = {false};
            bar.confirmer = (owner, title, question) -> {
                asked.add(title + ": " + question);
                return yes[0];
            };
            Written session = new Written();
            bar.recording(session);
            assertThat(bar.speechPending()).isFalse();
            bar.mic.doClick();
            bar.stopping();
            assertThat(bar.speechPending()).isTrue();

            assertThat(bar.discardPendingSpeech()).as("Nein: die Sitzung wartet weiter").isFalse();
            assertThat(asked).containsExactly(SessionBar.DISCARD_TITLE + ": " + SessionBar.DISCARD_QUESTION);
            assertThat(session.hearing).isEqualTo(1);
            assertThat(microphone.cancelled).isFalse();

            yes[0] = true;
            assertThat(bar.discardPendingSpeech()).isTrue();
            assertThat(session.hearing).as("die Sitzung darf enden").isZero();
            assertThat(microphone.cancelled).as("die Aufnahme wird nicht aufbewahrt").isTrue();
            assertThat(notes.get(notes.size() - 1).text()).isEqualTo(SessionBar.DISCARDED);
            assertThat(bar.speechPending()).isFalse();

            microphone.result.segment(0, 1_000, "zu spät");
            microphone.result.recognized("zu spät");
            assertThat(session.entries).as("Verworfenes kommt nicht mehr ins Protokoll").isEmpty();
            assertThat(session.hearing).isZero();
        });
    }

    @Test
    void aRecordingSwitchedOffBeforeTheEndAlsoSaysItIsStillRecognized() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            List<StatusNote> notes = new ArrayList<>();
            SessionBar bar = new SessionBar(null, notes::add, () -> microphone);
            bar.recording(new Written());
            bar.mic.doClick();
            bar.mic.doClick();
            bar.stopping();
            assertThat(notes.get(notes.size() - 1).text()).isEqualTo(SessionBar.SPEECH_PENDING);
            assertThat(bar.speechPending()).isTrue();
        });
    }

    @Test
    void aTypedEntryTheEndingSessionNoLongerTakesStaysOpenInItsFieldWithTheText() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            SessionBar bar = new SessionBar(null, note -> { }, Microphone::new);
            Written session = new Written();
            session.accepting = false;
            bar.recording(session);
            List<String> shown = new ArrayList<>();
            java.util.Iterator<String> failures = java.util.Arrays.asList("Ein Korb mit Äpfeln", null).iterator();
            bar.asker = (owner, title, placeholder, required, current) -> {
                shown.add(title + "|" + current);
                return failures.next();
            };
            bar.failed.doClick();
            assertThat(shown).as("nach dem Fehlschlag gleich wieder offen, mit dem Text darin")
                    .containsExactly(SessionBar.FAILED_TITLE + "|null", SessionBar.FAILED_TITLE + "|Ein Korb mit Äpfeln");

            shown.clear();
            java.util.Iterator<String> remarks = java.util.Arrays.asList("Birnen fehlen", null).iterator();
            bar.asker = (owner, title, placeholder, required, current) -> {
                shown.add(title + "|" + current);
                return remarks.next();
            };
            bar.remark.doClick();
            assertThat(shown).containsExactly(SessionBar.REMARK_TITLE + "|null", SessionBar.REMARK_TITLE + "|Birnen fehlen");
            assertThat(session.entries).isEmpty();
        });
    }
}
