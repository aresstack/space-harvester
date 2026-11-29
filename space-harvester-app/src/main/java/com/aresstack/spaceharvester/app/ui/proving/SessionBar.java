package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.proving.ProvingGroundRuns;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.content.DictationControl;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;

import java.awt.Component;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Die Knöpfe der Testsitzung (Auftrag 3) in der Werkzeugleiste von Proving Ground, Wortlaut vom UX-Manager: Sitzung
 * starten, bestanden, nicht bestanden (das Feld fragt „Was hättest du erwartet?“), Bemerkung schreiben, Bemerkung
 * sprechen und einen Abschnitt als Testfall übernehmen. Bestanden, nicht bestanden, Bemerkung und Mikrofon sind nur
 * bedienbar, solange eine Sitzung aufnimmt; sonst ausgegraut, nicht ausgeblendet.
 *
 * <p>Das Mikrofon läuft nur nach ausdrücklichem Klick und zeigt das gefüllt wie ein gewählter Knopf. Gespeichert wird
 * nur der erkannte Text, mit der Zeit des Einschaltens als Anfang und der des Ausschaltens als Ende, beide auf der Uhr
 * der Sitzung (dieselbe wie die der Aktionen). Alles hier läuft auf dem EDT.</p>
 */
final class SessionBar {

    static final String START_TIP = "Testsitzung starten: Browser öffnen, anmelden und aufzeichnen, bis du stoppst";
    static final String PASSED_TIP = "Bestanden: Dieser Schritt hat getan, was er soll";
    static final String FAILED_TIP = "Nicht bestanden: Sagen, was du erwartet hättest";
    static final String FAILED_TITLE = "Nicht bestanden";
    static final String EXPECTED = "Was hättest du erwartet?";
    static final String REMARK_TIP = "Bemerkung zu dieser Stelle schreiben";
    static final String REMARK_TITLE = "Bemerkung";
    static final String REMARK_PLACEHOLDER = "Was fällt dir hier auf?";
    static final String MIC_OFF_TIP = "Bemerkung sprechen: Mikrofon einschalten";
    static final String MIC_ON_TIP = "Mikrofon läuft. Klicken zum Ausschalten";
    static final String CUT_TIP = "Abschnitt als Testfall übernehmen";
    /** Statuszeile beim Start: die Leiste von Playwright liegt oben mittig und kann ein Feld verdecken. */
    static final String TOOLBAR_HINT = "Liegt die Leiste von Playwright über der Seite, zieh sie am Griff links zur "
            + "Seite. Sie bleibt dann dort.";

    final IconButton start = new IconButton(Glyph.SESSION, START_TIP).compact();
    final IconButton passed = new IconButton(Glyph.ACCEPT, PASSED_TIP).compact();
    final IconButton failed = new IconButton(Glyph.CANCEL, FAILED_TIP).compact();
    final IconButton remark = new IconButton(Glyph.PENCIL, REMARK_TIP).compact();
    /** Umschalter wie die übrigen der App: eingeschaltet dunkel gefüllt mit hellem Symbol. */
    final com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton mic =
            new com.aresstack.enterpriseai.ui.comic.control.ComposerToggleButton(ComposerIcons.microphone(), null,
                    MIC_OFF_TIP);
    final IconButton cut = new IconButton(Glyph.SCISSORS, CUT_TIP).compact();

    private final Component owner;
    private final Consumer<StatusNote> status;
    private final Supplier<DictationControl> dictations;
    private DictationControl dictation;
    private ProvingGroundRuns.Session session;
    /** Die Aufnahme, solange das Mikrofon läuft; sonst null. */
    private Speech speech;

    SessionBar(Component owner, Consumer<StatusNote> status, Supplier<DictationControl> dictations) {
        this.owner = owner;
        this.status = status;
        this.dictations = dictations;
        passed.addActionListener(event -> passed());
        failed.addActionListener(event -> failed());
        remark.addActionListener(event -> remark());
        mic.addActionListener(event -> toggleMic());
        mic.setDisabledIcon(new com.aresstack.spaceharvester.app.ui.FadedIcon(mic.getIcon()));
        mic.setAccent(com.aresstack.enterpriseai.ui.comic.theme.ResearchUiPalette.SECONDARY_SURFACE);
        // so groß wie die Symbolknöpfe daneben, damit die Leiste ihre Höhe behält
        java.awt.Dimension compact = new java.awt.Dimension(IconButton.COMPACT_SIZE, IconButton.COMPACT_SIZE);
        mic.setPreferredSize(compact);
        mic.setMinimumSize(compact);
        mic.setMaximumSize(compact);
        mic.setMargin(new java.awt.Insets(0, 0, 0, 0));
        recording(null);
    }

