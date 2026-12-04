package com.aresstack.spaceharvester.app.ui;

import com.aresstack.enterpriseai.ui.comic.bubble.ActivitySymbol;
import com.aresstack.spaceharvester.ai.AiChat;
import com.aresstack.spaceharvester.ai.AiChatException;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Einstellungen › KI › Werkzeug-Symbole (Angelo 01.12.2026): jedes gesehene Werkzeug mit seinem Symbol auf der
 * Werkzeugkarte im Chat. „Symbol wählen“ nimmt ein anderes aus der Sammlung, „Automatisch“ geht zurück zur Zuordnung
 * über den Hashwert, „Neu erzeugen“ lässt die KI ein neues Symbol zeichnen, nimmt es in die Sammlung auf und ordnet
 * es dem Werkzeug zu. Die KI arbeitet nur auf diesen Klick, gestreamt, und wird bei Fehlern mit wachsender Pause
 * wiederholt, bis es gelingt oder der Nutzer abbricht. Nur auf dem EDT.
 */
public final class ToolSymbolsPanel {

    static final String HEADING = "Werkzeug-Symbole";
    static final String INTRO = "Jedes Werkzeug zeigt im Chat sein festes Symbol. Zugeordnet wird es über einen "
            + "Hashwert des Werkzeugnamens; hier lässt es sich ändern oder neu erzeugen.";
    static final String NONE = "Noch kein Werkzeug benutzt. Werkzeuge erscheinen hier nach ihrem ersten Aufruf im Chat.";
    static final String CHOOSE = "Symbol wählen";
    static final String AUTOMATIC = "Automatisch";
    static final String GENERATE = "Neu erzeugen";
    static final String STOP = "Abbrechen";
    static final String NO_AI = "Kein KI-Dienst eingerichtet.";
    /** Größe der Symbole in der Liste und in der Auswahl, in Pixeln. */
    private static final int ICON_SIZE = 22;
    private static final int GRID_COLUMNS = 6;

    /** Wie die KI angesprochen wird; {@code null} ohne eingerichteten Dienst. */
    public record Target(AiChat chat, String model) {
    }

    private final ToolSymbols symbols;
    private final Supplier<Target> target;
    private final JPanel panel = new JPanel();
    private final Map<String, ModelRetry> running = new HashMap<>();
    private final Map<String, String> status = new HashMap<>();
    /** Die laufende KI-Anfrage je Werkzeug, damit „Abbrechen“ sie wirklich beendet. */
    private final Map<String, AiChat.Task> requests = new HashMap<>();

    public ToolSymbolsPanel(ToolSymbols symbols, Supplier<Target> target) {
        this.symbols = symbols;
        this.target = target;
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        // Schwach gehalten: Die Symbole sind app-weit und hielten sonst jedes Fenster fest.
        symbols.onChange(WeakListeners.of(this, panel -> SwingUtilities.invokeLater(panel::rebuild), symbols::forget));
        rebuild();
    }

    public JComponent component() {
        return panel;
    }

    void rebuild() {
        panel.removeAll();
        panel.add(left(Comic.hint(INTRO)));
        List<ToolSymbols.Tool> tools = symbols.tools();
        if (tools.isEmpty()) {
            panel.add(left(Comic.hint(NONE)));
        }
        for (ToolSymbols.Tool tool : tools) {
            panel.add(row(tool));
        }
        panel.revalidate();
        panel.repaint();
    }

