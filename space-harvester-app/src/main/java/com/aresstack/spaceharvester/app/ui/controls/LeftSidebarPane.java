package com.aresstack.spaceharvester.app.ui.controls;

import com.aresstack.enterpriseai.ui.comic.control.ComicSplitPane;
import com.aresstack.spaceharvester.app.ui.Comic;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.event.HierarchyEvent;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;

/** Reuse the existing Harvester split layout in every workspace. */
public final class LeftSidebarPane extends ComicSplitPane {
    public static final String HOST = "leftSidebar.host";
    /** Ob die Leiste über ihren Knopf zugeklappt wurde (nicht von einer Perspektive ohne Leiste weggenommen). */
    private boolean hiddenByUser;

    /** Schmaler lässt sich eine Leiste nicht ziehen. */
    public static final int MIN_WIDTH = 200;
    /**
     * Eine Höchstbreite gibt es nicht (Angelo 30.11.2026: wie breit die Leiste ist, entscheidet der Benutzer). Die
     * Teilung aus comic-controls verlangt eine obere Schranke; diese ist keine.
     */
    private static final int NO_MAX_WIDTH = Integer.MAX_VALUE;

    /** Die Breite, die der Benutzer der Leiste gegeben hat; im zu schmalen Fenster wird sie nur schmaler gezeigt. */
    private int wantedWidth;
    /** Ob die Leiste gerade nur ins Fenster eingepasst wird (das ist kein Ziehen des Benutzers). */
    private boolean fitting;
    private LeftWidthListener widthListener;