    /** Die Knöpfe in ihrer Reihenfolge in der Werkzeugleiste. */
    List<javax.swing.AbstractButton> buttons() {
        return List.of(start, passed, failed, remark, mic, cut);
    }

    /** Die Sitzung, die jetzt aufnimmt, oder null: schaltet bestanden, nicht bestanden, Bemerkung und Mikrofon. */
    void recording(ProvingGroundRuns.Session running) {
        if (running == null && speech != null) {
            speech = null; // ohne Ende: die Erkennung schreibt nichts mehr
            dictation().cancel();
        }
        session = running;
        for (javax.swing.AbstractButton each : List.<javax.swing.AbstractButton>of(passed, failed, remark, mic)) {
            each.setEnabled(running != null);
        }
        showMic();
    }

    /** Ob gerade eine Sitzung aufnimmt. */
    boolean recording() {
        return session != null;
    }

    private void passed() {
        if (session != null) {
            session.passed();
            status.accept(StatusNote.plain("Im Protokoll: bestanden"));
        }
    }

    private void failed() {
        if (session == null) {
            return;
        }
        ProvingGroundRuns.Session asked = session;
        String expected = Dialogs.askNote(owner, FAILED_TITLE, EXPECTED, false);
        if (expected != null) {
            // die Rückmeldung gilt dem Schritt, der beim Klick zuletzt kam; das Protokoll setzt sie hinter ihn
            asked.failed(expected);
            status.accept(StatusNote.plain("Im Protokoll: nicht bestanden"));
        }
    }

    private void remark() {
        if (session == null) {
            return;
        }
        ProvingGroundRuns.Session asked = session;
        String text = Dialogs.askNote(owner, REMARK_TITLE, REMARK_PLACEHOLDER, true);
        if (text != null && !text.isBlank()) {
            asked.remark(text);
            status.accept(StatusNote.plain("Im Protokoll: Bemerkung"));
        }
    }

    private void toggleMic() {
        if (session == null) {
            return;
        }
        if (speech != null) {
            closeMic();
            return;
        }
        speech = new Speech(session, session.now());
        showMic();
        dictation().start(speech);
    }

    private void closeMic() {
        speech.closed = speech.session.now();
        speech = null;
        showMic();
        dictation().finish();
        status.accept(StatusNote.plain("Bemerkung wird erkannt …"));
    }

    /**
     * Eine Aufnahme des Mikrofons: eine Bemerkung von Ein bis Aus. Die Erkennung kann nach dem Ausschalten noch dauern;
     * Anfang und Ende stehen dann schon fest.
     */
    private final class Speech implements DictationControl.Result {
        private final ProvingGroundRuns.Session session;
        private final long opened;
        /** Wann ausgeschaltet wurde; -1, solange das Mikrofon läuft oder die Aufnahme verworfen ist. */
        private long closed = -1;

        private Speech(ProvingGroundRuns.Session session, long opened) {
            this.session = session;
            this.opened = opened;
        }

        @Override
        public void recognized(String text) {
            if (closed < 0) {
                return; // verworfen (Sitzung zu Ende), bevor ausgeschaltet wurde
            }
            if (text != null && !text.isBlank()) {
                session.spoken(opened, closed, text.strip());
                status.accept(StatusNote.plain("Im Protokoll: gesprochene Bemerkung"));
            } else {
                status.accept(StatusNote.plain("Keine Sprache erkannt"));
            }
        }

        @Override
        public void failed(String message) {
            if (speech == this) {
                speech = null;
                showMic();
            }
            status.accept(new StatusNote("Mikrofon: " + message, StatusNote.Tone.ERROR, null, null));
        }
    }

    private void showMic() {
        boolean on = speech != null;
        mic.setSelected(on);
        mic.setToolTipText(on ? MIC_ON_TIP : MIC_OFF_TIP);
        mic.getAccessibleContext().setAccessibleName(on ? MIC_ON_TIP : MIC_OFF_TIP);
        mic.repaint();
    }

    private DictationControl dictation() {
        if (dictation == null) {
            dictation = dictations.get();
        }
        return dictation;
    }
}
