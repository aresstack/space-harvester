package com.aresstack.spaceharvester.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import javax.swing.JPanel;
import javax.swing.JTextArea;
import org.junit.jupiter.api.Test;

/** Angelo 02.12.2026: Ein Text der Ansicht geht nie gekürzt mit, entweder ganz oder nur als Bezug. */
class ScreenTextTest {

    @Test
    void aTextThatFitsGoesWholeAndOneThatDoesNotOnlyAsReference() {
        String small = "DEFINE DATA LOCAL\nEND-DEFINE\nWRITE 'A'\nEND";
        String large = "ANFANG\n" + "WRITE 'X'\n".repeat(2_000) + "SCHLUSS";
        JPanel view = new JPanel();
        JTextArea first = new JTextArea(small);
        first.getAccessibleContext().setAccessibleName("KLEIN");
        JTextArea second = new JTextArea(large);
        second.getAccessibleContext().setAccessibleName("GROSS");
        view.add(first);
        view.add(second);

        String shown = ScreenText.capture(view).format(5_000);

        assertThat(shown).contains(small, "[Text 2 – GROSS, " + large.length() + " Zeichen"
                + ScreenText.REFERENCE + "2]").doesNotContain("ANFANG", "SCHLUSS", "gekürzt");
        assertThat(ScreenText.capture(view).format(Integer.MAX_VALUE)).contains(small, large);
    }
}
