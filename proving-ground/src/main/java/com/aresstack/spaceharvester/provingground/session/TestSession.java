package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;
import com.aresstack.spaceharvester.provingground.recorder.Recorder;
import com.aresstack.spaceharvester.provingground.recorder.RecorderOptions;
import com.microsoft.playwright.BrowserContext;

import java.io.IOException;
import java.time.Clock;
import java.util.function.Consumer;

/**
 * A test session with continuous recording (task 3): the existing recorder ({@link Recorder}, no second one) records
 * what the tester does in {@code context}; every step goes into the session log with the role's typed values replaced
 * ({@link Placeholders}) and the time of the session's clock. Feedback and remarks come from any thread and go into
 * the same log with the same clock.
 *
 * <p>A step is written once it is finished: Playwright reports a step again with every key typed into it, and a
 * half-typed value (the first digits of a one-time code) is no value of the role yet, so no placeholder would hide it.
 * The step waits until another step, a feedback, a remark or the end comes; its time is that of its last report.</p>
 *
 * <p>Start it before the login; the recorder starts only with {@link #record}, after the website's adapter logged in.
 * Its toolbar ({@code x-pw-overlay} with the glass {@code x-pw-glass}) lies over the top middle of every page and
 * catches the pointer: on a login page whose button stands there, the adapter's click never arrives (seen in Firefox
 * in CI: „x-pw-glass intercepts pointer events“). Without the recorder the login page stays as the application
 * shows it.</p>
 */
public final class TestSession implements AutoCloseable {

    private final SessionLog log;
    private final Clock clock;
    private final BrowserContext context;
    /** The recorder, from {@link #record} on; null before. */
    private Recorder recorder;
    private Consumer<String> notices = notice -> { };
    private final Consumer<SessionEntry> written;
    private final Consumer<IOException> broken;
    private final Placeholders placeholders;
    private boolean ended;
    /** The step Playwright may still merge into, with the time of its last report; not on disk yet. */
    private SessionEntry.Action open;
    /** Steps written from another thread (feedback, remark): their page state is let go on the recording thread. */
    private final java.util.List<String> flushed = new java.util.ArrayList<>();

    private TestSession(BrowserContext context, SessionLog log, Clock clock, Placeholders placeholders,
                        Consumer<SessionEntry> written, Consumer<IOException> broken) {
        this.log = log;
        this.clock = clock;
        this.placeholders = placeholders;
        this.written = written == null ? entry -> { } : written;
        this.broken = broken == null ? failure -> { } : broken;
        this.context = context;
    }

    /**
     * Starts the session on {@code context} and writes its first entry.
     *
     * @param written hears every entry once it is on disk (for the view), on the thread that wrote it
     * @param broken  hears a failed write; the session goes on
     */
    public static TestSession start(BrowserContext context, SessionLog log, Clock clock, Placeholders placeholders,
                                    String website, String role, Consumer<SessionEntry> written,
                                    Consumer<IOException> broken) {
        TestSession session = new TestSession(context, log, clock, placeholders, written, broken);
        session.write(new SessionEntry.Started(clock.millis(), website, role));
        return session;
    }

    /**
     * From now on what the tester does is recorded (after the login); the log notes where it begins: {@code page}
     * at its address, as a step {@code navigate} (a section cut from here opens that address first).
     */
    public void record(com.microsoft.playwright.Page page) {
        if (recorder != null) {
            return;
        }
        if (page != null && !page.isClosed()) {
            String url = page.url();
            String guid = Recorder.pageGuid(page);
            write(new SessionEntry.Action(clock.millis(), TestStep.navigate(guid, url)
                    .withCode("page.navigate(" + TestStep.javaString(url) + ");"), url));
        }
        Recorder started = Recorder.start(context, new TestCase("Sitzung"), RecorderOptions.defaults());
        started.onNotice(notices);
        started.onStep(step -> reported(new SessionEntry.Action(clock.millis(), placeholders.apply(step),
                started.pageUrl(step.pageGuid()))));
        recorder = started;
    }

    /** Hears what the recorder did not take over (a typed value without its text), from {@link #record} on. */
    public void onNotice(Consumer<String> listener) {
        notices = listener == null ? notice -> { } : listener;
        if (recorder != null) {
            recorder.onNotice(notices);
        }
    }

    /**
     * The recorder, to wait in ({@link Recorder#pump}) or, in tests, to collect ({@link Recorder#processPending}); null
     * before {@link #record}.
     */
    public Recorder recorder() {
        return recorder;
    }

    /** The tester's verdict now: passed, or failed with {@code reason}. */
    public void feedback(boolean passed, String reason) {
        feedback(clock.millis(), passed, reason);
    }

    /**
     * The tester's verdict given at {@code at} on the session's clock (the click on the button; the reason may be
     * typed afterwards). The log is read in the order of time ({@link SessionLog#read}).
     */
    public void feedback(long at, boolean passed, String reason) {
        write(new SessionEntry.Feedback(at, passed, blankToNull(reason)));
    }

    /** A remark typed now. */
    public void remark(String text) {
        remark(clock.millis(), text);
    }

    /** A remark begun at {@code at} on the session's clock (the click on the button), typed afterwards. */
    public void remark(long at, String text) {
        write(new SessionEntry.Remark(at, at, text, false));
    }

    /**
     * A spoken remark, recognized: its start and end already on the session's clock ({@link SpeechTime}). It writes
     * only itself and finishes no step: it may come in the middle of typing, and a half typed value (the first digits
     * of a one-time code) is no value of the role and must not reach the file. Its place comes from its time when the
     * log is read ({@link SessionLog#read}).
     */
    public synchronized void spoken(long start, long end, String text) {
        if (!ended) {
            append(new SessionEntry.Remark(start, end, text, true));
        }
    }

    public Clock clock() {
        return clock;
    }

    /** Ends the recording and writes the last entry; the browser stays as it is. */
    public synchronized void end() {
        if (ended) {
            return;
        }
        if (recorder != null) {
            recorder.stop();
        }
        ended = true;
        write(new SessionEntry.Ended(clock.millis()));
        placeholders.forget();
        try {
            log.close();
        } catch (IOException failed) {
            broken.accept(failed);
        }
    }

    @Override
    public void close() {
        end();
    }

    /** A step reported (again): the one before is finished when this is another step. */
    private synchronized void reported(SessionEntry.Action action) {
        if (ended) {
            return;
        }
        for (String id : flushed) {
            forget(id);
        }
        flushed.clear();
        if (open != null && !open.step().id().equals(action.step().id())) {
            append(open);
            forget(open.step().id());
        }
        open = action;
    }

    /**
     * The recorder keeps every step to merge into it; a step on disk keeps no page state there, so a long session
     * does not fill the memory (the page state is by far the largest part). On the recording thread only.
     */
    private void forget(String id) {
        TestCase steps = recorder.testCase();
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (id.equals(steps.step(i).id())) {
                if (steps.step(i).ariaSnapshot() != null) {
                    steps.replace(i, steps.step(i).withAriaSnapshot(null));
                }
                return;
            }
        }
    }

    /** Writes {@code entry} after the step still open (it came first). */
    private synchronized void write(SessionEntry entry) {
        if (ended && !(entry instanceof SessionEntry.Ended)) {
            return;
        }
        if (open != null) {
            append(open);
            flushed.add(open.step().id());
            open = null;
        }
        append(entry);
    }

    private void append(SessionEntry entry) {
        try {
            log.append(entry);
            written.accept(entry);
        } catch (IOException failed) {
            broken.accept(failed);
        }
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
