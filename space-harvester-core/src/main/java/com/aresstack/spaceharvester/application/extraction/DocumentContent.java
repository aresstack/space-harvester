package com.aresstack.spaceharvester.application.extraction;

import java.util.Objects;

/**
 * Liest die Bytes eines Dokumentstands für die Analyse (ADR 0035, Abschnitt 2). Der Core kennt keine Ablage: Die App
 * schließt etwa die E-Akte (WebDAV) über diesen Port an; den Text liest danach die vorhandene Extraktion. Liest nur,
 * ändert nie. Keine Methode wird auf dem Swing-Thread gerufen.
 */
public interface DocumentContent {

    /** Ohne angeschlossene Ablage: nichts lesbar. */
    DocumentContent NONE = new DocumentContent() {
        @Override
        public boolean supports(DocumentRef document) {
            return false;
        }

        @Override
        public Content read(DocumentRef document) {
            throw new UnsupportedOperationException("Keine Ablage angeschlossen");
        }
    };

    /** Ob dieser Stand gelesen werden kann (etwa: die Ablage {@link DocumentRef#origin()} ist angeschlossen). */
    boolean supports(DocumentRef document);

    /**
     * Die Bytes genau dieses Stands. Blockiert.
     *
     * @throws Exception wenn die Ablage nicht erreichbar ist, eine Anmeldung fehlt oder der Stand nicht mehr da ist
     *                   (anderes ETag); der Grund geht in die Diagnose
     */
    Content read(DocumentRef document) throws Exception;

    /**
     * Name der Ablage {@code origin} zur Anzeige, etwa „E-Akte“; leer, wenn diese Ablage sie nicht kennt. Sätze über
     * die Ablage als Ganzes nennen ihn, etwa der zur KI-Freigabe (ADR 0028: freigegeben wird die Ablage).
     */
    default String name(String origin) {
        return "";
    }

    /**
     * Gelesener Inhalt.
     *
     * @param title     Dateiname oder Titel, Hinweis auf das Format und zur Anzeige
     * @param mediaType Medientyp laut Ablage, leer wenn unbekannt
     * @param bytes      der Inhalt
     * @param recognized ob {@code bytes} die Kopie mit Textebene aus der Texterkennung ist
     *                   ({@code application.recognition.TextRecognition}), nicht das Original
     */
    record Content(String title, String mediaType, byte[] bytes, boolean recognized) {

        public Content {
            title = title == null ? "" : title;
            mediaType = mediaType == null ? "" : mediaType;
            Objects.requireNonNull(bytes, "bytes");
        }

        /** Das Original, wie die Ablage es liefert. */
        public Content(String title, String mediaType, byte[] bytes) {
            this(title, mediaType, bytes, false);
        }

        @Override
        public String toString() {
            return "Content[" + title + ", " + mediaType + ", " + bytes.length + " Bytes"
                    + (recognized ? ", erkannt" : "") + "]";
        }
    }
}