    /**
     * Die Leiste lässt sich beliebig breit ziehen; nur die Arbeitsfläche daneben behält ihre kleinste Breite
     * {@link Comic#WORKSPACE_MIN_WIDTH}, damit sie nie verschwindet.
     */
    public LeftSidebarPane(Component sidebar, Component content, int width) {
        super(stacked(sidebar), keepWorkspace(content), MIN_WIDTH, NO_MAX_WIDTH, Comic.PALETTE);
        super.setLeftWidthListener(moved -> {
            if (!fitting) {
                wantedWidth = moved;
                if (widthListener != null) {
                    widthListener.leftWidthChanged(moved);
                }
            }
        });
        stack = (AreaStack) getLeftComponent();
        primary = sidebar instanceof AreaStack ? null : sidebar;
        setBackground(Comic.SURFACE);
        ComicDivider.install(this, Comic.PALETTE);
        setPreferredLeftWidth(width);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                notifyHost();
            }
        });
    }

    @Override
    public void setLeftWidthListener(LeftWidthListener listener) {
        this.widthListener = listener;
    }

    @Override
    public void setPreferredLeftWidth(int width) {
        wantedWidth = Math.max(MIN_WIDTH, width);
        super.setPreferredLeftWidth(width);
    }

    /** Die Breite des Benutzers, auch wenn das Fenster sie gerade nur schmaler zeigen kann. */
    @Override
    public int getPreferredLeftWidth() {
        return wantedWidth;
    }

    /**
     * Zeigt die Breite des Benutzers, soweit die Arbeitsfläche daneben ihre kleinste Breite behält. Swing hält nur den
     * GEZOGENEN Trenner innerhalb der kleinsten Breiten; eine gemerkte Breite über das Fenster hinaus schöbe die
     * Arbeitsfläche aus dem Bild. Die Breite des Benutzers bleibt dabei erhalten und kommt im größeren Fenster zurück.
     */
    @Override
    public void doLayout() {
        if (!super.isLeftCollapsed() && getDividerSize() > 0 && getWidth() > 0) {
            int fit = Math.max(MIN_WIDTH, Math.min(wantedWidth, getMaximumDividerLocation()));
            if (fit != getDividerLocation()) {
                fitting = true;
                try {
                    setDividerLocation(fit);
                } finally {
                    fitting = false;
                }
            }
        }
        super.doLayout();
    }

    /** Die Arbeitsfläche neben der Leiste behält ihre kleinste Breite, so breit die Leiste auch wird. */
    private static Component keepWorkspace(Component content) {
        Dimension minimum = content.getMinimumSize();
        if (minimum.width < Comic.WORKSPACE_MIN_WIDTH) {
            content.setMinimumSize(new Dimension(Comic.WORKSPACE_MIN_WIDTH, 0));
        }
        return content;
    }

    /**
     * Jede Leiste kann neben ihrem eigentlichen Inhalt weitere Bereiche tragen (Angelo 28.11.2026: Kugeln stehen in
     * jeder Perspektive an beiden Rändern): Ihr Inhalt steht deshalb in einem {@link AreaStack}, zunächst allein.
     */
    private static AreaStack stacked(Component sidebar) {
        if (sidebar instanceof AreaStack given) {
            return given;
        }
        AreaStack stack = new AreaStack();
        stack.setOpaque(false);
        stack.add(sidebar);
        stack.show(java.util.List.of(sidebar));
        return stack;
    }

    private final AreaStack stack;
    private final Component primary;

    /** Die Bereiche der Leiste untereinander. */
    public AreaStack stack() {
        return stack;
    }

    /** Der eigentliche Inhalt der Leiste; {@code null}, wenn der Aufrufer den Stapel selbst mitgebracht hat. */
    public Component primary() {
        return primary;
    }

    /** Die Reiter der Leiste, falls ihr Inhalt welche für die Knopfleiste des Trenners hat; sonst {@code null}. */
    public SideViews views() {
        return primary instanceof SideViews views ? views : null;
    }

    /**
     * Klappt die Leiste über ihren Knopf zu. Der Trenner verschwindet dabei ganz (Angelo 28.11.2026): Ein sichtbarer
     * Trenner ließ sich weiter aufziehen, und die Leiste stand danach falsch. Wieder auf geht sie nur über den Knopf.
     */
    public void collapseByUser() {
        collapseLeft();
        hiddenByUser = true;
    }

    /** Zugeklappt, ohne dass der Mensch es wollte (eine Perspektive ohne Leiste, das Ende der Einstellungen). */
    @Override
    public void collapseLeft() {
        if (extras) {
            // Weitere Bereiche halten die Leiste offen: Zu ist dann nur ihr eigentlicher Inhalt.
            primaryHidden = true;
        } else {
            super.collapseLeft();
        }
        hiddenByUser = false;
        primaryChanged.run();
    }

    @Override
    public void openLeft() {
        primaryHidden = false;
        if (super.isLeftCollapsed() || !extras) {
            super.openLeft();
        }
        hiddenByUser = false;
        primaryChanged.run();
    }

    /** Ob der eigentliche Inhalt der Leiste zu ist; weitere Bereiche ({@link #extras}) können sie trotzdem offen halten. */
    @Override
    public boolean isLeftCollapsed() {
        return extras ? primaryHidden : super.isLeftCollapsed();
    }

    private boolean extras;
    private boolean primaryHidden;
    private Runnable primaryChanged = () -> { };

    /**
     * Ob neben dem eigentlichen Inhalt weitere Bereiche in der Leiste offen sind (Angelo 28.11.2026: Kugeln, die an
     * den linken Rand verschoben wurden, öffnen ihren Bereich in dieser Leiste). Solange es welche gibt, bleibt die
     * Leiste offen, auch wenn ihr eigentlicher Inhalt zugeklappt ist; ohne sie klappt sie dann ganz zu.
     */
    public void extras(boolean any) {
        if (extras == any) {
            return;
        }
        if (any) {
            primaryHidden = super.isLeftCollapsed();
            extras = true;
            if (primaryHidden) {
                super.openLeft();
            }
        } else {
            extras = false;
            if (primaryHidden) {
                super.collapseLeft();
            }
        }
    }

    /** Meldet, wenn der eigentliche Inhalt auf- oder zugeklappt wurde. */
    public void onPrimary(Runnable listener) {
        this.primaryChanged = listener;
    }

    public boolean hiddenByUser() {
        return hiddenByUser;
    }

    public void toggle() {
        if (isLeftCollapsed()) {
            openLeft();
        } else {
            collapseByUser();
        }
        notifyHost();
    }

    /** Keep the existing divider gesture as an alternative to the logo. */
    public void onDividerToggle(Runnable action) {
        if (getUI() instanceof javax.swing.plaf.basic.BasicSplitPaneUI basic) {
            basic.getDivider().addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent event) {
                    if (event.getClickCount() == 2) {
                        action.run();
                    }
                }
            });
        }
    }

    public LeftSidebarPane withDividerToggle() {
        onDividerToggle(this::toggle);
        return this;
    }

    private void notifyHost() {
        for (Container parent = getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof JComponent component
                    && component.getClientProperty(HOST) instanceof Runnable listener) {
                SwingUtilities.invokeLater(listener);
                return;
            }
        }
    }

    /** Find the active workspace sidebar without entering hidden cards. */
    public static LeftSidebarPane activeIn(Container root) {
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) {
                continue;
            }
            if (child instanceof LeftSidebarPane pane) {
                return pane;
            }
            if (child instanceof Container inner) {
                LeftSidebarPane found = activeIn(inner);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
