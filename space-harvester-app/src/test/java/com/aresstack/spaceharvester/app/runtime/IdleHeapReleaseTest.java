package com.aresstack.spaceharvester.app.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Speicherrückgabe im Leerlauf (Meldung Angelo 03.12.2026: ohne Chat und ohne Aufträge stand der Prozess unverändert
 * bei 3,5 GB): Die App stellt Java beim Start so ein, dass es nicht mehr gebrauchten Arbeitsspeicher zurückgibt, ohne zu
 * überschreiben, was der Benutzer selbst gesetzt hat.
 */
class IdleHeapReleaseTest {

    /** Eine JVM mit diesen Schaltern; merkt, was gesetzt wird, in der Reihenfolge. */
    private static final class Vm {

        final Map<String, VMOption> options = new HashMap<>();
        final List<String> set = new ArrayList<>();

        Vm(boolean g1) {
            put("UseG1GC", Boolean.toString(g1), VMOption.Origin.ERGONOMIC);
            put("G1PeriodicGCInterval", "0", VMOption.Origin.DEFAULT);
            put("MinHeapFreeRatio", "40", VMOption.Origin.DEFAULT);
            put("MaxHeapFreeRatio", "70", VMOption.Origin.DEFAULT);
        }

        void put(String name, String value, VMOption.Origin origin) {
            options.put(name, new VMOption(name, value, true, origin));
        }

        HotSpotDiagnosticMXBean bean() {
            return (HotSpotDiagnosticMXBean) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {HotSpotDiagnosticMXBean.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getVMOption" -> options.get((String) args[0]);
                        case "setVMOption" -> {
                            int min = Integer.parseInt("MinHeapFreeRatio".equals(args[0]) ? (String) args[1]
                                    : options.get("MinHeapFreeRatio").getValue());
                            int max = Integer.parseInt("MaxHeapFreeRatio".equals(args[0]) ? (String) args[1]
                                    : options.get("MaxHeapFreeRatio").getValue());
                            if (min > max) {
                                // Wie die JVM: eine Untergrenze über der Obergrenze lehnt sie ab.
                                throw new IllegalArgumentException("MinHeapFreeRatio > MaxHeapFreeRatio");
                            }
                            put((String) args[0], (String) args[1], VMOption.Origin.MANAGEMENT);
                            set.add(args[0] + "=" + args[1]);
                            yield null;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }

    @Test
    void withG1AndDefaultsTheIdleCollectionAndBothFreeSharesAreSet() {
        Vm vm = new Vm(true);

        Map<String, String> set = IdleHeapRelease.apply(vm.bean());

        assertThat(vm.set).containsExactly("MinHeapFreeRatio=" + IdleHeapRelease.MIN_FREE_PERCENT,
                "MaxHeapFreeRatio=" + IdleHeapRelease.MAX_FREE_PERCENT,
                "G1PeriodicGCInterval=" + IdleHeapRelease.IDLE_COLLECTION.toMillis());
        assertThat(set).containsOnlyKeys("MinHeapFreeRatio", "MaxHeapFreeRatio", "G1PeriodicGCInterval");
    }

    @Test
    void whatTheUserSetOnTheCommandLineStays() {
        Vm vm = new Vm(true);
        vm.put("MaxHeapFreeRatio", "50", VMOption.Origin.VM_CREATION);
        vm.put("G1PeriodicGCInterval", "5000", VMOption.Origin.VM_CREATION);

        assertThat(IdleHeapRelease.apply(vm.bean())).isEmpty();
        assertThat(vm.set).isEmpty();
    }

    @Test
    void withoutG1NothingIsSet() {
        Vm vm = new Vm(false);

        assertThat(IdleHeapRelease.apply(vm.bean())).isEmpty();
        assertThat(vm.set).isEmpty();
    }

    /**
     * An der laufenden JVM der Tests: Die Schalter gibt es, und sie lassen sich zur Laufzeit setzen. Danach stehen sie
     * wieder wie vorher, damit die übrigen Tests dieser JVM unter denselben Bedingungen laufen.
     */
    @Test
    void theRunningJvmAcceptsTheSettings() {
        HotSpotDiagnosticMXBean vm = java.lang.management.ManagementFactory.getPlatformMXBean(
                HotSpotDiagnosticMXBean.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.parseBoolean(vm.getVMOption("UseG1GC").getValue()));
        // Zurück in umgekehrter Reihenfolge: erst die Obergrenze heben, dann die Untergrenze.
        List<String> restore = List.of("G1PeriodicGCInterval", "MaxHeapFreeRatio", "MinHeapFreeRatio");
        Map<String, String> before = new HashMap<>();
        restore.forEach(name -> before.put(name, vm.getVMOption(name).getValue()));
        try {
            Map<String, String> set = IdleHeapRelease.apply(vm);

            set.forEach((name, value) -> assertThat(vm.getVMOption(name).getValue()).as(name).isEqualTo(value));
            assertThat(Integer.parseInt(vm.getVMOption("MaxHeapFreeRatio").getValue()))
                    .isGreaterThanOrEqualTo(Integer.parseInt(vm.getVMOption("MinHeapFreeRatio").getValue()));
        } finally {
            restore.forEach(name -> vm.setVMOption(name, before.get(name)));
        }
    }
}
