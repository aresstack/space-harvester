package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.settings.NumberSetting;

import java.util.Map;

/**
 * Haltezeiten der Bedienung, gemerkt in {@code app-state.json} unter {@code app.hold.*}; Bereich „Darstellung“ der
 * Einstellungen. Gelesen wird bei jedem Druck, eine Änderung gilt ohne Neustart.
 *
 * <p>Das ✕ oben rechts: Loslassen vor Ablauf minimiert, Gedrückthalten bis zum Ablauf fragt „wirklich beenden?“.
 * Früher fest 800 ms und zugleich der Schutz vor versehentlichem Beenden; den Schutz übernimmt jetzt die Rückfrage,
 * die Haltezeit unterscheidet nur noch Minimieren und Schließen und ist deshalb kürzer (Angelo 28.11.2026).</p>
 */
public final class HoldTimes {

    static final String PREFIX = "app.hold.";

    /** Die einstellbaren Haltezeiten, in Millisekunden. */
    public enum Value implements NumberSetting {
        CLOSE("close-ms", "Schließen-Knopf gedrückt halten zum Beenden (Millisekunden)",
                "So lange das X oben rechts im Fenster gedrückt halten, bis die Rückfrage „wirklich beenden?“ kommt; früheres "
                        + "Loslassen minimiert das Fenster", 400, 100, 5_000);

        private final String key;
        private final String label;
        private final String hint;
        private final long defaultValue;
        private final long min;
        private final long max;

        Value(String key, String label, String hint, long defaultValue, long min, long max) {
            this.key = key;
            this.label = label;
            this.hint = hint;
            this.defaultValue = defaultValue;
            this.min = min;
            this.max = max;
        }

        @Override
        public String key() {
            return key;
        }

        @Override
        public String label() {
            return label;
        }

        @Override
        public String hint() {
            return hint;
        }

        @Override
        public long defaultValue() {
            return defaultValue;
        }

        @Override
        public long min() {
            return min;
        }

        @Override
        public long max() {
            return max;
        }
    }

    private final StateNumbers<Value> numbers;

    public HoldTimes(AppState state) {
        this.numbers = new StateNumbers<>(state, PREFIX, Value.class);
    }

    /** Die Haltezeiten der laufenden App. */
    public static HoldTimes shared() {
        return new HoldTimes(AppState.shared());
    }

    /** Eine Haltezeit; fehlt sie oder ist sie ungültig, gilt die Vorgabe. */
    public int get(Value value) {
        return Math.toIntExact(numbers.get(value));
    }

    /** Alle Haltezeiten, mit Vorgaben aufgefüllt. */
    public Map<Value, Long> values() {
        return numbers.values();
    }

    /** Speichert die Haltezeiten; eine Vorgabe wird nicht gemerkt. */
    public void save(Map<Value, Long> values) {
        numbers.save(values);
    }
}
