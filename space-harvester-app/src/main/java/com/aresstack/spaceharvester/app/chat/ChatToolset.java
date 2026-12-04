package com.aresstack.spaceharvester.app.chat;

import com.aresstack.spaceharvester.ai.AiChat;
import java.util.List;

/**
 * Die Werkzeuge, die der eine globale Chat für eine Frage bekommt (ADR 0033, #1151): Je nach Perspektive und Bereich
 * sind es andere – im Space Harvester die Wissenswerkzeuge des gewählten Bereichs, im Command Deck die des
 * Maskenassistenten. Festgelegt beim Senden, gültig für diese eine Frage.
 */
public interface ChatToolset {

    /** Die Definitionen für die Anfrage. */
    List<AiChat.Tool> definitions();

    /** Führt einen Aufruf aus; das Ergebnis ist immer Text für das Modell, nie eine Ausnahme. */
    String run(AiChat.ToolCall call);

    /** Kurz, was der Aufruf tut, für die Statuszeile; ohne Argumente des Modells. */
    String describe(AiChat.ToolCall call);

    /** Describe the current semantic view independently of its rendered component tree. */
    default String viewContext() { return ""; }

    /** Identify the selected text for safe reuse of a captured snapshot. */
    default String viewIdentity() { return ""; }

    /** Pass the selected model before offering tools. */
    default void modelSelected(String model) {}

    /**
     * Die Dokumente des Chats (Schreibumgebung), bevor die Frage beginnt; ohne Schreibumgebung kommt nichts. Werkzeuge,
     * deren Ausgabe auf ein Dokument des Chats verweisen soll (etwa die BetaView-Typenliste), merken es sich.
     */
    default void documents(com.aresstack.spaceharvester.app.chat.artifact.DocumentChatTools writing) {}

    /**
     * Was nach dem Stand der Werkzeuge in dieser Frage noch offen ist (etwa ungelesene Beispiele einer Erkundung), als
     * Hinweis für das Modell; leer, wenn nichts offen ist. Will das Modell vorher antworten, bekommt es den Hinweis.
     */
    default String unfinished() { return ""; }

    /** Bricht laufende Arbeit ab (Stopp im Chat). */
    default void cancel() {
    }

    /**
     * Die Frage ist zu Ende: nach der letzten Antwort, nach einem Fehler und nach Stopp, genau einmal je Frage. Werkzeuge
     * räumen hier auf, was sie für die Frage beim Server angelegt haben (BetaView: der eigene Reiter, ADR 0054). Darf
     * nicht blockieren.
     */
    default void questionEnded() {
    }
}
