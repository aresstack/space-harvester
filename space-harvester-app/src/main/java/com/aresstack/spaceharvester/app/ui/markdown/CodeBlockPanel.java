package com.aresstack.spaceharvester.app.ui.markdown;

import com.aresstack.spaceharvester.app.ui.deck.editor.DocumentEditor;
import com.aresstack.spaceharvester.app.ui.deck.editor.EditorLanguage;
import com.aresstack.spaceharvester.app.ui.deck.editor.NaturalBlockHighlighter;
import com.aresstack.spaceharvester.app.ui.deck.editor.SyntaxStyles;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

/**
 * Zeigt einen Codeblock mit Sprachmarke, „Im Chat erklären“ und Kopieraktion (aus askai-java8
 * {@code CodeBlockPanel}).
 */
public final class CodeBlockPanel extends JPanel {

    /** Tooltip des Knopfs mit der Sprechblase. */
    public static final String EXPLAIN_TIP = "Diesen Code im Chat erklären lassen";

    /**
     * Was der Knopf mit der Sprechblase tut (Angelo 30.11.2026: in jeder Code-Box, rechts neben der Überschrift, mit
     * der Sprechblase des Chats): den Code in den gerade offenen Chat stellen und um eine Erklärung bitten. Das
     * Hauptfenster schließt es an; ohne Anschluss gibt es den Knopf nicht.
     */
    public interface ChatExplainer {

        /** Die Sprechblase des Chats (dieselbe wie auf seiner Perle). */
        javax.swing.Icon icon();

        /** Stellt {@code code} in den Chat und bittet um eine Erklärung; {@code language} darf leer sein. */
        void explain(String language, String code);

        /**
         * Warum gerade nichts in den Chat gehen kann (etwa kein Chat-Modell eingerichtet), sonst {@code null}; der
         * Knopf ist dann ausgegraut und sagt es im Tooltip.
         */
        default String unavailable() {
            return null;
        }
    }

    private static volatile ChatExplainer explainer;

    /** Schließt „Im Chat erklären“ an alle Code-Boxen an; {@code null} nimmt den Knopf weg (gilt für neue Boxen). */
    public static void chatExplainer(ChatExplainer next) {
        explainer = next;
    }

