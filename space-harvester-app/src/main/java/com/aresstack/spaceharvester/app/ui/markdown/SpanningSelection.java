package com.aresstack.spaceharvester.app.ui.markdown;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.Caret;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.DefaultHighlighter;
import javax.swing.text.JTextComponent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Markieren über mehrere gerenderte Blöcke hinweg (Angelo 04.12.2026: in der Artefaktansicht ließ sich nur ein Stück
 * eines Absatzes markieren, nie mehrere Absätze oder alles).
 *
 * <p>Ursache: Die Markdown-Anzeige zeichnet jeden Absatz, jede Überschrift, jeden Listenpunkt und jeden Codeblock als
 * eigene Textkomponente ({@link FlexmarkSwingRenderer}), und eine Swing-Auswahl endet an der Grenze ihrer Komponente.
 * Diese Klasse legt sich über alle nur lesbaren Textkomponenten unter einer Wurzel: Ziehen mit der Maus über Blöcke
 * hinweg markiert vom Startpunkt bis zur Maus in allen Blöcken dazwischen, Strg+A markiert alles, Strg+C (und
 * „Kopieren“ im Kontextmenü) kopiert die ganze Markierung, Blöcke durch Leerzeilen getrennt. Bleibt die Markierung in
 * einem Block, ändert sich nichts: dann gilt die gewöhnliche Swing-Auswahl.</p>
 *
 * <p>Die Wurzel rendert ihre Blöcke neu (etwa nach einer Änderung der KI); danach ruft sie {@link #attach()} auf.</p>
 */
public final class SpanningSelection {

    /** Zwischen zwei Blöcken der Markierung. */
    static final String BLOCK_SEPARATOR = "\n\n";
    /** Zwischen zwei Punkten derselben Liste. */
    static final String LINE_SEPARATOR = "\n";
    private static final String ATTACHED = "spaceharvester.spanningSelection";
    private static final String SELECT_ALL = "spaceharvester.spanningSelection.selectAll";

    private final JComponent root;
    private final Map<JTextComponent, Object> highlights = new IdentityHashMap<>();
    private final Mouse mouse = new Mouse();
    /**
     * Bewegt der Benutzer die Schreibmarke selbst (Pfeiltasten, Umschalt+Pfeil, Klick), gilt die gemeinsame Markierung
     * nicht mehr. Beim Ziehen mit der Maus bewegt Swing die Marke des Startblocks mit; das zählt nicht.
     */
    private final javax.swing.event.CaretListener caret = event -> {
        if (!this.dragging && spanning()) {
            clear();
        }
    };
    private final Consumer<String> clipboard;
    /** Die markierten Stücke in Lesereihenfolge; leer, solange die Markierung in einem Block bleibt. */
    private final List<Part> parts = new ArrayList<>();
    private JTextComponent anchor;
    private int anchorOffset;
    private boolean dragging;
    private Runnable spanned = () -> { };

    public SpanningSelection(JComponent root) {
        this(root, SpanningSelection::systemClipboard);
    }

    /** @param clipboard wohin Kopieren den Text gibt; die App nimmt die Zwischenablage, Tests eine Liste */
    public SpanningSelection(JComponent root, Consumer<String> clipboard) {
        this.root = Objects.requireNonNull(root, "root");
        this.clipboard = Objects.requireNonNull(clipboard, "clipboard");
        bindSelectAll(root);
        // Ein Klick neben den Text (Abstand, Rand) hebt die Markierung ebenfalls auf.
        root.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                clear();
            }
        });
    }

    /** Wird gerufen, wenn eine Markierung über mehrere Blöcke fertig ist (Maus losgelassen oder Strg+A). */
    public void onSpanned(Runnable listener) {
        spanned = Objects.requireNonNull(listener, "listener");
    }

    /** Meldet alle Textkomponenten unter der Wurzel an (nach jedem Rendern); eine alte Markierung verfällt. */
    public void attach() {
        clear();
        highlights.clear();
        for (JTextComponent text : texts()) {
            if (text.getClientProperty(ATTACHED) == this) {
                continue;
            }
            text.putClientProperty(ATTACHED, this);
            text.addMouseListener(mouse);
            text.addMouseMotionListener(mouse);
            text.addCaretListener(caret);
            text.putClientProperty(com.aresstack.spaceharvester.app.ui.controls.TextContextMenu.SELECTION_TEXT,
                    (java.util.function.Supplier<String>) () -> spanning() ? text() : null);
            bindSelectAll(text);
            Action spanningCopy = new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent event) {
                    if (!copySpanning()) {
                        // Die Übertragungsaktion selbst, nie DefaultEditorKit.CopyAction: die ruft copy() und damit
                        // wieder „copy“, also diese Aktion.
                        javax.swing.TransferHandler.getCopyAction().actionPerformed(
                                new ActionEvent(text, ActionEvent.ACTION_PERFORMED, "copy"));
                    }
                }
            };
            // „copy-to-clipboard“ hängt an Strg+C, „copy“ ruft JTextComponent.copy() (Kontextmenü „Kopieren“).
            text.getActionMap().put(DefaultEditorKit.copyAction, spanningCopy);
            text.getActionMap().put("copy", spanningCopy);
        }
    }

    /** Ob gerade eine Markierung über mehrere Blöcke steht. */
    public boolean spanning() {
        return !parts.isEmpty();
    }

    /** Der markierte Text über alle Blöcke; leer ohne Markierung über mehrere Blöcke. */
    public String text() {
        StringBuilder out = new StringBuilder();
        Container lastList = null;
        for (Part part : parts) {
            String piece;
            try {
                piece = part.text.getText(part.start, part.end - part.start);
            } catch (BadLocationException outside) {
                continue;
            }
            Container list = listOf(part.text);
            if (out.length() > 0) {
                out.append(list != null && list == lastList ? LINE_SEPARATOR : BLOCK_SEPARATOR);
            }
            String marker = part.start == 0 ? marker(part.text) : null;
            if (marker != null) {
                out.append(marker).append(' ');
            }
            out.append(piece);
            lastList = list;
        }
        return out.toString();
    }

    /** Die Markierung als Zitat (ohne Quellposition), sonst {@code null}. */
    public QuoteSelection quoteSelection() {
        String selected = text();
        if (selected.isBlank()) {
            return null;
        }
        Part first = parts.get(0);
        Rectangle bounds;
        try {
            Rectangle start = first.text.modelToView(first.start);
            bounds = start == null ? new Rectangle(0, 0, first.text.getWidth(), 1) : start;
        } catch (BadLocationException outside) {
            bounds = new Rectangle(0, 0, first.text.getWidth(), 1);
        }
        return new QuoteSelection(selected, QuoteSelection.UNKNOWN_OFFSET, QuoteSelection.UNKNOWN_OFFSET, first.text,
                bounds);
    }

    /** Markiert den Text aller Blöcke (Strg+A). */
    public void selectAll() {
        List<JTextComponent> texts = texts();
        if (texts.isEmpty()) {
            return;
        }
        if (texts.size() == 1) {
            clear();
            JTextComponent only = texts.get(0);
            only.requestFocusInWindow();
            only.select(0, only.getDocument().getLength());
            return;
        }
        anchor = texts.get(0);
        anchorOffset = 0;
        JTextComponent last = texts.get(texts.size() - 1);
        span(texts, 0, last.getDocument().getLength(), texts.size() - 1);
        if (!anchor.hasFocus()) {
            anchor.requestFocusInWindow();
        }
        spanned.run();
    }

    /** Hebt eine Markierung über mehrere Blöcke auf. */
    public void clear() {
        for (Map.Entry<JTextComponent, Object> entry : highlights.entrySet()) {
            entry.getKey().getHighlighter().removeHighlight(entry.getValue());
        }
        highlights.clear();
        parts.clear();
        if (anchor != null) {
            nativeSelectionVisible(anchor, true);
        }
    }

    /** Kopiert die Markierung über mehrere Blöcke; {@code false}, wenn keine steht. */
    boolean copySpanning() {
        if (!spanning()) {
            return false;
        }
        String selected = text();
        if (!selected.isEmpty()) {
            clipboard.accept(selected);
        }
        return true;
    }

    /** Die nur lesbaren Textkomponenten unter der Wurzel in Lesereihenfolge (Tabellen und Bilder zählen nicht). */
    List<JTextComponent> texts() {
        List<JTextComponent> texts = new ArrayList<>();
        collect(root, texts);
        return texts;
    }

    private static void collect(Component component, List<JTextComponent> into) {
        if (component instanceof JTextComponent text) {
            if (!text.isEditable() && text.isVisible()) {
                into.add(text);
            }
            return;
        }
        if (component instanceof SelectableTextHost || component instanceof MermaidDiagramPanel) {
            return;
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collect(child, into);
            }
        }
    }

    /** Zieht die Markierung vom Startpunkt bis {@code point} (Koordinaten der Wurzel). */
    void extendTo(Point point) {
        if (anchor == null) {
            return;
        }
        List<JTextComponent> texts = texts();
        int anchorIndex = texts.indexOf(anchor);
        if (anchorIndex < 0) {
            return;
        }
        int focusIndex = texts.size() - 1;
        int focusOffset = texts.get(focusIndex).getDocument().getLength();
        for (int i = 0; i < texts.size(); i++) {
            JTextComponent text = texts.get(i);
            Rectangle bounds = SwingUtilities.convertRectangle(text.getParent(), text.getBounds(), root);
            if (point.y < bounds.y) {
                focusIndex = i;
                focusOffset = 0;
                break;
            }
            if (point.y < bounds.y + bounds.height) {
                focusIndex = i;
                Point inside = SwingUtilities.convertPoint(root, point, text);
                focusOffset = Math.max(0, text.viewToModel(inside));
                break;
            }
        }
        if (focusIndex == anchorIndex) {
            // In einem Block: die gewöhnliche Swing-Auswahl gilt.
            clear();
            return;
        }
        span(texts, anchorOffset, focusOffset, focusIndex);
    }

    private void span(List<JTextComponent> texts, int fromOffset, int focusOffset, int focusIndex) {
        clear();
        int anchorIndex = texts.indexOf(anchor);
        boolean forward = focusIndex > anchorIndex;
        int first = Math.min(anchorIndex, focusIndex);
        int last = Math.max(anchorIndex, focusIndex);
        for (int i = first; i <= last; i++) {
            JTextComponent text = texts.get(i);
            int length = text.getDocument().getLength();
            int start = 0;
            int end = length;
            if (i == anchorIndex) {
                start = forward ? fromOffset : 0;
                end = forward ? length : fromOffset;
            } else if (i == focusIndex) {
                start = forward ? 0 : focusOffset;
                end = forward ? focusOffset : length;
            }
            start = Math.max(0, Math.min(start, length));
            end = Math.max(start, Math.min(end, length));
            parts.add(new Part(text, start, end));
            if (end > start) {
                try {
                    highlights.put(text, text.getHighlighter().addHighlight(start, end,
                            new DefaultHighlighter.DefaultHighlightPainter(text.getSelectionColor())));
                } catch (BadLocationException outside) {
                    // Der Block hat sich gerade geändert; die nächste Mausbewegung markiert neu.
                }
            }
        }
        // Die eigene Swing-Auswahl des Startblocks zeigt nur ein Stück; sie tritt hinter die gemeinsame zurück.
        nativeSelectionVisible(anchor, false);
    }

    private static void nativeSelectionVisible(JTextComponent text, boolean visible) {
        Caret caret = text.getCaret();
        if (caret != null && (!visible || text.hasFocus())) {
            caret.setSelectionVisible(visible);
        }
    }

    private void bindSelectAll(JComponent component) {
        int shortcut = com.aresstack.spaceharvester.app.ui.controls.TextContextMenu.shortcutMask();
        KeyStroke keys = KeyStroke.getKeyStroke(KeyEvent.VK_A, shortcut);
        int condition = component instanceof JTextComponent ? JComponent.WHEN_FOCUSED
                : JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT;
        component.getInputMap(condition).put(keys, SELECT_ALL);
        Action all = new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent event) {
                selectAll();
            }
        };
        component.getActionMap().put(SELECT_ALL, all);
        if (component instanceof JTextComponent) {
            component.getActionMap().put(DefaultEditorKit.selectAllAction, all);
        }
    }

    /** Die Liste, zu der ein Listenpunkt gehört, sonst {@code null}. */
    private static Container listOf(JTextComponent text) {
        Container row = rowOf(text);
        return row == null ? null : row.getParent();
    }

    /** Das Zeichen vor einem Listenpunkt („•“, „1.“), wenn {@code text} dessen erster Block ist, sonst {@code null}. */
    private static String marker(JTextComponent text) {
        Container row = rowOf(text);
        if (row == null || !(row.getLayout() instanceof BorderLayout layout)) {
            return null;
        }
        Component west = layout.getLayoutComponent(BorderLayout.WEST);
        Component center = layout.getLayoutComponent(BorderLayout.CENTER);
        if (!(west instanceof JLabel label) || !(center instanceof Container content)
                || content.getComponentCount() == 0 || content.getComponent(0) != text) {
            return null;
        }
        return label.getText();
    }

    /** Die Zeile eines Listenpunkts (Zeichen links, Inhalt mittig), in der {@code text} steht, sonst {@code null}. */
    private static Container rowOf(JTextComponent text) {
        Container content = text.getParent();
        Container row = content == null ? null : content.getParent();
        if (row != null && row.getLayout() instanceof BorderLayout layout
                && layout.getLayoutComponent(BorderLayout.WEST) instanceof JLabel
                && layout.getLayoutComponent(BorderLayout.CENTER) == content) {
            return row;
        }
        return null;
    }

    private static void systemClipboard(String value) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(value), null);
    }

    /** Ein markiertes Stück eines Blocks. */
    private record Part(JTextComponent text, int start, int end) {
    }

    private final class Mouse extends MouseAdapter {

        @Override
        public void mousePressed(MouseEvent event) {
            if (!SwingUtilities.isLeftMouseButton(event) || !(event.getSource() instanceof JTextComponent text)) {
                return;
            }
            clear();
            anchor = text;
            anchorOffset = Math.max(0, text.viewToModel(event.getPoint()));
            dragging = true;
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            if (!dragging || event.getSource() != anchor) {
                return;
            }
            Point point = SwingUtilities.convertPoint(anchor, event.getPoint(), root);
            // Nach der eigenen Behandlung der Schreibmarke, damit die gemeinsame Markierung das letzte Wort hat.
            SwingUtilities.invokeLater(() -> extendTo(point));
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            if (!dragging || event.getSource() != anchor) {
                return;
            }
            dragging = false;
            Point point = SwingUtilities.convertPoint(anchor, event.getPoint(), root);
            SwingUtilities.invokeLater(() -> {
                extendTo(point);
                if (spanning()) {
                    spanned.run();
                }
            });
        }
    }
}
