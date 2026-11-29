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

        @Override
        public void passed() {
            entries.add("bestanden");
        }

        @Override
        public void spoken(long start, long end, String text) {
            entries.add(start + "-" + end + " " + text);
        }

        @Override
        public long now() {
            return clock.get();
        }
    }

    /** Ein Mikrofon, dessen Ergebnis der Test liefert. */
    private static final class Microphone implements DictationControl {
        Result result;
        boolean finished;
        boolean cancelled;

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public String description() {
            return "Test";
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
                    "Abschnitt als Testfall übernehmen");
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
            assertThat(bar.mic.getToolTipText()).isEqualTo("Bemerkung sprechen: Mikrofon einschalten");

            // die Erkennung braucht noch: das Ende bleibt das Ausschalten
            session.clock.set(9_000);
            microphone.result.recognized(" Die Summe stimmt nicht ");
            assertThat(session.entries).containsExactly("1000-4000 Die Summe stimmt nicht");
        });
    }

    @Test
    void whenTheSessionEndsWithTheMicrophoneOnNothingIsWrittenLater() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Microphone microphone = new Microphone();
            SessionBar bar = new SessionBar(null, note -> { }, () -> microphone);
            Written session = new Written();
            bar.recording(session);
            bar.mic.doClick();
            bar.recording(null);
            assertThat(microphone.cancelled).isTrue();
            assertThat(bar.mic.isSelected()).isFalse();
            microphone.result.recognized("zu spät");
            assertThat(session.entries).isEmpty();
        });
    }
}
