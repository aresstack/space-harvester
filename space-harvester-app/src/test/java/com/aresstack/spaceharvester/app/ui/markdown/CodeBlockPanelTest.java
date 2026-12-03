package com.aresstack.spaceharvester.app.ui.markdown;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CodeBlockPanelTest {

    /** Der Anschluss ist global: ein Hauptfenster aus einem anderen Test derselben JVM hat ihn womöglich gesetzt. */
    @BeforeEach
    @AfterEach
    void reset() {
        CodeBlockPanel.chatExplainer(null);
    }

    /** Angelo 30.11.2026: in jeder Code-Box links neben Kopieren die Sprechblase, die den Code im Chat erklären lässt. */
    @Test
    void theSpeechBubbleNextToCopyAsksTheChatToExplainTheCode() throws Exception {
        List<String> asked = new ArrayList<>();
        Icon bubble = new javax.swing.ImageIcon(new java.awt.image.BufferedImage(16, 16,
                java.awt.image.BufferedImage.TYPE_INT_ARGB));
        CodeBlockPanel.chatExplainer(new CodeBlockPanel.ChatExplainer() {
            @Override
            public Icon icon() {
                return bubble;
            }

            @Override
            public void explain(String language, String code) {
                asked.add(language + ":" + code);
            }
        });
        AtomicReference<List<AbstractButton>> buttons = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            CodeBlockPanel panel = new CodeBlockPanel("natural", "CALLNAT 'SATZSW'",
                    MarkdownTheme.forSurface(java.awt.Color.WHITE));
            List<AbstractButton> found = new ArrayList<>();
            collect(panel, found);
            buttons.set(found);
            found.get(0).doClick();
        });

        assertThat(buttons.get()).extracting(AbstractButton::getToolTipText)
                .containsExactly(CodeBlockPanel.EXPLAIN_TIP, "Code kopieren");
        assertThat(buttons.get().get(0).getIcon()).isSameAs(bubble);
        assertThat(asked).containsExactly("Natural:CALLNAT 'SATZSW'");
    }

    @Test
    void withoutAChatThereIsOnlyCopy() throws Exception {
        AtomicReference<List<AbstractButton>> buttons = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            List<AbstractButton> found = new ArrayList<>();
            collect(new CodeBlockPanel("", "x", MarkdownTheme.forSurface(java.awt.Color.WHITE)), found);
            buttons.set(found);
        });
        assertThat(buttons.get()).extracting(AbstractButton::getToolTipText).containsExactly("Code kopieren");
    }

    /** UX 30.11.2026: ohne Chat-Modell ist die Sprechblase ausgegraut und sagt im Tooltip, warum. */
    @Test
    void withoutAChatModelTheBubbleIsGreyedAndSaysWhy() throws Exception {
        List<String> asked = new ArrayList<>();
        CodeBlockPanel.chatExplainer(new CodeBlockPanel.ChatExplainer() {
            @Override
            public Icon icon() {
                return new javax.swing.ImageIcon(new java.awt.image.BufferedImage(16, 16,
                        java.awt.image.BufferedImage.TYPE_INT_ARGB));
            }

            @Override
            public void explain(String language, String code) {
                asked.add(code);
            }

            @Override
            public String unavailable() {
                return "Kein Chat-Modell";
            }
        });
        AtomicReference<AbstractButton> bubble = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            List<AbstractButton> found = new ArrayList<>();
            collect(new CodeBlockPanel("natural", "WRITE #A", MarkdownTheme.forSurface(java.awt.Color.WHITE)), found);
            bubble.set(found.get(0));
            found.get(0).doClick();
        });
        assertThat(bubble.get().isEnabled()).isFalse();
        assertThat(bubble.get().getToolTipText()).startsWith(CodeBlockPanel.EXPLAIN_TIP).endsWith("Kein Chat-Modell");
        assertThat(asked).isEmpty();
    }

    /** Codex-Hinweis zu #1857: wird ein Chat-Modell eingerichtet, wird auch eine schon gezeigte Sprechblase frei. */
    @Test
    void aShownBubbleFollowsTheChatSettings() throws Exception {
        java.util.concurrent.atomic.AtomicReference<String> reason = new AtomicReference<>("Kein Chat-Modell");
        CodeBlockPanel.chatExplainer(new CodeBlockPanel.ChatExplainer() {
            @Override
            public Icon icon() {
                return new javax.swing.ImageIcon(new java.awt.image.BufferedImage(16, 16,
                        java.awt.image.BufferedImage.TYPE_INT_ARGB));
            }

            @Override
            public void explain(String language, String code) {
            }

            @Override
            public String unavailable() {
                return reason.get();
            }
        });
        AtomicReference<CodeBlockPanel> panel = new AtomicReference<>();
        AtomicReference<AbstractButton> bubble = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            panel.set(new CodeBlockPanel("natural", "WRITE #A", MarkdownTheme.forSurface(java.awt.Color.WHITE)));
            List<AbstractButton> found = new ArrayList<>();
            collect(panel.get(), found);
            bubble.set(found.get(0));
        });
        assertThat(bubble.get().isEnabled()).isFalse();
        reason.set(null);
        SwingUtilities.invokeAndWait(CodeBlockPanel::chatAvailabilityChanged);
        assertThat(bubble.get().isEnabled()).isTrue();
        assertThat(bubble.get().getToolTipText()).isEqualTo(CodeBlockPanel.EXPLAIN_TIP);
    }

    /** UX 30.11.2026: oben steht der Name der Sprache wie in der Sprachwahl des Editors, nicht das Kürzel. */
    @Test
    void theHeadingNamesTheLanguageLikeTheEditor() {
        assertThat(java.util.stream.Stream.of("natural", "cobol", "jcl", "java", "py", "", "brainfuck")
                .map(CodeBlockPanel::languageName).toList())
                .containsExactly("Natural", "COBOL", "JCL", "Java", "Python", "code", "brainfuck");
    }

    /** Angelo 30.11.2026: Quelltext in Code-Boxen so hervorgehoben wie im Editor, Sprache aus der Kennung. */
    @Test
    void theCodeIsHighlightedLikeInTheEditor() throws Exception {
        AtomicReference<List<String>> styles = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> styles.set(List.of(
                CodeBlockPanel.codeArea("natural", "IF #A = 1\n  WRITE #A\nEND-IF",
                        MarkdownTheme.forSurface(java.awt.Color.WHITE)).getSyntaxEditingStyle(),
                CodeBlockPanel.codeArea("cobol", "MOVE A TO B.",
                        MarkdownTheme.forSurface(java.awt.Color.BLACK)).getSyntaxEditingStyle(),
                CodeBlockPanel.codeArea("JCL", "//STEP1 EXEC PGM=X",
                        MarkdownTheme.forSurface(java.awt.Color.WHITE)).getSyntaxEditingStyle(),
                CodeBlockPanel.codeArea("py", "print(1)",
                        MarkdownTheme.forSurface(java.awt.Color.WHITE)).getSyntaxEditingStyle(),
                CodeBlockPanel.codeArea("", "irgendwas",
                        MarkdownTheme.forSurface(java.awt.Color.WHITE)).getSyntaxEditingStyle())));

        assertThat(styles.get()).containsExactly(
                com.aresstack.spaceharvester.mainframe.syntax.MainframeSyntax.NATURAL,
                com.aresstack.spaceharvester.mainframe.syntax.MainframeSyntax.COBOL,
                com.aresstack.spaceharvester.mainframe.syntax.MainframeSyntax.JCL,
                org.fife.ui.rsyntaxtextarea.SyntaxConstants.SYNTAX_STYLE_PYTHON,
                org.fife.ui.rsyntaxtextarea.SyntaxConstants.SYNTAX_STYLE_NONE);
    }

    private static void collect(Container container, List<AbstractButton> found) {
        for (Component child : container.getComponents()) {
            if (child instanceof AbstractButton button && button.getToolTipText() != null) {
                found.add(button);
            } else if (child instanceof Container inner) {
                collect(inner, found);
            }
        }
    }
}
