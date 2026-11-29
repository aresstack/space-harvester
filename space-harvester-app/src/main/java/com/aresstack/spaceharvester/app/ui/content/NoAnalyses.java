package com.aresstack.spaceharvester.app.ui.content;

import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;

/** Die Analysen einer Perspektive ohne offene Datei (Proving Ground, Mission Control): nur ein Hinweis. */
public final class NoAnalyses implements AnalysesSource {

    public static final String MESSAGE = "In dieser Perspektive ist keine Datei offen, auf die sich Analysen beziehen "
            + "könnten.";

    private final JLabel label = new JLabel("<html>" + MESSAGE + "</html>");
    private final JPanel foot = new JPanel();
    private final JPanel actions = new JPanel();

    public NoAnalyses() {
        label.setVerticalAlignment(JLabel.TOP);
        label.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        foot.setOpaque(false);
        actions.setOpaque(false);
    }

    @Override
    public JComponent content() {
        return label;
    }

    @Override
    public JComponent foot() {
        return foot;
    }

    @Override
    public JComponent actions() {
        return actions;
    }

    @Override
    public List<JMenuItem> menu() {
        return List.of();
    }

    @Override
    public void shown(boolean shown) {
        // Ein Hinweis rechnet nichts.
    }
}
