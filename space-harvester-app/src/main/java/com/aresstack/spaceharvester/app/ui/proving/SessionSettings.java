package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.spaceharvester.app.settings.NumberSetting;
import com.aresstack.spaceharvester.app.ui.AppState;
import com.aresstack.spaceharvester.app.ui.StateNumbers;
import com.aresstack.spaceharvester.provingground.session.Placeholders;

import java.util.Map;

/**
 * Einstellungen der Testsitzung (Auftrag 3), gemerkt in {@code app-state.json} unter {@code provingGround.session.*};
 * Bereich „Browser“ der Einstellungen. Gelesen wird bei jedem Start einer Sitzung.
 */
public final class SessionSettings {

    static final String PREFIX = "provingGround.session.";
    /** Bytes je Megabyte, für den Hinweis zur Größe des Protokolls. */
    private static final long MEGABYTE = 1024L * 1024L;

    /** Die einstellbaren Werte. */
    public enum Value implements NumberSetting {
        OTP_WINDOWS("otp-windows", "Testsitzung: Zeitfenster des Einmalcodes",
                "So viele Zeitfenster vor und nach dem aktuellen vergleicht die Sitzung, um einen getippten Einmalcode "
                        + "zu erkennen und durch den Platzhalter zu ersetzen; 0 = nur das aktuelle",
                Placeholders.DEFAULT_OTP_WINDOWS, 0, 10),
        LARGE_LOG_MB("large-log-mb", "Testsitzung: Hinweis ab Protokollgröße (MB)",
                "Ab dieser Größe des Sitzungsprotokolls kommt einmal ein Hinweis; die Aufnahme läuft weiter. "
                        + "0 = nie", 100, 0, 1_000_000);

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

    public SessionSettings(AppState state) {
        this.numbers = new StateNumbers<>(state, PREFIX, Value.class);
    }

    /** Die Einstellungen der laufenden App. */
    public static SessionSettings shared() {
        return new SessionSettings(AppState.shared());
    }

    /** Zeitfenster des Einmalcodes vor und nach dem aktuellen. */
    public int otpWindows() {
        return Math.toIntExact(numbers.get(Value.OTP_WINDOWS));
    }

    /** Ab wie vielen Bytes der Hinweis zur Größe kommt; 0 = nie. */
    public long warnAt() {
        return numbers.get(Value.LARGE_LOG_MB) * MEGABYTE;
    }

    /** Alle Werte, mit Vorgaben aufgefüllt. */
    public Map<Value, Long> values() {
        return numbers.values();
    }

    /** Speichert die Werte; eine Vorgabe wird nicht gemerkt. */
    public void save(Map<Value, Long> values) {
        numbers.save(values);
    }
}
