package com.aresstack.spaceharvester.app.ui.controls;

import static org.assertj.core.api.Assertions.assertThat;

import com.aresstack.spaceharvester.app.ui.Glyph;
import java.awt.Component;
import java.awt.Point;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.List;
import javax.swing.AbstractButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

/**
 * Knopfleiste und Kugeln einer Seitenleiste (Angelo 28.11.2026): Symbole lassen sich herausziehen, zurückschieben und
 * umsortieren; jede Kugel öffnet ihren eigenen Bereich, und die offenen Bereiche teilen sich die Höhe.
 */
class PearlStringTest {

    private static final String CHAT = "Chat";
    private static final String ANALYSES = "Analysen";
    private static final String JOBS = "Aufträge";

    private final SegmentedToggle rail = new SegmentedToggle();
    private final PearlString dock = new PearlString(rail);
    private final List<String> changes = new ArrayList<>();

    private void threeTools() {
        dock.tool(CHAT, Glyph.STAR, "Chat zeigen").tool(ANALYSES, Glyph.TABLE, "Analysen zeigen")
                .tool(JOBS, Glyph.CROSSHAIR, "Aufträge zeigen");
        rail.vertical(true);
        rail.clear();
        dock.onChange(() -> changes.add(dock.placement()));
        layout();
    }

    private void layout() {
        dock.column().setSize(dock.column().getPreferredSize());
        layoutAll(dock.column());
    }

    private static void layoutAll(Component component) {
        component.doLayout();
        if (component instanceof java.awt.Container container) {
            for (Component child : container.getComponents()) {
                layoutAll(child);
            }
        }
    }

    @Test
    void theHalvesOfAnExistingSwitchBecomeToolsAndAKeptOneStaysInTheRail() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Der Umschalter gehört einem anderen (dem Explorer) und hat seine Hälften schon.
            rail.segment(CHAT, Glyph.STAR).segment(ANALYSES, Glyph.TABLE).segment(JOBS, Glyph.CROSSHAIR);
            rail.vertical(true);
            dock.adopt(CHAT, Glyph.STAR, "Chat zeigen").adopt(ANALYSES, Glyph.TABLE, "Analysen zeigen")
                    .adopt(JOBS, Glyph.CROSSHAIR, "Aufträge zeigen").keep(CHAT);
            layout();
            assertThat(rail.names()).as("nichts doppelt").containsExactly(CHAT, ANALYSES, JOBS);
            assertThat(dock.tools()).containsExactly(CHAT, ANALYSES, JOBS);
            assertThat(rail.button(ANALYSES).getToolTipText()).isEqualTo("Analysen zeigen");

            // Ein übernommenes Symbol lässt sich herausziehen wie jedes andere.
            dock.detach(ANALYSES, 1);
            assertThat(dock.pearls()).containsExactly(ANALYSES);
            assertThat(rail.names()).containsExactly(CHAT, JOBS);

            // Das feste bleibt in der Leiste, auch wenn sie noch andere hat: Es zu ziehen verschiebt die Leiste.
            dock.detach(CHAT, 1);
            assertThat(dock.pearl(CHAT)).isFalse();
            assertThat(rail.names()).containsExactly(CHAT, JOBS);
            assertThat(dock.units()).containsExactly(ANALYSES, PearlString.RAIL);
            PearlString other = new PearlString(new SegmentedToggle());
            dock.move(CHAT, other, 0);
            assertThat(dock.host(CHAT)).as("auch nicht an den anderen Rand").isSameAs(dock);
            // Gemerkte Plätze, die es als Kugel nennen, lassen es ebenfalls in der Leiste.
            dock.home(ANALYSES);
            dock.restore("0:1,R");
            assertThat(dock.pearls()).isEmpty();

