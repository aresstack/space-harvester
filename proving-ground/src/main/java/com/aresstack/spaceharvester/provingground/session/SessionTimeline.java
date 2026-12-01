package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestStep;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A session log as the chat reads it (ADR 0050, step 8, Angelo 01.12.2026): one time line of the recorded actions,
 * numbered A1, A2, … in the order they happened, and of what the tester said or gave as feedback, all on the same
 * clock, as time since the session began. A step Playwright reported more than once counts once, with its last report,
 * at the place it first appeared (as {@link SessionCut} cuts). The numbers are what a Gherkin draft maps its lines to.
 */
public final class SessionTimeline {

    /** One recorded action: its number (from 1), when it happened and the step. */
    public record Action(int number, long at, TestStep step, String url) {
    }

    private final List<SessionEntry> entries;
    private final List<Action> actions;
    private final long begin;

    private SessionTimeline(List<SessionEntry> entries) {
        this.entries = List.copyOf(entries);
        this.begin = entries.isEmpty() ? 0 : entries.get(0).at();
        Map<String, Integer> places = new LinkedHashMap<>();
        List<Action> found = new ArrayList<>();
        for (SessionEntry entry : entries) {
            if (entry instanceof SessionEntry.Action action) {
                String id = action.step().id() == null ? "#" + found.size() : action.step().id();
                Integer place = places.get(id);
                if (place == null) {
                    places.put(id, found.size());
                    found.add(new Action(found.size() + 1, action.at(), action.step(), action.url()));
                } else {
                    Action first = found.get(place);
                    found.set(place, new Action(first.number(), first.at(), action.step(),
                            action.url() != null ? action.url() : first.url()));
                }
            }
        }
        this.actions = List.copyOf(found);
    }

    /** The time line of {@code entries} (in the order {@link SessionLog#read} gives them). */
    public static SessionTimeline of(List<SessionEntry> entries) {
        return new SessionTimeline(entries);
    }

    public List<SessionEntry> entries() {
        return entries;
    }

    public List<Action> actions() {
        return actions;
    }

    /** The action {@code number}, or null when there is none. */
    public Action action(int number) {
        return number < 1 || number > actions.size() ? null : actions.get(number - 1);
    }

    /** The spoken or typed remarks whose span meets {@code from} to {@code to} (session clock). */
    public List<SessionEntry.Remark> remarks(long from, long to) {
        List<SessionEntry.Remark> found = new ArrayList<>();
        for (SessionEntry entry : entries) {
            if (entry instanceof SessionEntry.Remark remark && remark.at() <= to && remark.end() >= from) {
                found.add(remark);
            }
        }
        return found;
    }

    /**
     * The time line as text for the model: every entry on its own line, time since the beginning, actions with their
     * number, Playwright's description and the address of their page, remarks with start and end. No page state and no
     * code: the code of a step always comes from the recording, never from the model.
     */
    public String render() {
        StringBuilder text = new StringBuilder();
        Map<String, Integer> numbers = new LinkedHashMap<>();
        for (Action action : actions) {
            if (action.step().id() != null) {
                numbers.put(action.step().id(), action.number());
            }
        }
        java.util.Set<Integer> written = new java.util.HashSet<>();
        for (SessionEntry entry : entries) {
            switch (entry) {
                case SessionEntry.Started started -> text.append(time(started.at())).append(" Sitzung beginnt")
                        .append(started.website() == null ? "" : ", Webseite " + started.website())
                        .append(started.role() == null ? "" : ", Rolle " + started.role()).append('\n');
                case SessionEntry.Action action -> {
                    Integer number = action.step().id() == null ? null : numbers.get(action.step().id());
                    if (number == null || !written.add(number)) {
                        continue; // reported again: the one line stands where it first appeared
                    }
                    Action shown = actions.get(number - 1);
                    text.append(time(shown.at())).append(" A").append(number).append(' ')
                            .append(shown.step().describe().replace('\n', ' '));
                    if (shown.url() != null) {
                        text.append("  (Seite ").append(shown.url()).append(')');
                    }
                    text.append('\n');
                }
                case SessionEntry.Remark remark -> text.append(time(remark.at())).append('–').append(time(remark.end()))
                        .append(remark.spoken() ? " gesagt: " : " geschrieben: ").append('„')
                        .append(remark.text().replace('\n', ' ')).append("“\n");
                case SessionEntry.Feedback feedback -> text.append(time(feedback.at()))
                        .append(feedback.passed() ? " Rückmeldung: bestanden" : " Rückmeldung: nicht bestanden")
                        .append(feedback.reason() == null || feedback.reason().isBlank() ? ""
                                : ", Grund: " + feedback.reason().replace('\n', ' ')).append('\n');
                case SessionEntry.Ended ended -> text.append(time(ended.at())).append(" Sitzung endet\n");
            }
        }
        return text.toString();
    }

    /** {@code at} as time since the beginning, {@code m:ss}. */
    String time(long at) {
        Duration since = Duration.ofMillis(Math.max(0, at - begin));
        return since.toMinutes() + ":" + String.format(java.util.Locale.ROOT, "%02d", since.toSecondsPart());
    }
}