    private JComponent row(ToolSymbols.Tool tool) {
        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.setName("toolSymbol." + tool.name());
        row.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
        JLabel icon = new JLabel(icon(symbols.painter(symbols.assigned(tool.name()))));
        icon.setToolTipText(symbols.assigned(tool.name()));
        row.add(icon, BorderLayout.WEST);

        JPanel text = new JPanel();
        text.setOpaque(false);
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        JLabel name = Comic.text(tool.name());
        name.setFont(Comic.semiBold(name.getFont().getSize2D()));
        text.add(name);
        String detail = tool.label();
        List<String> sharing = symbols.sharing(tool.name());
        if (!sharing.isEmpty()) {
            detail = (detail.isEmpty() ? "" : detail + " · ") + "Symbol geteilt mit " + String.join(", ", sharing);
        }
        if (status.containsKey(tool.name())) {
            detail = status.get(tool.name());
        }
        if (!detail.isEmpty()) {
            text.add(Comic.muted(detail));
        }
        row.add(text, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        actions.setOpaque(false);
        JButton choose = Comic.button(CHOOSE, "Ein anderes Symbol aus der Sammlung nehmen");
        choose.addActionListener(event -> showChoice(choose, tool.name()));
        actions.add(choose);
        if (symbols.chosenByUser(tool.name())) {
            JButton automatic = Comic.button(AUTOMATIC, "Wieder das Symbol aus dem Hashwert nehmen");
            automatic.addActionListener(event -> symbols.choose(tool.name(), null));
            actions.add(automatic);
        }
        boolean busy = running.containsKey(tool.name()) && running.get(tool.name()).active();
        JButton generate = Comic.button(busy ? STOP : GENERATE,
                busy ? "Das Erzeugen abbrechen" : "Die KI zeichnet ein neues Symbol für dieses Werkzeug");
        generate.addActionListener(event -> {
            if (busy) {
                stop(tool.name());
            } else {
                generate(tool);
            }
        });
        actions.add(generate);
        row.add(actions, BorderLayout.EAST);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        return row;
    }

    /** Die Sammlung als Raster; ein Klick ordnet das Symbol dem Werkzeug zu. */
    private void showChoice(JComponent anchor, String tool) {
        JPopupMenu menu = new JPopupMenu();
        List<ToolSymbols.Symbol> all = symbols.symbols();
        JPanel grid = new JPanel(new GridLayout(0, GRID_COLUMNS, 4, 4));
        grid.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        String current = symbols.assigned(tool);
        for (ToolSymbols.Symbol symbol : all) {
            JButton pick = new JButton(icon(symbols.painter(symbol.id())));
            pick.setName("toolSymbol.pick." + symbol.id());
            pick.setToolTipText(symbol.id() + (symbol.generated() ? " (erzeugt)" : ""));
            pick.setFocusPainted(false);
            pick.setSelected(symbol.id().equals(current));
            pick.addActionListener(event -> {
                menu.setVisible(false);
                symbols.choose(tool, symbol.id());
            });
            grid.add(pick);
        }
        menu.add(grid);
        menu.show(anchor, 0, anchor.getHeight());
    }

    /** Lässt die KI ein neues Symbol zeichnen; Fehler wiederholt {@link ModelRetry} mit wachsender Pause. */
    void generate(ToolSymbols.Tool tool) {
        Target current = target.get();
        if (current == null || current.chat() == null || current.model() == null) {
            status.put(tool.name(), NO_AI);
            rebuild();
            return;
        }
        List<String> avoid = new ArrayList<>();
        for (ToolSymbols.Symbol symbol : symbols.symbols()) {
            if (!symbol.generated()) {
                avoid.add(symbol.id());
            }
        }
        ModelRetry[] self = new ModelRetry[1];
        ModelRetry retry = new ModelRetry(ModelRetry.SWING, outcome -> attempt(current, tool, avoid, self[0], outcome),
                (attempt, next) -> {
                    if (running.get(tool.name()) != self[0]) {
                        return;
                    }
                    status.put(tool.name(), "Versuch " + attempt + " gescheitert, nächster in "
                            + next.toSeconds() + " s" + reason(tool.name()));
                    rebuild();
                });
        self[0] = retry;
        running.put(tool.name(), retry);
        status.put(tool.name(), "Die KI zeichnet ein Symbol …");
        retry.start();
        rebuild();
    }

    private final Map<String, String> reasons = new HashMap<>();

    private String reason(String tool) {
        String reason = reasons.get(tool);
        return reason == null ? "" : " (" + reason + ")";
    }

    void stop(String tool) {
        ModelRetry retry = running.remove(tool);
        if (retry != null) {
            retry.stop();
        }
        AiChat.Task request = requests.remove(tool);
        if (request != null) {
            request.cancel();
        }
        status.remove(tool);
        rebuild();
    }

    /**
     * Ein Versuch. Jede Rückmeldung prüft, ob {@code operation} noch die laufende Erzeugung dieses Werkzeugs ist: Eine
     * abgebrochene oder durch eine neue ersetzte Erzeugung darf nichts mehr zuordnen und nichts speichern.
     */
    private void attempt(Target current, ToolSymbols.Tool tool, List<String> avoid, ModelRetry operation,
            ModelRetry.Outcome outcome) {
        if (running.get(tool.name()) != operation) {
            return;
        }
        AiChat.Request request = new AiChat.Request(List.of(AiChat.Message.system(ToolSymbolSvg.SYSTEM),
                AiChat.Message.user(ToolSymbolSvg.prompt(tool.name(), tool.label(), avoid))), current.model(), null);
        AiChat.Task task = current.chat().stream(request, new AiChat.Listener() {
            @Override
            public void delta(String text) {
            }

            @Override
            public void completed(String text) {
                // Prüfen, probehalber zeichnen und speichern abseits des Event-Threads.
                if (!operation.active()) {
                    return;
                }
                try {
                    byte[] svg = ToolSymbolSvg.check(ToolSymbolSvg.extract(text));
                    ToolSymbols.Symbol symbol = symbols.add(svg);
                    SwingUtilities.invokeLater(() -> {
                        if (running.get(tool.name()) != operation) {
                            return;
                        }
                        running.remove(tool.name());
                        requests.remove(tool.name());
                        status.remove(tool.name());
                        reasons.remove(tool.name());
                        symbols.choose(tool.name(), symbol.id());
                        outcome.succeeded();
                        rebuild();
                    });
                } catch (IllegalArgumentException | java.io.IOException unusable) {
                    failed(unusable.getMessage());
                }
            }

            @Override
            public void failed(AiChatException error) {
                failed(error.getMessage());
            }

            @Override
            public void cancelled() {
                failed("abgebrochen");
            }

            @Override
            public void toolCalls(String text, List<AiChat.ToolCall> calls) {
                failed("unerwarteter Werkzeugaufruf");
            }

            private void failed(String why) {
                SwingUtilities.invokeLater(() -> {
                    if (running.get(tool.name()) != operation) {
                        return;
                    }
                    requests.remove(tool.name());
                    reasons.put(tool.name(), why);
                    outcome.failed(true);
                });
            }
        });
        if (task != null) {
            requests.put(tool.name(), task);
        }
    }

    /** Ein Werkzeug-Symbol als Swing-Icon, in der Schriftfarbe der Komponente. */
    static Icon icon(ActivitySymbol symbol) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D copy = (Graphics2D) g.create();
                try {
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    copy.translate(x + ICON_SIZE / 2.0, y + ICON_SIZE / 2.0);
                    symbol.paint(copy, ICON_SIZE, c == null ? Comic.TEXT : c.getForeground());
                } finally {
                    copy.dispose();
                }
            }

            @Override
            public int getIconWidth() {
                return ICON_SIZE;
            }

            @Override
            public int getIconHeight() {
                return ICON_SIZE;
            }
        };
    }

    private static JComponent left(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        return component;
    }
}