            // Die Zahl am Symbol wandert mit ihm aus der Leiste und zurück.
            dock.count(JOBS, 3, java.awt.Color.RED, "drei neu", "Aufträge zeigen");
            assertThat(rail.count(JOBS)).isEqualTo(3);
            dock.detach(JOBS, 1);
            SegmentedToggle ball = (SegmentedToggle) dock.button(JOBS).getParent();
            assertThat(ball).isNotSameAs(rail);
            assertThat(ball.count(JOBS)).isEqualTo(3);
            dock.home(JOBS);
            assertThat(rail.count(JOBS)).isEqualTo(3);
        });
    }

    @Test
    void aToolLeavesTheRailAsABallAndComesBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            int railHeight = rail.getPreferredSize().height;

            dock.detach(ANALYSES, 1);

            assertThat(rail.names()).containsExactly(CHAT, JOBS);
            assertThat(dock.units()).containsExactly(PearlString.RAIL, ANALYSES);
            assertThat(dock.pearls()).containsExactly(ANALYSES);
            assertThat(dock.pearl(ANALYSES)).isTrue();
            assertThat(dock.open(ANALYSES)).as("war nicht gewählt: die Kugel ist zu").isFalse();
            assertThat(rail.getPreferredSize().height).isLessThan(railHeight);
            AbstractButton ball = dock.button(ANALYSES);
            assertThat(ball.getToolTipText()).as("der Tooltip wandert mit").isEqualTo("Analysen zeigen");
            assertThat(ball.getPreferredSize().width).as("eine Kugel ist so hoch wie breit")
                    .isEqualTo(ball.getPreferredSize().height);
            assertThat(((SegmentedToggle) ball.getParent()).glassy()).as("Kugeln sind leicht durchscheinend").isTrue();
            assertThat(changes).containsExactly("R,1:0");

            // Ein Klick öffnet den eigenen Bereich, ein zweiter schließt ihn; die Leiste bleibt unberührt.
            ball.doClick();
            assertThat(dock.open(ANALYSES)).isTrue();
            assertThat(dock.openPearls()).containsExactly(ANALYSES);
            assertThat(rail.selected()).isNull();
            ball.doClick();
            assertThat(dock.open(ANALYSES)).isFalse();

            // Zurück an ihren alten Platz in der Leiste.
            dock.attach(ANALYSES, 1);
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES, JOBS);
            assertThat(dock.pearls()).isEmpty();
            assertThat(dock.button(ANALYSES).getParent()).isSameAs(rail);
            assertThat(dock.button(ANALYSES).getToolTipText()).isEqualTo("Analysen zeigen");
            assertThat(rail.getPreferredSize().height).isEqualTo(railHeight);
            assertThat(dock.placement()).isEmpty();
        });
    }

    @Test
    void theChosenToolStaysOpenAsABallAndReportsItWhenItComesBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            rail.select(CHAT);
            List<String> attached = new ArrayList<>();
            dock.onAttach((name, wasOpen) -> attached.add(name + ":" + wasOpen));

            dock.detach(CHAT, 0);

            assertThat(dock.open(CHAT)).as("sein Bereich bleibt offen, nun als der der Kugel").isTrue();
            assertThat(rail.selected()).as("die Leiste zeigt keine Wahl mehr").isNull();
            assertThat(dock.button(CHAT).isSelected()).isTrue();

            dock.attach(CHAT, 0);
            assertThat(attached).containsExactly("Chat:true");
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES, JOBS);
        });
    }

    @Test
    void ballsAreSortedAndRememberedWithTheirOpenAreas() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            dock.detach(CHAT, 1);
            dock.detach(JOBS, 2);
            dock.open(JOBS, true);
            assertThat(dock.units()).containsExactly(PearlString.RAIL, CHAT, JOBS);

            // Die Reihenfolge der Gruppen ist die ihrer Bereiche: Die unterste Kugel nach oben geschoben steht über
            // der Leiste.
            dock.order(JOBS, 0);

            assertThat(dock.units()).containsExactly(JOBS, PearlString.RAIL, CHAT);
            assertThat(dock.pearls()).containsExactly(JOBS, CHAT);
            assertThat(dock.placement()).isEqualTo("2:1,R,0:0");
            assertThat(dock.openPearls()).containsExactly(JOBS);

            // Ein neues Fenster stellt dieselben Kugeln wieder her; Unlesbares bleibt in der Leiste.
            SegmentedToggle otherRail = new SegmentedToggle();
            PearlString other = new PearlString(otherRail);
            other.tool(CHAT, Glyph.STAR, "").tool(ANALYSES, Glyph.TABLE, "").tool(JOBS, Glyph.CROSSHAIR, "");
            other.restore("2:1,R,0:0,kaputt,9:1");
            assertThat(other.units()).containsExactly(JOBS, PearlString.RAIL, CHAT);
            assertThat(other.open(JOBS)).isTrue();
            assertThat(other.open(CHAT)).isFalse();
            assertThat(otherRail.names()).containsExactly(ANALYSES);

            // Das letzte Symbol bleibt in der Leiste: Allein ist sie selbst eine Kugel und wechselt nur den Platz.
            dock.detach(ANALYSES, 0);
            assertThat(rail.names()).containsExactly(ANALYSES);
            assertThat(dock.units()).containsExactly(PearlString.RAIL, JOBS, CHAT);

            dock.closePearls();
            assertThat(dock.openPearls()).isEmpty();
            assertThat(dock.button(JOBS).isSelected()).isFalse();
        });
    }

    /**
     * Angelo 28.11.2026: Keine vorgegebene Höhe. Eine Kugel bleibt, wo sie losgelassen wird; die Plätze tauschen erst,
     * wenn sie eine andere überspringt; ihr offener Bereich schiebt sie mit, und sie bleibt, wenn er zurückgeht. Die
     * Kugeln stehen immer in der Reihenfolge ihrer Bereiche, nie überkreuzt.
     */
    @Test
    void ballsStayWhereTheyAreDroppedAndOnlyTheirOrderCounts() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            dock.detach(CHAT, 1);
            dock.detach(JOBS, 2);
            java.util.Map<String, int[]> areas = new java.util.HashMap<>();
            dock.spans(areas::get);
            int width = dock.column().getPreferredSize().width;
            Runnable stretched = () -> {
                dock.column().setSize(width, 600);
                layoutAll(dock.column());
            };
            stretched.run();
            Component chat = dock.button(CHAT).getParent();
            Component jobs = dock.button(JOBS).getParent();
            int half = chat.getHeight() / 2;
            assertThat(chat.getY()).isLessThan(jobs.getY());

            // Über der anderen Kugel losgelassen: nichts tauscht, die Kugel bleibt auf der Höhe des Loslassens.
            int above = jobs.getY() - 30;
            dock.drop(CHAT, new Point(5, above));
            stretched.run();
            assertThat(dock.units()).containsExactly(PearlString.RAIL, CHAT, JOBS);
            assertThat(chat.getY() + half).isCloseTo(above, org.assertj.core.data.Offset.offset(1));
            int dropped = chat.getY();
            stretched.run();
            assertThat(chat.getY()).as("sie springt nicht").isEqualTo(dropped);

            // Unter der anderen losgelassen: Sie überspringt sie, die Plätze tauschen; die andere bleibt, wo sie war.
            int jobsAt = jobs.getY();
            dock.drop(CHAT, new Point(5, 570));
            stretched.run();
            assertThat(dock.units()).containsExactly(PearlString.RAIL, JOBS, CHAT);
            assertThat(chat.getY() + half).isCloseTo(570, org.assertj.core.data.Offset.offset(1));
            assertThat(jobs.getY()).isEqualTo(jobsAt);

            // Offene Bereiche: Jede Kugel steht neben ihrem; wer schon daneben steht, rührt sich nicht.
            dock.open(JOBS, true);
            dock.open(CHAT, true);
            areas.put(JOBS, new int[] {200, 400});
            areas.put(CHAT, new int[] {400, 600});
            stretched.run();
            assertThat(jobs.getY() + jobs.getHeight()).as("an den unteren Rand ihres Bereichs geschoben")
                    .isEqualTo(400);
            assertThat(chat.getY() + half).isCloseTo(570, org.assertj.core.data.Offset.offset(1));
            // Der Trenner geht hoch und nimmt die Kugel mit; geht er zurück, bleibt sie.
            areas.put(JOBS, new int[] {200, 300});
            areas.put(CHAT, new int[] {300, 600});
            stretched.run();
            assertThat(jobs.getY() + jobs.getHeight()).isEqualTo(300);
            areas.put(JOBS, new int[] {200, 400});
            areas.put(CHAT, new int[] {400, 600});
            stretched.run();
            assertThat(jobs.getY() + jobs.getHeight()).as("sie bleibt, wo der Trenner sie hingeschoben hat")
                    .isEqualTo(300);
            assertThat(chat.getY() + half).isCloseTo(570, org.assertj.core.data.Offset.offset(1));

            // Nie überkreuzt: Eine geschlossene Kugel, deren Platz weiter unten war, steht nach dem Umordnen über
            // der, die in der Reihenfolge nach ihr kommt.
            dock.open(CHAT, false);
            areas.remove(CHAT);
            dock.order(CHAT, 1);
            stretched.run();
            assertThat(dock.units()).containsExactly(PearlString.RAIL, CHAT, JOBS);
            assertThat(chat.getY() + chat.getHeight()).isLessThanOrEqualTo(jobs.getY());
            assertThat(rail.getY() + rail.getHeight()).isLessThanOrEqualTo(chat.getY());

            // Liegt ein offener Bereich ganz oben, bleibt über seiner Kugel Platz für die Gruppen vor ihr: Nichts
            // liegt übereinander.
            areas.put(JOBS, new int[] {0, 30});
            stretched.run();
            assertThat(rail.getY()).isGreaterThanOrEqualTo(0);
            assertThat(rail.getY() + rail.getHeight()).isLessThanOrEqualTo(chat.getY());
            assertThat(chat.getY() + chat.getHeight()).isLessThanOrEqualTo(jobs.getY());

            // Eine Kugel vom anderen Rand: Ihre Höhe ist gemerkt, sobald sie hier angekommen ist.
            SegmentedToggle otherRail = new SegmentedToggle();
            PearlString other = new PearlString(otherRail);
            other.tool("Fern", Glyph.STAR, "").tool("Nah", Glyph.TABLE, "");
            List<String> remembered = new ArrayList<>();
            dock.onSeats(() -> remembered.add(dock.seats()));
            dock.settle(other, "Fern", new Point(5, 590));
            assertThat(remembered).isNotEmpty();
            assertThat(remembered.get(remembered.size() - 1)).contains(PearlString.GUEST + "0=");
        });
    }

    /**
     * Angelo 30.11.2026: Ist die Knopfleiste nicht unterteilt (keine Kugel auf der Kette), steht sie immer mittig,
     * auch wenn sie vorher woanders saß und nachdem die letzte Kugel zurückgeschoben wurde.
     */
    @Test
    void anUndividedRailAlwaysReturnsToTheMiddle() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            int width = dock.column().getPreferredSize().width;
            Runnable stretched = () -> {
                dock.column().setSize(width, 600);
                layoutAll(dock.column());
            };
            dock.seats(PearlString.RAIL + "=100000", null);
            stretched.run();
            int middle = 300 - rail.getHeight() / 2;
            assertThat(rail.getY()).as("gemerkte Höhe gilt nicht, solange sie nicht unterteilt ist")
                    .isCloseTo(middle, org.assertj.core.data.Offset.offset(1));

            // Unterteilt: Kugel heraus und weit oben abgelegt, die Leiste darf wandern.
            dock.detach(CHAT, 1);
            dock.drop(CHAT, new Point(5, 20));
            stretched.run();
            // Zurück auf die Leiste: wieder ungeteilt, also wieder mittig.
            dock.attach(CHAT, 0);
            stretched.run();
            assertThat(dock.units()).containsExactly(PearlString.RAIL);
            assertThat(rail.getY()).isCloseTo(300 - rail.getHeight() / 2, org.assertj.core.data.Offset.offset(1));
            assertThat(dock.seats()).startsWith(PearlString.RAIL + "=500000");
        });
    }

    /**
     * Angelo 28.11.2026: Eine Kugel auf einer anderen abgelegt fügt beide zu einer Leiste, in der höchstens ein Bereich
     * offen ist (waren beide offen, bleibt der obere). Das gilt auch für die Knopfleiste und eine Kugel vom anderen
     * Rand, die nicht in sie hineingehört. Herausgezogen ist ein Symbol wieder eine eigene Kugel.
     */
    @Test
    void aBallDroppedOnAnotherJoinsItToOneRailWithAtMostOneOpenArea() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            dock.detach(CHAT, 1);
            dock.detach(JOBS, 2);
            dock.open(CHAT, true);
            dock.open(JOBS, true);
            int width = dock.column().getPreferredSize().width;
            Runnable stretched = () -> {
                dock.column().setSize(width, 600);
                layoutAll(dock.column());
            };
            stretched.run();
            SegmentedToggle chat = (SegmentedToggle) dock.button(CHAT).getParent();
            SegmentedToggle jobs = (SegmentedToggle) dock.button(JOBS).getParent();

            // Die untere Kugel auf der unteren Hälfte der oberen abgelegt: eine Leiste, die obere bleibt offen.
            dock.drop(JOBS, new Point(5, chat.getY() + chat.getHeight() - 2));
            stretched.run();
            assertThat(dock.units()).containsExactly(PearlString.RAIL, CHAT, JOBS);
            assertThat(dock.run(JOBS)).containsExactly(CHAT, JOBS);
            assertThat(dock.open(CHAT)).isTrue();
            assertThat(dock.open(JOBS)).as("in einer Leiste ist höchstens ein Bereich offen").isFalse();
            assertThat(jobs.getY()).as("ohne Abstand untereinander").isEqualTo(chat.getY() + chat.getHeight());
            assertThat(chat.joinedBelow()).isTrue();
            assertThat(jobs.joinedAbove()).isTrue();
            assertThat(dock.placement()).isEqualTo("R,0:1,+2:0");

            // Umschalten: Die eine geht auf, die andere zu.
            dock.button(JOBS).doClick();
            assertThat(dock.open(JOBS)).isTrue();
            assertThat(dock.open(CHAT)).isFalse();

            // Ein neues Fenster stellt die gefügte Leiste wieder her.
            SegmentedToggle otherRail = new SegmentedToggle();
            PearlString other = new PearlString(otherRail);
            other.tool(CHAT, Glyph.STAR, "").tool(ANALYSES, Glyph.TABLE, "").tool(JOBS, Glyph.CROSSHAIR, "");
            other.restore(dock.placement());
            assertThat(other.run(CHAT)).containsExactly(CHAT, JOBS);
            assertThat(other.open(JOBS)).isTrue();

            // Herausgezogen und daneben losgelassen: wieder zwei Kugeln.
            dock.drop(JOBS, new Point(5, 560));
            stretched.run();
            assertThat(dock.run(JOBS)).containsExactly(JOBS);
            assertThat(dock.run(CHAT)).containsExactly(CHAT);
            assertThat(chat.joinedBelow()).isFalse();
            assertThat(dock.placement()).isEqualTo("R,0:0,2:1");

            // Eine Kugel vom anderen Rand, auf der Knopfleiste abgelegt, fügt sich mit ihr: Öffnet sie ihren
            // Bereich, gibt die Leiste ihre Wahl ab, und wählt die Leiste, geht der Bereich der Kugel zu.
            SegmentedToggle leftRail = new SegmentedToggle();
            PearlString left = new PearlString(leftRail);
            left.tool("Leiste", Glyph.SIDEBAR, "Leiste zeigen");
            leftRail.vertical(true);
            List<String> yielded = new ArrayList<>();
            left.onRailYield(() -> {
                yielded.add("zu");
                leftRail.clear();
            });
            int leftWidth = left.column().getPreferredSize().width;
            left.column().setSize(leftWidth, 600);
            layoutAll(left.column());
            leftRail.show("Leiste");
            left.settle(dock, JOBS, new Point(5, leftRail.getY() + leftRail.getHeight() - 2));
            left.column().setSize(leftWidth, 600);
            layoutAll(left.column());
            assertThat(left.run(JOBS)).containsExactly(PearlString.RAIL, JOBS);
            assertThat(left.placement()).isEqualTo("R,+*2:0");
            assertThat(left.open(JOBS)).as("die Leiste steht oben und bleibt gewählt").isFalse();
            assertThat(yielded).isEmpty();
            left.open(JOBS, true);
            assertThat(yielded).containsExactly("zu");
            leftRail.select("Leiste");
            assertThat(left.open(JOBS)).isFalse();
        });
    }

    /**
     * Review zu #1827: Gefügt wird nur, wer auf der anderen Gruppe losgelassen wird, nicht daneben im Arbeitsbereich;
     * ein Symbol aus der Mitte einer Leiste, daneben losgelassen, steht wieder für sich; und eine wiederhergestellte
     * Leiste hat höchstens einen offenen Bereich.
     */
    @Test
    void onlyADropOnTheGroupJoinsAndAPulledOutMiddleStandsAlone() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            dock.detach(CHAT, 1);
            dock.detach(JOBS, 2);
            dock.open(CHAT, true);
            dock.open(JOBS, true);
            int width = dock.column().getPreferredSize().width;
            Runnable stretched = () -> {
                dock.column().setSize(width, 600);
                layoutAll(dock.column());
            };
            stretched.run();
            SegmentedToggle chat = (SegmentedToggle) dock.button(CHAT).getParent();
            SegmentedToggle jobs = (SegmentedToggle) dock.button(JOBS).getParent();

            // Auf der Höhe der anderen Kugel, aber weit daneben: zwei Kugeln bleiben zwei.
            dock.drop(JOBS, new Point(300, chat.getY() + chat.getHeight() - 2));
            stretched.run();
            assertThat(dock.run(JOBS)).containsExactly(JOBS);
            assertThat(dock.open(JOBS)).isTrue();

            // Drei Gruppen in einer Leiste; die mittlere daneben losgelassen, steht für sich, die anderen bleiben.
            dock.join(JOBS, CHAT, true);
            dock.join(PearlString.RAIL, JOBS, true);
            stretched.run();
            assertThat(dock.run(JOBS)).containsExactly(CHAT, JOBS, PearlString.RAIL);
            dock.drop(JOBS, new Point(300, jobs.getY() + jobs.getHeight() / 2));
            stretched.run();
            assertThat(dock.run(JOBS)).containsExactly(JOBS);
            assertThat(dock.run(CHAT)).containsExactly(CHAT, PearlString.RAIL);

            // Wiederherstellen: Die Kugel über der Leiste ist offen, die Leiste bringt eine Wahl mit.
            SegmentedToggle otherRail = new SegmentedToggle();
            PearlString other = new PearlString(otherRail);
            other.tool(CHAT, Glyph.STAR, "").tool(ANALYSES, Glyph.TABLE, "").tool(JOBS, Glyph.CROSSHAIR, "");
            List<String> yielded = new ArrayList<>();
            other.onRailYield(() -> {
                yielded.add("zu");
                otherRail.clear();
            });
            otherRail.show(ANALYSES);
            other.restore("0:1,+R");
            assertThat(other.run(CHAT)).containsExactly(CHAT, PearlString.RAIL);
            assertThat(other.open(CHAT)).isTrue();
            assertThat(yielded).as("die Leiste gibt ihre Wahl ab").containsExactly("zu");
        });
    }

    @Test
    void aBallMovesToTheStringOfTheOtherEdgeAndBack() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            SegmentedToggle leftRail = new SegmentedToggle();
            leftRail.segment("Quellen", Glyph.STAR);
            leftRail.vertical(true);
            PearlString left = new PearlString(leftRail);
            rail.show(JOBS);

            // Aus der rechten Leiste an den linken Rand: Dort ist es eine Kugel, rechts fehlt es, offen bleibt offen.
            dock.move(JOBS, left, 1);

            assertThat(rail.names()).containsExactly(CHAT, ANALYSES);
            assertThat(left.units()).containsExactly(PearlString.RAIL, JOBS);
            assertThat(left.pearls()).containsExactly(JOBS);
            assertThat(dock.pearls()).as("am eigenen Rand steht sie nicht mehr").isEmpty();
            assertThat(dock.pearl(JOBS)).as("für ihre Kette ist sie trotzdem eine Kugel").isTrue();
            assertThat(dock.host(JOBS)).isSameAs(left);
            assertThat(dock.open(JOBS)).as("der offene Bereich zieht mit um").isTrue();
            assertThat(left.openPearls()).containsExactly(JOBS);
            assertThat(left.placement()).as("gezählt wird in der Kette, der das Werkzeug gehört").isEqualTo("R,*2:1");
            assertThat(dock.placement()).isEmpty();
            assertThat(dock.button(JOBS)).as("der Knopf ist der der Kugel am anderen Rand")
                    .isSameAs(left.button(JOBS));

            // Gemerkt und wiederhergestellt: Die Kugel steht wieder am linken Rand.
            SegmentedToggle otherRail = new SegmentedToggle();
            PearlString other = new PearlString(otherRail);
            other.tool(CHAT, Glyph.STAR, "").tool(ANALYSES, Glyph.TABLE, "").tool(JOBS, Glyph.CROSSHAIR, "");
            PearlString otherLeft = new PearlString(new SegmentedToggle());
            otherLeft.restore("R,*2:1", other);
            assertThat(otherLeft.pearls()).containsExactly(JOBS);
            assertThat(other.host(JOBS)).isSameAs(otherLeft);
            assertThat(otherRail.names()).containsExactly(CHAT, ANALYSES);

            // Zurück an den rechten Rand bleibt sie eine Kugel; nach Hause geholt steht sie an ihrem alten Platz.
            left.move(JOBS, dock, 0);
            assertThat(left.pearls()).isEmpty();
            assertThat(dock.units()).containsExactly(JOBS, PearlString.RAIL);
            assertThat(dock.host(JOBS)).isSameAs(dock);
            dock.move(JOBS, left, 0);
            dock.home(JOBS);
            assertThat(left.pearls()).isEmpty();
            assertThat(dock.pearls()).isEmpty();
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES, JOBS);
        });
    }

    @Test
    void aBallReleasedAtTheOtherEdgeSnapsIntoTheStringThere() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            SegmentedToggle leftRail = new SegmentedToggle();
            leftRail.segment("Quellen", Glyph.STAR);
            leftRail.vertical(true);
            PearlString left = new PearlString(leftRail);
            EdgeOverlay overlay = new EdgeOverlay();
            overlay.setSize(400, 600);
            overlay.place(overlay.right(), dock.column());
            overlay.place(overlay.left(), left.column());
            dock.carrier(overlay);
            left.carrier(overlay);
            java.util.function.Function<Point, PearlString> sides =
                    point -> point.x < overlay.getWidth() / 2 ? left : dock;
            dock.sides(sides);
            left.sides(sides);
            overlay.right().setBounds(380, 100, dock.column().getPreferredSize().width,
                    dock.column().getPreferredSize().height);
            overlay.left().setBounds(0, 100, left.column().getPreferredSize().width,
                    left.column().getPreferredSize().height);
            layoutAll(overlay);

            // Quer durch das Fenster getragen und in der linken Hälfte unter der Leiste losgelassen.
            AbstractButton jobs = dock.button(JOBS);
            Point there = SwingUtilities.convertPoint(overlay, new Point(60, 400), jobs);
            press(jobs, 5, 5);
            drag(jobs, there.x, there.y);
            assertThat(dock.carrying()).isTrue();
            release(jobs, there.x, there.y);

            assertThat(left.pearls()).containsExactly(JOBS);
            assertThat(left.units()).containsExactly(PearlString.RAIL, JOBS);
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES);
            overlay.left().setSize(left.column().getPreferredSize());
            layoutAll(overlay);

            // Von dort zurück auf die Knopfleiste am rechten Rand: Sie schnappt wieder in ihre Leiste.
            AbstractButton ball = left.button(JOBS);
            Point home = SwingUtilities.convertPoint(dock.column(),
                    new Point(5, rail.getY() + rail.getHeight() - 1), ball);
            press(ball, 5, 5);
            drag(ball, home.x, home.y);
            release(ball, home.x, home.y);
            assertThat(left.pearls()).isEmpty();
            assertThat(dock.pearls()).isEmpty();
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES, JOBS);

            // Ein fremdes Werkzeug schnappt nie in die Leiste des anderen Rands: Dort bleibt es eine Kugel.
            jobs = dock.button(JOBS);
            Point onLeftRail = SwingUtilities.convertPoint(left.column(),
                    new Point(5, leftRail.getY() + leftRail.getHeight() / 2 + 1), jobs);
            press(jobs, 5, 5);
            drag(jobs, onLeftRail.x, onLeftRail.y);
            release(jobs, onLeftRail.x, onLeftRail.y);
            assertThat(leftRail.names()).containsExactly("Quellen");
            assertThat(left.pearls()).containsExactly(JOBS);
        });
    }

    @Test
    void draggingAnIconOutOfTheRailMakesItABallAndDraggingItBackReturnsIt() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            EdgeOverlay overlay = new EdgeOverlay();
            overlay.setSize(400, 600);
            overlay.place(overlay.right(), dock.column());
            dock.carrier(overlay);
            JPanel slot = (JPanel) overlay.right();
            slot.setBounds(380, 100, dock.column().getPreferredSize().width,
                    dock.column().getPreferredSize().height);
            slot.doLayout();
            layout();

            // Nach unten aus der Leiste gezogen und unter ihr losgelassen: eine Kugel.
            AbstractButton jobs = dock.button(JOBS);
            press(jobs, 5, 5);
            drag(jobs, 5, 9);
            assertThat(dock.carrying()).as("unter der Ziehschwelle ist es noch ein Klick").isFalse();
            drag(jobs, 5, 60);
            assertThat(dock.carrying()).isTrue();
            assertThat(overlay.carried()).as("das Symbol wird als Abbild getragen").isNotNull();
            assertThat(overlay.carried().getComponent(0).getWidth()).as("das Abbild ist gezeichnet, nicht leer")
                    .isGreaterThan(0);
            assertThat(rail.names()).as("erst beim Loslassen ändert sich etwas").contains(JOBS);
            release(jobs, 5, 60);

            assertThat(dock.carrying()).isFalse();
            assertThat(overlay.carried()).isNull();
            assertThat(dock.pearls()).containsExactly(JOBS);
            assertThat(rail.names()).containsExactly(CHAT, ANALYSES);
            slot.setSize(dock.column().getPreferredSize());
            slot.doLayout();
            layout();

            // Eine zweite Kugel, über der ersten losgelassen, steht über ihr.
            AbstractButton analyses = dock.button(ANALYSES);
            Component first = dock.button(JOBS).getParent();
            Point above = SwingUtilities.convertPoint(dock.column(), new Point(5, first.getY() + 2), analyses);
            press(analyses, 5, 5);
            drag(analyses, above.x, above.y);
            release(analyses, above.x, above.y);
            assertThat(dock.pearls()).containsExactly(ANALYSES, JOBS);
            slot.setSize(dock.column().getPreferredSize());
            slot.doLayout();
            layout();

            // Die untere Kugel auf die Leiste geschoben: Sie gehört wieder dazu.
            AbstractButton ball = dock.button(JOBS);
            Point onRail = SwingUtilities.convertPoint(dock.column(),
                    new Point(5, rail.getY() + rail.getHeight() - 1), ball);
            press(ball, 5, 5);
            drag(ball, onRail.x, onRail.y);
            release(ball, onRail.x, onRail.y);
            assertThat(dock.pearls()).containsExactly(ANALYSES);
            assertThat(rail.names()).containsExactly(CHAT, JOBS);
        });
    }

    @Test
    void onADividerOnlyAMoveUpOrDownPullsAnIconOut() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            threeTools();
            boolean[] dividerDragged = {false};
            dock.sideways(() -> true, () -> dividerDragged[0]);
            AbstractButton chat = dock.button(CHAT);

            press(chat, 5, 5);
            drag(chat, 40, 8);
            assertThat(dock.carrying()).as("zur Seite zieht die Leiste ihren Trenner").isFalse();
            release(chat, 40, 8);
            assertThat(dock.pearls()).isEmpty();

            dividerDragged[0] = true;
            press(chat, 5, 5);
            drag(chat, 8, 60);
            assertThat(dock.carrying()).as("solange der Trenner gezogen wird, löst sich nichts").isFalse();
            release(chat, 8, 60);

            dividerDragged[0] = false;
            press(chat, 5, 5);
            drag(chat, 8, 200);
            assertThat(dock.carrying()).isTrue();
            release(chat, 8, 200);
            assertThat(dock.pearls()).containsExactly(CHAT);
        });
    }

    private static void press(Component source, int x, int y) {
        MouseEvent event = event(source, MouseEvent.MOUSE_PRESSED, x, y);
        for (MouseListener listener : source.getMouseListeners()) {
            listener.mousePressed(event);
        }
    }

    private static void drag(Component source, int x, int y) {
        MouseEvent event = event(source, MouseEvent.MOUSE_DRAGGED, x, y);
        for (MouseMotionListener listener : source.getMouseMotionListeners()) {
            listener.mouseDragged(event);
        }
    }

    private static void release(Component source, int x, int y) {
        MouseEvent event = event(source, MouseEvent.MOUSE_RELEASED, x, y);
        for (MouseListener listener : source.getMouseListeners()) {
            listener.mouseReleased(event);
        }
    }

    private static MouseEvent event(Component source, int id, int x, int y) {
        return new MouseEvent(source, id, System.currentTimeMillis(), MouseEvent.BUTTON1_DOWN_MASK, x, y, x, y, 1,
                false, MouseEvent.BUTTON1);
    }
}
