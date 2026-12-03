package com.aresstack.spaceharvester.app.runtime;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.lang.management.ManagementFactory;
import java.time.Duration;

/**
 * Lässt Java den Arbeitsspeicher, den es nicht mehr braucht, auch in Ruhe an das Betriebssystem zurückgeben (Meldung
 * Angelo 03.12.2026: ohne laufenden Chat und ohne Aufträge stand der Prozess minutenlang bei 3,5 GB).
 *
 * <p>Die App startet ohne Speichereinstellungen ({@code java -jar}, Doppelklick). Der Standard-Speicherverwalter G1
 * vergrößert seinen Bereich unter Last bis zu einem Viertel des Arbeitsspeichers und verkleinert ihn nur während einer
 * Speicherbereinigung. Arbeitet die App weiter, geschieht das von selbst; in Ruhe läuft keine Bereinigung, und was
 * die letzte Suche belegt hat, bleibt stehen. Mit {@code G1PeriodicGCInterval} läuft nach dieser Zeit ohne Bereinigung
 * eine nebenläufige, die auch verkleinert. Nachgestellt mit Java 21 (100 MB dauerhaft belegt, danach 40 GB
 * kurzlebige Daten): ohne den Schalter stand der Prozess in Ruhe bei 3,2 GB, mit ihm bei 650 MB.
 *
 * <p>Nur dieser eine Schalter: Die Anteile freien Speichers ({@code MinHeapFreeRatio}, {@code MaxHeapFreeRatio})
 * bleiben, wie sie sind. Enger gestellt gäbe Java in Ruhe noch mehr zurück, bereinigte unter Last aber mehrfach so
 * lange (nachgestellt: 3,9 s statt 0,9 s Bereinigung bei derselben Arbeit).
 *
 * <p>Gesetzt zur Laufzeit über {@link HotSpotDiagnosticMXBean} statt beim Start, damit es für jeden Startweg gilt
 * (Doppelklick, {@code java -jar}, Neustart durch den Launcher). Was der Benutzer selbst auf der Kommandozeile gesetzt
 * hat, bleibt; mit einem anderen Speicherverwalter als G1 geschieht nichts.
 */
public final class IdleHeapRelease {

    private static final System.Logger LOG = System.getLogger(IdleHeapRelease.class.getName());

    /** So lange ohne Speicherbereinigung, dann läuft in Ruhe eine nebenläufige, die auch verkleinert. */
    static final Duration IDLE_COLLECTION = Duration.ofMinutes(1);

    private static final String G1 = "UseG1GC";
    private static final String PERIODIC = "G1PeriodicGCInterval";

    private IdleHeapRelease() {
    }

    /** Beim Start der App, vor jeder Arbeit; scheitert nie. */
    public static void install() {
        try {
            HotSpotDiagnosticMXBean vm = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            if (vm == null) {
                return;
            }
            LOG.log(System.Logger.Level.INFO, "Speicherrückgabe in Ruhe: {0}",
                    apply(vm) ? PERIODIC + "=" + IDLE_COLLECTION.toMillis() : "nichts gesetzt");
        } catch (RuntimeException | LinkageError e) {
            // Eine JVM ohne diesen Schalter läuft wie bisher.
            LOG.log(System.Logger.Level.INFO, "Speicherrückgabe in Ruhe nicht einstellbar ({0})",
                    e.getClass().getName());
        }
    }

    /**
     * Setzt den Schalter, wenn G1 läuft und er noch auf seinem Standard steht.
     *
     * @return ob er gesetzt wurde
     */
    static boolean apply(HotSpotDiagnosticMXBean vm) {
        if (!Boolean.parseBoolean(vm.getVMOption(G1).getValue())) {
            return false;
        }
        VMOption.Origin origin = vm.getVMOption(PERIODIC).getOrigin();
        if (origin != VMOption.Origin.DEFAULT && origin != VMOption.Origin.ERGONOMIC) {
            return false;
        }
        vm.setVMOption(PERIODIC, Long.toString(IDLE_COLLECTION.toMillis()));
        return true;
    }
}
