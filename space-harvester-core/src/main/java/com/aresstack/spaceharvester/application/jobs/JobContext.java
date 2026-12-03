package com.aresstack.spaceharvester.application.jobs;

/**
 * Sicht eines laufenden Auftrags auf seinen Job: Zähler melden und an sicheren Stellen
 * {@link #checkpoint()} aufrufen, damit Abbruch und Laufzeitgrenze greifen. Threadsicher.
 */
public interface JobContext {

    String jobId();

    /** Auslösender Client oder {@code null} für interne Aufträge ({@link JobStatus#owner()}). */
    default String owner() {
        return null;
    }

    /**
     * Kehrt zurück, solange der Auftrag weiterlaufen darf.
     *
     * @throws JobCancelledException wenn ein Abbruch angefordert wurde
     * @throws JobFailedException    mit Code {@code TIMEOUT}, wenn die Laufzeitgrenze überschritten ist
     */
    void checkpoint();

    boolean cancelRequested();

    void discovered(long pages);

    void processed(long pages);

    void written(long pages);

    void failed(long pages);

    /**
     * Meldet die Phase, in der der Auftrag jetzt arbeitet; ein Wechsel erscheint als Diagnoseereignis, spätere
     * Ereignisse und ein Scheitern tragen sie ({@link JobEvent}). Ohne Diagnose wirkungslos.
     *
     * @param component Komponente, etwa {@code Exports}
     * @param phase     Phase für Menschen, etwa {@code Einlesen}; enthält keine Seiten-IDs oder Titel
     */
    default void phase(String component, String phase) {
    }

    /**
     * Hält ein Diagnoseereignis fest; Auftrag, Zeit, Nummer und Phase ergänzt die Ausführung, Texte werden maskiert.
     * Ohne Diagnose wirkungslos. Ereignisse sieht nur der Auftraggeber; sie nennen also nichts, was er nicht lesen
     * darf.
     */
    default void record(JobEvent.Draft event) {
    }

    /**
     * Nennt den Titel der Startseite eines Auftrags mit Startseite ({@link JobStatus#rootTitle()}), sobald der Auftrag
     * sie gelesen hat; nur aufrufen, wenn der Auftraggeber die Seite lesen darf. Ohne Startseite wirkungslos.
     */
    default void rootTitle(String title) {
    }

    /**
     * Nennt den Bereich eines Auftrags, sobald er ihn kennt ({@link JobArea}), etwa die Spaces der Seiten, die ein Teil
     * der KI-Aufbereitung rechnet (Angelo 30.11.2026: „Space“ stand leer). Die Angabe ersetzt einen beim Anlegen
     * gesetzten Bereich; {@code null} oder leer lässt ihn, wie er ist. Ohne Diagnose wirkungslos.
     */
    default void area(String area) {
    }

    /**
     * Meldet, dass das Ergebnis unvollständig ist, obwohl der Auftrag regulär endet ({@link JobStatus#incomplete()}),
     * etwa weil Seiten oder Bilder fehlen. Ohne Wirkung außerhalb eines Auftrags.
     */
    default void incomplete() {
    }

    /**
     * Beendet die Vorbereitung eines Downloads ({@link JobType#download()}): gibt den Platz für Vorbereitungen frei,
     * steht als „Vorbereitet“ und wartet, bis ein Download-Platz frei ist ({@link Jobs#parallelDownloads()}; bei 0
     * beliebig lange). Danach gilt die Laufzeitgrenze ab jetzt. Ohne Wirkung außerhalb eines Downloads und beim zweiten
     * Aufruf.
     *
     * @throws JobCancelledException wenn währenddessen Abbruch oder Anhalten angefordert wird
     */
    default void awaitDownloadSlot() {
    }

    /**
     * Steht als „Wartet auf Netzverbindung“ ({@link JobStage#OFFLINE}), solange {@code waiting}: Der Auftrag läuft
     * weiter und wartet selbst, bis das Netz zurück ist ({@code NetworkState}), statt Elemente scheitern zu lassen.
     * Ohne Wirkung außerhalb eines laufenden Auftrags und während eines Download-Abschnitts.
     */
    default void awaitingNetwork(boolean waiting) {
    }

    /**
     * Hält den eigenen Auftrag an, statt die übrigen Seiten oder Dateien als Fehler zu zählen, etwa wenn die Anmeldung
     * fehlt oder die Quelle nicht erreichbar ist. Der Auftrag endet als {@link JobState#PAUSED} mit {@code reason};
     * was er geladen hat, bleibt, und Fortsetzen macht dort weiter.
     *
     * @throws JobCancelledException immer; der Aufrufer lässt sie durch
     */
    default void pause(PauseReason reason) {
        throw new JobCancelledException(jobId());
    }

    /**
     * Ruft {@code listener} einmal auf, sobald Abbruch oder Anhalten angefordert ist oder die Arbeit abgekoppelt wird,
     * sofort, wenn das schon geschehen ist; für Arbeit, die an einer Sperre wartet statt im Takt zu prüfen (ADR 0027).
     * Der Aufruf kommt aus dem Thread, der anfordert, und darf nicht blockieren. Außerhalb eines Auftrags ohne Wirkung.
     *
     * @return hebt die Anmeldung auf
     */
    default AutoCloseable whenStopRequested(Runnable listener) {
        return () -> { };
    }
}
