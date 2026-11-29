package com.aresstack.spaceharvester.app.ui;

import com.aresstack.spaceharvester.app.ui.HoldTimes.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Die Haltezeit am ✕ ist einstellbar statt fest 800 ms und kürzer, seit die Rückfrage vor dem Beenden schützt. */
class HoldTimesTest {

    @TempDir
    Path dir;

    @Test
    void theDefaultIsShorterThanTheFormerFixedValueAndAChangeIsReadOnTheNextPress() {
        AppState state = new AppState(dir.resolve(AppState.FILE_NAME));
        assertThat(new HoldTimes(state).get(Value.CLOSE)).isLessThan(800);

        new HoldTimes(state).save(Map.of(Value.CLOSE, 250L));
        assertThat(new HoldTimes(state).get(Value.CLOSE)).isEqualTo(250);
        assertThat(state.get("app.hold.close-ms")).isEqualTo("250");

        new HoldTimes(state).save(Map.of(Value.CLOSE, Value.CLOSE.defaultValue()));
        assertThat(state.get("app.hold.close-ms")).as("die Vorgabe wird nicht gemerkt").isNull();
        assertThatThrownBy(() -> new HoldTimes(state).save(Map.of(Value.CLOSE, 0L)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
