package com.aresstack.spaceharvester.app.ui.deck;

import java.util.Optional;
import javax.swing.JComponent;

/**
 * Eine zusätzliche Zeile im Formular „Neue Verbindung zu SQL Lab“, die zu einem Anmeldeverfahren gehört (etwa der
 * KeePass-Eintrag eines API-Schlüssels). Das Formular kennt kein Verfahren im Einzelnen: Es zeigt die Zeilen des
 * gewählten Verfahrens und fragt sie vor dem Verbinden. Zugangsdaten gehen nie durch das Formular; die Zeile merkt
 * sich nur, was die Anmeldekomponente später selbst liest.
 */
public interface SqlLabLoginField {

    /** Kennung des Anmeldeverfahrens, zu dem die Zeile gehört ({@code SupersetLogin.id()}). */
    String login();

    /** Bezeichnung links. */
    String label();

    /** Das Feld rechts; immer dasselbe. */
    JComponent field();

    /** Die Zeile wird gezeigt (ihr Verfahren ist gewählt): etwa Einträge laden. Auf dem EDT. */
    default void shown() {
    }

    /**
     * Vor dem Verbinden, auf dem EDT: die Wahl merken. Ein Grund verhindert das Verbinden und steht im Formular; leer
     * heißt in Ordnung.
     */
    default Optional<String> accept() {
        return Optional.empty();
    }
}
