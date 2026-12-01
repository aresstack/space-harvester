package com.aresstack.spaceharvester.app.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Festes Symbol je Werkzeug über einen Hashwert (Angelo 01.12.2026): gleich für denselben Namen, verschieden für
 * verschiedene Werkzeuge, solange die Sammlung reicht, vom Nutzer änderbar, beim Neustart dasselbe, und ein neues
 * Symbol in der Sammlung nimmt keinem Werkzeug sein Symbol weg.
 */
class ToolSymbolsTest {

    private static final String SYMBOL = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"none\" "
            + "stroke=\"currentColor\" stroke-width=\"2\"><circle cx=\"12\" cy=\"12\" r=\"%d\"/></svg>";

    @TempDir
    Path home;

    private ToolSymbols open() {
        return new ToolSymbols(home.resolve(ToolSymbols.FILE_NAME), home.resolve(ToolSymbols.FOLDER_NAME));
    }

    @Test
    void theWholeBundledCollectionIsThereAndPassesTheCheck() throws Exception {
        ToolSymbols symbols = open();
        assertThat(symbols.symbols()).hasSize(ToolSymbols.BUNDLED.size());
        for (ToolSymbols.Symbol symbol : symbols.symbols()) {
            ToolSymbolSvg.check(new String(symbol.svg(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void theHashFixesOneSymbolPerToolAndEveryToolGetsItsOwn() throws Exception {
        ToolSymbols symbols = open();
        assertThat(symbols.assigned("search_knowledge")).isEqualTo(open().assigned("search_knowledge"))
                .as("ohne Merken allein aus dem Hashwert");
        Set<String> used = new HashSet<>();
        for (int i = 0; i < ToolSymbols.BUNDLED.size(); i++) {
            symbols.remember("werkzeug_" + i, "Tätigkeit " + i);
            used.add(symbols.assigned("werkzeug_" + i));
        }
        assertThat(used).as("jedes Werkzeug ein eigenes Symbol, solange die Sammlung reicht")
                .hasSize(ToolSymbols.BUNDLED.size());
        String extra = "noch_eines";
        symbols.remember(extra, "");
        assertThat(symbols.sharing(extra)).as("reicht die Sammlung nicht, teilt es sich ein Symbol").hasSize(1);
        symbols.flush();

        ToolSymbols again = open();
        for (int i = 0; i < ToolSymbols.BUNDLED.size(); i++) {
            assertThat(again.assigned("werkzeug_" + i)).isEqualTo(symbols.assigned("werkzeug_" + i));
        }
        assertThat(again.tools()).hasSize(ToolSymbols.BUNDLED.size() + 1);
    }

    @Test
    void aNewSymbolInTheCollectionTakesNoSymbolAwayAndTheOwnChoiceWins() throws Exception {
        ToolSymbols symbols = open();
        symbols.remember("lesen", "Liest eine Seite");
        String before = symbols.assigned("lesen");
        ToolSymbols.Symbol added = symbols.add(String.format(SYMBOL, 5).getBytes(StandardCharsets.UTF_8));
        assertThat(symbols.assigned("lesen")).as("fest, auch wenn die Sammlung wächst").isEqualTo(before);
        assertThat(Files.exists(home.resolve(ToolSymbols.FOLDER_NAME).resolve(added.id() + ".svg"))).isTrue();

        symbols.choose("lesen", added.id());
        assertThat(symbols.assigned("lesen")).isEqualTo(added.id());
        assertThat(symbols.chosenByUser("lesen")).isTrue();
        symbols.flush();
        ToolSymbols again = open();
        assertThat(again.symbols()).extracting(ToolSymbols.Symbol::id).contains(added.id());
        assertThat(again.assigned("lesen")).as("die Wahl übersteht den Neustart").isEqualTo(added.id());
        again.choose("lesen", null);
        assertThat(again.assigned("lesen")).as("Automatisch: wieder aus dem Hashwert").isEqualTo(before);
        again.flush();
    }

    @Test
    void onlyHarmlessSimpleShapesComeIntoTheCollection() {
        String good = String.format(SYMBOL, 6);
        assertThat(ToolSymbolSvg.check(ToolSymbolSvg.extract("Hier ist es:\n```svg\n" + good + "\n```")))
                .isNotEmpty();
        assertThatThrownBy(() -> ToolSymbolSvg.check(good.replace("<circle", "<script>alert(1)</script><circle")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolSymbolSvg.check(good.replace("<circle cx", "<image href=\"http://x\"/><circle cx")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolSymbolSvg.check(good.replace("<circle", "<circle onload=\"x()\"")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolSymbolSvg.check(good.replace("<circle", "<text>a</text><circle")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolSymbolSvg.check(good.replace(" viewBox=\"0 0 24 24\"", "")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ToolSymbolSvg.extract("Kann ich leider nicht."))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSymbolPaintsInTheColourOfTheCard() {
        ToolSymbols symbols = open();
        BufferedImage image = new BufferedImage(40, 40, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.translate(20, 20);
        symbols.painter("hammer").paint(graphics, 24, Color.RED);
        graphics.dispose();
        int red = 0;
        for (int x = 0; x < 40; x++) {
            for (int y = 0; y < 40; y++) {
                int argb = image.getRGB(x, y);
                if ((argb >>> 24) > 128 && ((argb >> 16) & 0xFF) > 200 && (argb & 0xFF) < 60) {
                    red++;
                }
            }
        }
        assertThat(red).as("rote Striche gezeichnet").isGreaterThan(20);
    }
}
