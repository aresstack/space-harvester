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
 * Speicherrückgabe in Ruhe (Meldung Angelo 03.12.2026: ohne Chat und ohne Aufträge stand der Prozess minutenlang bei
 * 3,5 GB): Die App stellt Java beim Start so ein, dass es nicht mehr gebrauchten Arbeitsspeicher auch in Ruhe
 * zurückgibt, ohne zu überschreiben, was der Benutzer selbst gesetzt hat.
 */
class IdleHeapReleaseTest {

    private static final String PERIODIC = "G1PeriodicGCInterval";

    /** Eine JVM mit diesen Schaltern; merkt, was gesetzt wird. */
    private static final class Vm {

        final Map<String, VMOption> options = new HashMap<>();
        final List<String> set = new ArrayList<>();

        Vm(boolean g1) {
            put("UseG1GC", Boolean.toString(g1), VMOption.Origin.ERGONOMIC);
            put(PERIODIC, "0", VMOption.Origin.DEFAULT);
        }

        void put(String name, String value, VMOption.Origin origin) {
            options.put(name, new VMOption(name, value, true, origin));
        }

        HotSpotDiagnosticMXBean bean() {
            return (HotSpotDiagnosticMXBean) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {HotSpotDiagnosticMXBean.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "getVMOption" -> options.get((String) args[0]);
                        case "setVMOption" -> {
                            put((String) args[0], (String) args[1], VMOption.Origin.MANAGEMENT);
                            set.add(args[0] + "=" + args[1]);
                            yield null;
                        }
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }

    @Test
    void withG1AndTheDefaultTheIdleCollectionIsSetAndNothingElse() {
        Vm vm = new Vm(true);

        assertThat(IdleHeapRelease.apply(vm.bean())).isTrue();
        assertThat(vm.set).containsExactly(PERIODIC + "=" + IdleHeapRelease.IDLE_COLLECTION.toMillis());
    }

    @Test
    void whatTheUserSetOnTheCommandLineStays() {
        Vm vm = new Vm(true);
        vm.put(PERIODIC, "5000", VMOption.Origin.VM_CREATION);

        assertThat(IdleHeapRelease.apply(vm.bean())).isFalse();
        assertThat(vm.set).isEmpty();
    }

    @Test
    void withoutG1NothingIsSet() {
        Vm vm = new Vm(false);

        assertThat(IdleHeapRelease.apply(vm.bean())).isFalse();
        assertThat(vm.set).isEmpty();
    }

    /**
     * An der laufenden JVM der Tests: Den Schalter gibt es, und er lässt sich zur Laufzeit setzen. Danach steht er
     * wieder wie vorher, damit die übrigen Tests dieser JVM unter denselben Bedingungen laufen.
     */
    @Test
    void theRunningJvmAcceptsTheSetting() {
        HotSpotDiagnosticMXBean vm = java.lang.management.ManagementFactory.getPlatformMXBean(
                HotSpotDiagnosticMXBean.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.parseBoolean(vm.getVMOption("UseG1GC").getValue()));
        String before = vm.getVMOption(PERIODIC).getValue();
        try {
            if (IdleHeapRelease.apply(vm)) {
                assertThat(vm.getVMOption(PERIODIC).getValue())
                        .isEqualTo(Long.toString(IdleHeapRelease.IDLE_COLLECTION.toMillis()));
            }
        } finally {
            vm.setVMOption(PERIODIC, before);
        }
    }
}
