package com.aresstack.spaceharvester.app.ui.content;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.ui.Comic;
import com.aresstack.spaceharvester.app.ui.controls.ClosableTab;
import com.aresstack.spaceharvester.app.ui.controls.WrapLayout;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Die Export-Reiter im Reiter „Export“ (Entwurf UX 27.11.2026): schließbare Reiter über der Export-Fläche der Auswahl
 * links. Ein Klick auf einen Knopf der Ausgabe öffnet einen eigenen Reiter für Auswahl und Auftrag, der stehen bleibt.
 * Die Reiterzeile erscheint erst, wenn ein Reiter offen ist; die Knöpfe unten ({@link #footBar}) richten sich nach dem
 * gewählten Reiter.
 *
 * <p>Artefakte stehen hier nicht mehr: Sie sind Reiter der Leseansicht wie Seiten (ADR 0053 §2, {@link ArtifactPage}).
 */
final class ArtifactTabs {

    static final String CLOSE_EXPORT = "Reiter schließen; der Auftrag läuft weiter (auch Mittelklick)";
    static final String NEW_EXPORT = "Export";
    private static final String PAGE = "seite";
    private static final String EXPORT = "export";

    private final JPanel root = new JPanel(new BorderLayout());
    private final JPanel strip = new JPanel(new BorderLayout());
    // Umbrechend mit mitwachsender Höhe, damit bei vielen oder langen Reitern keiner abgeschnitten wird.
    private final JPanel pills = new JPanel(new WrapLayout(FlowLayout.LEFT, 4, 4));
    /** Export-Reiter der Sitzung, je Kennung; sie gehören keinem Chat und bleiben beim Chatwechsel. */
    private final Map<String, ExportTab> exports = new LinkedHashMap<>();
    private final java.util.function.Supplier<ExportPanel> exportPanels;
    private int nextExport = 1;
    private String selectedExport;
    /** Meldet einen Wechsel des gewählten Reiters, damit die untere Leiste folgt. */
    private Runnable selectionChanged = () -> { };
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JPanel exportSlot = new JPanel(new BorderLayout());
    /** Zeigt die Export-Ansicht, wenn ein Export-Reiter geöffnet wird. */
    private Runnable reveal = () -> { };
    private final ButtonGroup group = new ButtonGroup();

    private record ExportTab(ClosableTab pill, ExportPanel panel) {
    }

    /**
     * @param page         die Export-Fläche der Auswahl links, solange kein Export-Reiter gewählt ist
     * @param exportPanels eine neue Export-Fläche für einen Export-Reiter; {@code null} ohne Export-Reiter
     */
    ArtifactTabs(JComponent page, java.util.function.Supplier<ExportPanel> exportPanels) {
        this.exportPanels = exportPanels;
        pills.setOpaque(false);
        strip.add(pills, BorderLayout.CENTER);
        strip.setOpaque(true);
        strip.setBackground(Comic.SURFACE);
        strip.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Comic.LINE));
        strip.setVisible(false);
        exportSlot.setOpaque(false);
        center.setOpaque(false);
        center.add(page, PAGE);
        center.add(exportSlot, EXPORT);
        root.setOpaque(false);
        root.add(strip, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
    }

    JComponent component() {
        return root;
    }

    /** Was beim Öffnen eines Export-Reiters die Export-Ansicht nach vorn holt. */
    void reveal(Runnable reveal) {
        this.reveal = reveal == null ? () -> { } : reveal;
    }

    /** Meldet jeden Wechsel des gewählten Reiters (für die untere Leiste). */
    void onSelectionChanged(Runnable changed) {
        selectionChanged = changed == null ? () -> { } : changed;
    }

    /**
     * Die Knöpfe für die untere Leiste: beim Export-Reiter die Knöpfe seiner Fläche; {@code null} ohne gewählten Reiter
     * (dann die Knöpfe der Export-Fläche der Auswahl links).
     */
    JComponent footBar() {
        ExportTab tab = selectedExport == null ? null : exports.get(selectedExport);
        return tab == null ? null : tab.panel().formatBar();
    }

    /**
     * Öffnet einen Export-Reiter für {@code selection} und startet darin {@code key} (Format oder Export aus der
     * Quelle); ohne {@code key} („Neuer Export“) nur den Reiter. Der Reiter bleibt bei dieser Auswahl stehen.
     */
    void openExport(ExportPanel.Selection selection, String key) {
        ExportPanel panel = exportPanels == null || selection == null ? null : exportPanels.get();
        if (panel == null) {
            return;
        }
        String id = "E" + nextExport++;
        String title = (selection.title() == null || selection.title().isBlank() ? NEW_EXPORT : selection.title())
                + (key == null ? "" : " · " + ExportPanel.exportTitle(key));
        ClosableTab pill = new ClosableTab(ComposerIcons.export(), title, title, CLOSE_EXPORT, () -> closeExport(id));
        pill.addActionListener(event -> selectExport(id));
        exports.put(id, new ExportTab(pill, panel));
        group.add(pill);
        pills.add(pill);
        panel.selection(selection);
        refreshStrip();
        selectExport(id);
        reveal.run();
        panel.startWhenShown(key);
    }

    /** Für Tests: die offenen Export-Reiter. */
    List<String> exportIds() {
        return new ArrayList<>(exports.keySet());
    }

    /** Für Tests: die Fläche des gewählten Export-Reiters, sonst {@code null}. */
    ExportPanel selectedExport() {
        ExportTab tab = selectedExport == null ? null : exports.get(selectedExport);
        return tab == null ? null : tab.panel();
    }

    private void selectExport(String id) {
        ExportTab tab = exports.get(id);
        if (tab == null) {
            return;
        }
        selectedExport = id;
        tab.pill().setSelected(true);
        exportSlot.removeAll();
        exportSlot.add(tab.panel(), BorderLayout.CENTER);
        exportSlot.revalidate();
        exportSlot.repaint();
        cards.show(center, EXPORT);
        selectionChanged.run();
    }

    /** Schließt einen Export-Reiter; sein Auftrag läuft weiter, keine Datei wird gelöscht. */
    private void closeExport(String id) {
        ExportTab tab = exports.remove(id);
        if (tab == null) {
            return;
        }
        tab.panel().dispose();
        group.remove(tab.pill());
        pills.remove(tab.pill());
        refreshStrip();
        if (id.equals(selectedExport)) {
            showPage();
        }
    }

    /** Die Export-Fläche der Auswahl kommt zurück (der Benutzer hat links etwas gewählt); die Reiter bleiben stehen. */
    void showPage() {
        selectedExport = null;
        group.clearSelection();
        exportSlot.removeAll();
        cards.show(center, PAGE);
        selectionChanged.run();
    }

    private void refreshStrip() {
        strip.setVisible(!exports.isEmpty());
        strip.revalidate();
        strip.repaint();
    }
}
