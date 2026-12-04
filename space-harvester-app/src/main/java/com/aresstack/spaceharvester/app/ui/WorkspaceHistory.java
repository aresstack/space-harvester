package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.controls.BackButton;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/** Keep one chronological timeline for all navigable workspace locations. */
final class WorkspaceHistory<T> implements BackButton.Navigator {
    private final List<T> entries = new ArrayList<>();
    private final Function<T, String> label;
    private final Consumer<T> restore;
    private int index = -1;
    private boolean preview;
    private boolean restoring;
    /** Orte, die Zurück/Vor überspringen, etwa ein gelöschtes Artefakt (ADR 0053 §2). */
    private java.util.function.Predicate<T> skip = location -> false;

    WorkspaceHistory(Function<T, String> label, Consumer<T> restore) {
        this.label = Objects.requireNonNull(label);
        this.restore = Objects.requireNonNull(restore);
    }

    void visit(T location) {
        if (restoring) {
            return;
        }
        preview = false;
        if (index >= 0 && Objects.equals(entries.get(index), location)) {
            return;
        }
        entries.subList(index + 1, entries.size()).clear();
        entries.add(location);
        index = entries.size() - 1;
    }

    /** Allow returning from an unsubmitted search without manufacturing a search result. */
    void preview() {
        if (!restoring && index >= 0) {
            preview = true;
        }
    }

    void updateLabel(T location) {
        for (int i = 0; i < entries.size(); i++) {
            if (Objects.equals(entries.get(i), location)) {
                entries.set(i, location);
            }
        }
    }

    /**
     * Streicht den Schritt von {@code parent} zu {@code child} aus dem Verlauf: den letzten Eintrag {@code parent}, auf
     * den unmittelbar {@code child} folgt. Für den Reiter eines Links, der sein Elternteil vergessen hat (Angelo
     * 02.12.2026): „Zurück“ führt dann nicht mehr dorthin.
     */
    void forget(T parent, T child) {
        for (int i = entries.size() - 1; i >= 1; i--) {
            if (Objects.equals(entries.get(i), child) && Objects.equals(entries.get(i - 1), parent)) {
                entries.remove(i - 1);
                if (index >= i) {
                    index--;
                }
                return;
            }
        }
    }

    /** Welche Orte Zurück/Vor überspringen. */
    void skip(java.util.function.Predicate<T> gone) {
        skip = Objects.requireNonNull(gone);
    }

    boolean restoring() {
        return restoring;
    }

    @Override
    public BackButton.History history() {
        List<String> back = new ArrayList<>();
        List<String> forward = new ArrayList<>();
        for (int i = preview ? index : index - 1; i >= 0; i--) {
            back.add(label.apply(entries.get(i)));
        }
        for (int i = index + 1; i < entries.size(); i++) {
            forward.add(label.apply(entries.get(i)));
        }
        return new BackButton.History(forward, back);
    }

    @Override
    public void go(int steps) {
        int target = index + steps + (preview && steps < 0 ? 1 : 0);
        int direction = steps < 0 ? -1 : 1;
        while (steps != 0 && target >= 0 && target < entries.size() && skip.test(entries.get(target))) {
            target += direction;
        }
        if (steps == 0 || target < 0 || target >= entries.size() || restoring) {
            return;
        }
        int previous = index;
        boolean previousPreview = preview;
        restoring = true;
        index = target;
        preview = false;
        try {
            restore.accept(entries.get(target));
        } catch (RuntimeException failure) {
            index = previous;
            preview = previousPreview;
            throw failure;
        } finally {
            restoring = false;
        }
    }
}
