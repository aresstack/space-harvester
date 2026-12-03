package com.aresstack.spaceharvester.app.runtime;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lässt Java den Arbeitsspeicher, den es nicht mehr braucht, an das Betriebssystem zurückgeben (Angelo 03.12.2026:
 * ohne laufenden Chat und ohne Aufträge stand der Prozess unverändert bei 3,5 GB).
 *
 * <p>Die App startet ohne Speichereinstellungen ({@code java -jar}, Doppelklick). Der Standard-Speicherverwalter G1
 * vergrößert seinen Bereich dann unter Last bis zu einem Viertel des Arbeitsspeichers und verkleinert ihn nur während
 * einer Speicherbereinigung. Ohne Last läuft keine: Was eine Suche kurz belegt hat, blieb dem Prozess, bis er endet,
 * auch wenn intern längst fast alles frei war. Nachgestellt mit Java 21: 100 MB dauerhaft belegt, danach 40 GB
 * kurzlebige Daten; ohne diese Einstellungen stand der Prozess im Leerlauf bei 3,2 GB, mit ihnen nach der ersten
 * Leerlauf-Bereinigung bei 250 MB.
 *
 * <p>Gesetzt zur Laufzeit über {@link HotSpotDiagnosticMXBean} statt beim Start, damit es für jeden Startweg gilt
 * (Doppelklick, {@code java -jar}, Neustart durch den Launcher). Was der Benutzer selbst auf der Kommandozeile gesetzt
 * hat, bleibt; mit einem anderen Speicherverwalter als G1 geschieht nichts.
 */
public final class IdleHeapRelease {

    private static final System.Logger LOG = System.getLogger(IdleHeapRelease.class.getName());

    /** So lange ohne Speicherbereinigung, dann läuft im Leerlauf eine nebenläufige, die auch verkleinert. */
    static final Duration IDLE_COLLECTION = Duration.ofMinutes(1);
    /** Nach einer Bereinigung bleibt mindestens dieser Anteil des Bereichs frei (Prozent). */
    static final int MIN_FREE_PERCENT = 10;
    /** Ist nach einer Bereinigung mehr als dieser Anteil frei, gibt Java den Überschuss zurück (Prozent). */
    static final int MAX_FREE_PERCENT = 30;

    private static final String G1 = "UseG1GC";
    private static final String PERIODIC = "G1PeriodicGCInterval";
    private static final String MIN_FREE = "MinHeapFreeRatio";
    private static final String MAX_FREE = "MaxHeapFreeRatio";

    private IdleHeapRelease() {
    }

    /** Beim Start der App, vor jeder Arbeit; scheitert nie. */
    public static void install() {
        try {
            HotSpotDiagnosticMXBean vm = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            if (vm == null) {
                return;
            }
            Map<String, String> set = apply(vm);
            LOG.log(System.Logger.Level.INFO, "Speicherrückgabe im Leerlauf: {0}",
                    set.isEmpty() ? "nichts gesetzt" : set);
        } catch (RuntimeException | LinkageError e) {
            // Eine JVM ohne diese Schalter läuft wie bisher.
            LOG.log(System.Logger.Level.INFO, "Speicherrückgabe im Leerlauf nicht einstellbar ({0})",
                    e.getClass().getName());
        }
    }

    /**
     * Setzt die Schalter, die noch auf ihrem Standard stehen.
     *
     * @return was gesetzt wurde, Schalter und Wert; leer ohne G1 oder wenn der Benutzer alles selbst gesetzt hat
     */
    static Map<String, String> apply(HotSpotDiagnosticMXBean vm) {
        Map<String, String> set = new LinkedHashMap<>();
        if (!Boolean.parseBoolean(vm.getVMOption(G1).getValue())) {
            return set;
        }
        // Erst die Untergrenze senken, dann die Obergrenze: Java lehnt eine Obergrenze unter der Untergrenze ab, und
        // der Standard der Untergrenze liegt über der neuen Obergrenze.
        Map<String, String> wanted = new LinkedHashMap<>();
        wanted.put(MIN_FREE, Integer.toString(MIN_FREE_PERCENT));
        wanted.put(MAX_FREE, Integer.toString(MAX_FREE_PERCENT));
        wanted.put(PERIODIC, Long.toString(IDLE_COLLECTION.toMillis()));
        boolean ratiosUntouched = isDefault(vm, MIN_FREE) && isDefault(vm, MAX_FREE);
        for (Map.Entry<String, String> entry : wanted.entrySet()) {
            String name = entry.getKey();
            // Die beiden Anteile gehören zusammen: Hat der Benutzer einen gesetzt, bleiben beide, wie sie sind.
            boolean mine = PERIODIC.equals(name) ? isDefault(vm, name) : ratiosUntouched;
            if (mine) {
                vm.setVMOption(name, entry.getValue());
                set.put(name, entry.getValue());
            }
        }
        return set;
    }

    private static boolean isDefault(HotSpotDiagnosticMXBean vm, String name) {
        VMOption.Origin origin = vm.getVMOption(name).getOrigin();
        return origin == VMOption.Origin.DEFAULT || origin == VMOption.Origin.ERGONOMIC;
    }
}
