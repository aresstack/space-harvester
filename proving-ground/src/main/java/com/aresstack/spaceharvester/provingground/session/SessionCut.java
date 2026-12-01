package com.aresstack.spaceharvester.provingground.session;

import com.aresstack.spaceharvester.provingground.model.TestCase;
import com.aresstack.spaceharvester.provingground.model.TestStep;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cutting by hand (task 3, point 6): a section of a session log becomes a test case in today's format. Of a step
 * Playwright reported more than once (a popup attached) the last report within the section counts, at the place it
 * first appeared. A section that does not begin by opening a page begins with {@code navigate} to the address its page
 * showed before (the last earlier report of that page), so it plays on its own. The feedback and remarks of the
 * section are what the tester sees next to it ({@link #notes}); they do not go into the test case.
 */
public final class SessionCut {

    private SessionCut() {
    }

    /** The steps of the entries {@code from} to {@code to} (both included, indexes into {@code entries}). */
    public static TestCase testCase(String name, List<SessionEntry> entries, int from, int to) {
        Map<String, TestStep> steps = new LinkedHashMap<>();
        for (int i = Math.max(0, from); i <= to && i < entries.size(); i++) {
            if (entries.get(i) instanceof SessionEntry.Action action) {
                steps.put(action.step().id(), action.step());
            }
        }
        List<TestStep> cut = new ArrayList<>(steps.values());
        if (!cut.isEmpty() && !OPENING.contains(cut.get(0).name())) {
            String url = before(entries, from, cut.get(0).pageGuid());
            if (url != null) {
                cut.add(0, TestStep.navigate(cut.get(0).pageGuid(), url)
                        .withCode("page.navigate(" + TestStep.javaString(url) + ");"));
            }
        }
        return new TestCase(name, cut);
    }

    /** Steps that open or load a page by themselves. */
    private static final java.util.Set<String> OPENING = java.util.Set.of("openPage", "navigate");

    /** Whether {@code step} opens or loads a page by itself. */
    static boolean opens(TestStep step) {
        return OPENING.contains(step.name());
    }

    /** The address the page {@code pageGuid} showed before entry {@code from}: of its last report, or null. */
    private static String before(List<SessionEntry> entries, int from, String pageGuid) {
        for (int i = Math.min(from, entries.size()) - 1; i >= 0; i--) {
            if (entries.get(i) instanceof SessionEntry.Action action && action.url() != null
                    && java.util.Objects.equals(pageGuid, action.step().pageGuid())) {
                return action.url();
            }
        }
        return null;
    }

    /**
     * The feedback and remarks of the section {@code from} to {@code to}, by time: its time runs from the first to the
     * last of its entries; a feedback belongs to it when given within, a remark when its span (start to end) meets it.
     * In the order of the entries ({@link SessionLog#read} orders them by time).
     */
    public static List<SessionEntry> notes(List<SessionEntry> entries, int from, int to) {
        int first = Math.max(0, from);
        int last = Math.min(to, entries.size() - 1);
        List<SessionEntry> notes = new ArrayList<>();
        if (first > last) {
            return notes;
        }
        long begins = entries.get(first).at();
        long ends = entries.get(last).at();
        for (SessionEntry entry : entries) {
            boolean within = switch (entry) {
                case SessionEntry.Feedback feedback -> feedback.at() >= begins && feedback.at() <= ends;
                case SessionEntry.Remark remark -> remark.at() <= ends && remark.end() >= begins;
                default -> false;
            };
            if (within) {
                notes.add(entry);
            }
        }
        return notes;
    }
}
