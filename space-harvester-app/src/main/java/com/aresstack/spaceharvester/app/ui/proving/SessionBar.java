package com.aresstack.spaceharvester.app.ui.proving;

import com.aresstack.enterpriseai.ui.comic.paint.ComposerIcons;
import com.aresstack.spaceharvester.app.proving.ProvingGroundRuns;
import com.aresstack.spaceharvester.app.ui.Dialogs;
import com.aresstack.spaceharvester.app.ui.Glyph;
import com.aresstack.spaceharvester.app.ui.IconButton;
import com.aresstack.spaceharvester.app.ui.content.DictationControl;
import com.aresstack.spaceharvester.app.ui.controls.StatusNote;
import com.aresstack.spaceharvester.provingground.session.SpeechTime;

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
 * <p>Das Mikrofon läuft nur nach ausdrücklichem Klick und zeigt das gefüllt wie ein gewählter Knopf; es darf die ganze
 * Sitzung anbleiben. Jeder fertig erkannte Abschnitt wird sofort eine Bemerkung mit seinem Anfang und Ende auf der Uhr
 * der Sitzung (dieselbe wie die der Aktionen). Gespeichert wird nur der Text, kein Ton. Endet die Sitzung bei laufendem
 * Mikrofon, wird der Rest noch erkannt und geschrieben, bevor sie endet. Ohne Spracheingabe ist das Mikrofon aus und
 * nennt den Grund. Alles hier läuft auf dem EDT.</p>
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
    /** Öffnet den Gherkin-Vorschlag, den der Chat aus einer Sitzung macht (ADR 0050, Schritt 8). */
    static final String PROPOSAL_TIP = GherkinProposalPanel.TITLE;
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
    final IconButton proposal = new IconButton(Glyph.SPARKLE, PROPOSAL_TIP).compact();

    private final Component owner;
    private final Consumer<StatusNote> status;
    private final Supplier<DictationControl> dictations;
    private DictationControl dictation;
    private ProvingGroundRuns.Session session;
    /** Die Aufnahme, solange das Mikrofon läuft; sonst null. */
    private Speech speech;
    /** Die ausgeschaltete Aufnahme, deren Erkennung noch läuft; sonst null. */
    private Speech recognizing;
    /**
     * Getippter Text, den die endende Sitzung nicht mehr angenommen hat; er steht beim nächsten Öffnen des Felds wieder
     * drin, damit nichts Geschriebenes verloren geht (UX-Manager 29.11.2026). Sonst null.
     */
    private String unsavedFailed;
    private String unsavedRemark;
    /** Ob die Aufnahme endet ({@link #stopping()}) und die Sitzung nur noch auf die Erkennung wartet. */
    private boolean ending;

    /** Fragt nach einem Text wie {@link Dialogs#askNote}; im Test ersetzbar. */
    interface NoteAsker {
        String ask(Component owner, String title, String placeholder, boolean required, String current);
    }

    /** Fragt Ja oder Nein wie {@link Dialogs#confirm}; im Test ersetzbar. */
    interface Confirmer {
        boolean confirm(Component owner, String title, String question);
    }

    NoteAsker asker = Dialogs::askNote;
    Confirmer confirmer = Dialogs::confirm;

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
        return List.of(start, passed, failed, remark, mic, cut, proposal);
    }

    /** Die Sitzung, die jetzt aufnimmt, oder null: schaltet bestanden, nicht bestanden, Bemerkung und Mikrofon. */
    void recording(ProvingGroundRuns.Session running) {
        if (running == null && speech != null) {
            closeMic(); // der Rest wird noch erkannt und geschrieben
        }
        session = running;
        if (running == null) {
            ending = false;
        }
        for (javax.swing.AbstractButton each : List.<javax.swing.AbstractButton>of(passed, failed, remark)) {
            each.setEnabled(running != null);
        }
        showMic();
    }

    /**
     * Die Aufnahme endet (■ oder Browser geschlossen): Ein laufendes Mikrofon schließt, der Rest wird erkannt und
     * geschrieben; die Sitzung wartet darauf ({@link ProvingGroundRuns.Session#hearing()}).
     */
    void stopping() {
        ending = true;
        if (speech != null) {
            closeMic();
        }
        if (recognizing != null) {
            status.accept(StatusNote.plain(SPEECH_PENDING));
        }
    }

    /** Ob die Aufnahme beendet ist und die Sitzung nur noch auf die Erkennung des Gesprochenen wartet. */
    boolean speechPending() {
        return ending && recognizing != null;
    }

    /**
     * ■, während {@link #SPEECH_PENDING} gilt (Architekt 29.11.2026, H): nach Rückfrage wird der noch nicht erkannte
     * Rest verworfen und die Sitzung endet. Kein Zeitlimit; ohne Ja wartet sie weiter. Gibt zurück, ob verworfen wurde.
     */
    boolean discardPendingSpeech() {
        if (!speechPending() || !confirmer.confirm(owner, DISCARD_TITLE, DISCARD_QUESTION)) {
            return false;
        }
        Speech rest = recognizing;
        if (!speechPending()) {
            return false; // während der Frage fertig geworden: nichts zu verwerfen
        }
        rest.done = true;
        recognizing = null;
        dictation().cancel(); // die Aufnahme wird nicht aufbewahrt: ihre Dateien weg
        rest.session.heard();
        status.accept(StatusNote.plain(DISCARDED));
        showMic();
        return true;
    }

    /** Ob gerade eine Sitzung aufnimmt. */
    boolean recording() {
        return session != null;
    }

    private void passed() {
        if (session != null) {
            written(session.passed(), "Im Protokoll: bestanden");
        }
    }

    private void failed() {
        if (session == null) {
            return;
        }
        ProvingGroundRuns.Session asked = session;
        long clicked = asked.now(); // die Rückmeldung gilt dem Klick, nicht dem Ende des Tippens
        String expected = unsavedFailed;
        while (true) {
            expected = asker.ask(owner, FAILED_TITLE, EXPECTED, false, expected);
            if (expected == null) {
                return; // abgebrochen: ein nicht angenommener Text bleibt fürs nächste Öffnen
            }
            boolean accepted = asked.failed(clicked, expected);
            unsavedFailed = accepted || expected.isBlank() ? null : expected;
            written(accepted, "Im Protokoll: nicht bestanden");
            if (accepted || expected.isBlank()) {
                return;
            }
            // nicht angenommen: das Feld bleibt mit dem Text offen, zum Kopieren (UX-Manager 29.11.2026, H)
        }
    }

    private void remark() {
        if (session == null) {
            return;
        }
        ProvingGroundRuns.Session asked = session;
        long clicked = asked.now();
        String text = unsavedRemark;
        while (true) {
            text = asker.ask(owner, REMARK_TITLE, REMARK_PLACEHOLDER, true, text);
            if (text == null || text.isBlank()) {
                return;
            }
            boolean accepted = asked.remark(clicked, text);
            unsavedRemark = accepted ? null : text;
            written(accepted, "Im Protokoll: Bemerkung");
            if (accepted) {
                return;
            }
            // nicht angenommen: das Feld bleibt mit dem Text offen, zum Kopieren (UX-Manager 29.11.2026, H)
        }
    }

    private void toggleMic() {
        if (speech != null) {
            closeMic();
            status.accept(StatusNote.plain("Bemerkung wird erkannt …"));
            return;
        }
        if (session == null || recognizing != null) {
            showMic();
            return;
        }
        speech = new Speech(session, session.now());
        session.hearing();
        showMic();
        dictation().startSegments(speech);
    }

    private void closeMic() {
        recognizing = speech;
        speech.closed = speech.session.now();
        speech = null;
        showMic();
        dictation().finish();
    }

    /**
     * Eine Aufnahme des Mikrofons. Jeder Abschnitt, den die Erkennung fertig meldet, wird sofort eine eigene Bemerkung
     * mit seinem Anfang und Ende, umgerechnet auf die Uhr der Sitzung ({@link SpeechTime} ab dem Einschalten). Ohne
     * Abschnitte (eine Spracheingabe ohne Zeiten) wird der ganze Text eine Bemerkung von Ein bis Aus. Danach darf die
     * Sitzung enden ({@link ProvingGroundRuns.Session#heard()}).
     */
    private final class Speech implements DictationControl.Result {
        private final ProvingGroundRuns.Session session;
        private final SpeechTime time;
        private final long opened;
        /** Wann ausgeschaltet wurde; -1, solange das Mikrofon läuft. */
        private long closed = -1;
        private int segments;
        private boolean done;

        private Speech(ProvingGroundRuns.Session session, long opened) {
            this.session = session;
            this.opened = opened;
            this.time = new SpeechTime(opened);
        }

        @Override
        public void segment(long startMillis, long endMillis, String text) {
            if (done) {
                return;
            }
            segments++;
            written(session.spoken(time.at(startMillis), time.at(endMillis), text), SPOKEN);
        }

        @Override
        public void recognized(String text) {
            if (done) {
                return;
            }
            if (segments == 0 && text != null && !text.isBlank()) {
                segments++;
                written(session.spoken(opened, closed >= 0 ? closed : session.now(), text.strip()), SPOKEN);
            } else if (segments == 0) {
                status.accept(StatusNote.plain("Keine Sprache erkannt"));
            }
            finished();
        }

        @Override
        public void failed(String message) {
            if (done) {
                return;
            }
            if (speech == this) {
                speech = null;
            }
            status.accept(new StatusNote("Mikrofon: " + message, StatusNote.Tone.ERROR, null, null));
            finished();
            // die Aufnahme zum Wiederholen der Erkennung wird nicht aufbewahrt: ihre Dateien weg
            dictation().cancel();
        }

        private void finished() {
            done = true;
            if (recognizing == this) {
                recognizing = null;
            }
            session.heard();
            showMic();
        }
    }

    /** Text auf dem Mikrofon, solange es nicht bedienbar ist, weil die Spracheingabe fehlt (danach ihr Grund). */
    static final String MIC_UNAVAILABLE = "Bemerkung sprechen geht gerade nicht: ";
    /** Statuszeile je erkanntem Abschnitt. */
    static final String SPOKEN = "Gesprochene Bemerkung steht im Protokoll.";
    /** Statuszeile, solange der Rest des Gesprochenen nach dem Ende erkannt wird. */
    static final String SPEECH_PENDING = "Gesprochenes wird noch erkannt. Die Sitzung endet danach.";
    /** Tooltip von ■, solange {@link #SPEECH_PENDING} gilt. */
    static final String DISCARD_TIP = "Beenden und den Rest des Gesprochenen verwerfen";
    static final String DISCARD_TITLE = "Gesprochenes verwerfen";
    static final String DISCARD_QUESTION = "Gesprochenes wird noch erkannt. Jetzt beenden und den Rest verwerfen?";
    /** Statuszeile, nachdem der Rest verworfen wurde. */
    static final String DISCARDED = "Der Rest des Gesprochenen wurde verworfen. Die Sitzung endet.";
    /** Tooltip, solange die letzte Aufnahme erkannt wird. */
    static final String MIC_BUSY_TIP = "Bemerkung wird erkannt. Danach kannst du wieder sprechen.";

    /** Statuszeile, wenn ein Eintrag nicht mehr angenommen wurde, weil die Sitzung schon endet. */
    static final String SESSION_ENDED = "Die Sitzung ist schon beendet. Deine Eingabe steht nicht im Protokoll.";

    /** Meldet {@code done}, wenn der Eintrag angenommen wurde, sonst dass die Sitzung beendet ist. */
    private void written(boolean accepted, String done) {
        status.accept(accepted ? StatusNote.plain(done)
                : new StatusNote(SESSION_ENDED, StatusNote.Tone.WARNING, null, null));
    }

    private void showMic() {
        boolean on = speech != null;
        boolean available = session == null || dictation().isAvailable();
        String tip = on ? MIC_ON_TIP : !available ? MIC_UNAVAILABLE + dictation().unavailableReason()
                : recognizing != null && session != null ? MIC_BUSY_TIP : MIC_OFF_TIP;
        mic.setEnabled(on || session != null && available && recognizing == null);
        mic.setSelected(on);
        mic.setToolTipText(tip);
        mic.getAccessibleContext().setAccessibleName(tip);
        mic.repaint();
    }

    private DictationControl dictation() {
        if (dictation == null) {
            dictation = dictations.get();
        }
        return dictation;
    }
}