    CodeBlockPanel(String language, final String code, MarkdownTheme theme) {
        setLayout(new BorderLayout());
        setOpaque(true);
        setBackground(theme.getCodeBackground());
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(theme.getSeparatorColor()),
                BorderFactory.createEmptyBorder(4, 6, 6, 6)));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        JLabel languageLabel = new JLabel(languageName(language));
        // Die Sprachmarke stammt aus der Modellantwort: nie als Swing-HTML deuten (ein „<html>…“ bliebe Text).
        languageLabel.putClientProperty("html.disable", Boolean.TRUE);
        languageLabel.setForeground(theme.getMutedForeground());
        languageLabel.setHorizontalAlignment(SwingConstants.LEFT);
        MarkdownActionButton copyButton = new MarkdownActionButton(
                new MarkdownActionButton.CopyIcon(), "Code kopieren", theme.getMutedForeground(),
                () -> copy(code));
        header.add(languageLabel, BorderLayout.WEST);
        JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0));
        actions.setOpaque(false);
        ChatExplainer chat = explainer;
        if (chat != null) {
            String kind = language == null || language.isBlank() ? "" : languageName(language);
            MarkdownActionButton explain = new MarkdownActionButton(chat.icon(), EXPLAIN_TIP,
                    theme.getMutedForeground(), () -> chat.explain(kind, code == null ? "" : code));
            explain.setDisabledIcon(greyed(chat.icon(), explain));
            available(explain, chat);
            BUBBLES.put(explain, chat);
            actions.add(explain);
        }
        actions.add(copyButton);
        header.add(actions, BorderLayout.EAST);

        JTextArea textArea = codeArea(language, code == null ? "" : code, theme);

        // Display every line and reserve space for horizontal scrolling only.
        MarkdownScrollPane scrollPane = new MarkdownScrollPane(textArea, 200, 8, theme);
        scrollPane.setBorder(null);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);

        add(header, BorderLayout.NORTH);
        add(scrollPane, BorderLayout.CENTER);
    }

    /**
     * Der Code mit derselben Hervorhebung wie im Editor (Angelo 30.11.2026): RSyntaxTextArea mit dem Stil zur Kennung
     * des Codeblocks ({@code ```natural}, {@code ```cobol}, {@code ```jcl}, {@code ```java} …), bei Natural auch die
     * Blockhinterlegung des Editors. Auf dunklem Grund gilt das dunkle Farbschema von RSyntaxTextArea; die
     * hellen Blockfarben bleiben dort weg, sonst wäre die helle Schrift darauf nicht lesbar.
     */
    static RSyntaxTextArea codeArea(String language, String code, MarkdownTheme theme) {
        RSyntaxTextArea area = new RSyntaxTextArea();
        boolean dark = dark(theme.getCodeBackground());
        if (dark) {
            darkScheme(area);
        }
        String style = SyntaxStyles.forFence(language);
        area.setSyntaxEditingStyle(style);
        area.setText(code);
        area.setEditable(false);
        area.setHighlightCurrentLine(false);
        area.setCodeFoldingEnabled(false);
        area.setAntiAliasingEnabled(true);
        area.setFont(DocumentEditor.codeFont());
        area.setForeground(theme.getForeground());
        area.setBackground(theme.getCodeBackground());
        area.setSelectionColor(theme.getQuoteBorder());
        area.setSelectedTextColor(theme.getForeground());
        // Nur zum Lesen und Markieren: kein blinkender Strich (RSyntaxTextArea zeigt ihn anders als JTextArea auch
        // ohne Bearbeiten)
        area.setCaretColor(new java.awt.Color(0, 0, 0, 0));
        area.setBorder(BorderFactory.createEmptyBorder(4, 2, 2, 2));
        area.setLineWrap(false);
        area.setCaretPosition(0);
        if (!dark && SyntaxStyles.NATURAL.equals(style)) {
            NaturalBlockHighlighter.apply(area);
        }
        return area;
    }

    /**
     * Die Überschrift der Code-Box: der Name der Sprache wie in der Sprachwahl des Editors („Natural“, „COBOL“,
     * „Python“), eine unbekannte Kennung so, wie sie dasteht, ohne Kennung „code“.
     */
    static String languageName(String tag) {
        if (tag == null || tag.isBlank()) {
            return "code";
        }
        return EditorLanguage.forFence(tag).map(EditorLanguage::label).orElse(tag.trim());
    }

    /** Die Sprechblasen der gezeigten Code-Boxen; geschlossene fallen von selbst weg. */
    private static final java.util.Map<javax.swing.AbstractButton, ChatExplainer> BUBBLES =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Ob der Chat fragen kann, hat sich vielleicht geändert (Einstellungen gespeichert): alle Sprechblasen fragen
     * neu, auch die schon gezeigten (etwa im offenen Diagramm); auf dem EDT.
     */
    public static void chatAvailabilityChanged() {
        java.util.List<java.util.Map.Entry<javax.swing.AbstractButton, ChatExplainer>> shown;
        synchronized (BUBBLES) {
            shown = new java.util.ArrayList<>(BUBBLES.entrySet());
        }
        for (var bubble : shown) {
            available(bubble.getKey(), bubble.getValue());
        }
    }

    private static void available(javax.swing.AbstractButton bubble, ChatExplainer chat) {
        String reason = chat.unavailable();
        bubble.setEnabled(reason == null);
        bubble.setToolTipText(reason == null ? EXPLAIN_TIP : EXPLAIN_TIP + " \u2013 " + reason);
    }

    /** Die Sprechblase ausgegraut (Swing graut nur Bilder selbst aus, gezeichnete Symbole nicht). */
    private static javax.swing.Icon greyed(javax.swing.Icon icon, java.awt.Component owner) {
        if (icon == null || icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) {
            return icon;
        }
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(icon.getIconWidth(),
                icon.getIconHeight(), java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = image.createGraphics();
        try {
            icon.paintIcon(owner, g, 0, 0);
        } finally {
            g.dispose();
        }
        return new javax.swing.ImageIcon(javax.swing.GrayFilter.createDisabledImage(image));
    }

    private static boolean dark(java.awt.Color background) {
        float[] hsb = java.awt.Color.RGBtoHSB(background.getRed(), background.getGreen(), background.getBlue(), null);
        return hsb[2] < 0.5f;
    }

    private static void darkScheme(RSyntaxTextArea area) {
        try (java.io.InputStream in = RSyntaxTextArea.class.getResourceAsStream(DARK_SCHEME)) {
            if (in != null) {
                org.fife.ui.rsyntaxtextarea.Theme.load(in).apply(area);
            }
        } catch (java.io.IOException unreadable) {
            // Ohne das Schema bleiben die Farben der Vorgabe; der Code ist trotzdem zu lesen.
        }
    }

    /** Das dunkle Farbschema, das RSyntaxTextArea selbst mitbringt. */
    private static final String DARK_SCHEME = "/org/fife/ui/rsyntaxtextarea/themes/dark.xml";

    private static void copy(String text) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                new StringSelection(text == null ? "" : text), null);
    }
}
