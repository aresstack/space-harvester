package com.aresstack.spaceharvester.provingground.player;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A test class written by hand runs in the app like JUnit would call it; compiler errors keep their line. */
class JavaTestClassTest {

    private static final String HAND_WRITTEN = """
            package beispiel;

            import org.junit.jupiter.api.*;

            public class VonHandTest {

              public static java.util.function.BiFunction<String, String, String> values;
              public static java.util.List<String> log = new java.util.ArrayList<>();

              @BeforeEach
              void vorher() {
                log.add("vorher");
              }

              @Test
              void schleifeUndEigeneMethode() {
                int summe = 0;
                for (int i = 1; i <= 4; i++) {
                  summe += doppelt(i);
                }
                Assertions.assertEquals(20, summe);
                Assertions.assertEquals("Erika", values.apply("{{user.login}}", "sb"));
                log.add("getestet");
              }

              @Test
              void zeigtEinenFehler() {
                Assertions.assertEquals(1, 2, "absichtlich falsch");
              }

              @Test
              @Disabled
              void ausgeschaltet() {
                throw new IllegalStateException("läuft nie");
              }

              private int doppelt(int wert) {
                return wert * 2;
              }
            }
            """;

    @Test
    void aClassWrittenByHandWithALoopAndAnOwnMethodRunsWithTheValuesHandedIn() throws Throwable {
        List<String> asked = new ArrayList<>();
        List<JavaTestClass.Outcome> outcomes = JavaTestClass.run(HAND_WRITTEN, new JUnitExport.Hooks((text, user) -> {
            asked.add(text + "@" + user);
            return "Erika";
        }, null, null));

        Map<String, JavaTestClass.Outcome> byName = byName(outcomes);
        assertEquals(java.util.Set.of("schleifeUndEigeneMethode", "zeigtEinenFehler", "ausgeschaltet"),
                byName.keySet());
        assertTrue(byName.get("schleifeUndEigeneMethode").passed(),
                String.valueOf(byName.get("schleifeUndEigeneMethode").failure()));
        assertEquals(JavaTestClass.Result.FAILED, byName.get("zeigtEinenFehler").result());
        assertTrue(byName.get("zeigtEinenFehler").failure().getMessage().contains("absichtlich falsch"));
        assertEquals(JavaTestClass.Result.SKIPPED, byName.get("ausgeschaltet").result(),
                "@Disabled is reported as skipped, not left out");
        assertEquals(List.of("{{user.login}}@sb"), asked);
    }

    /**
     * What the former own loop did not know (Nachtrag 1b, B): a parameterized test, a nested class, a @BeforeEach
     * inherited from a base class and a failed assumption run as JUnit runs them.
     */
    private static final String JUNIT_FEATURES = """
            package beispiel;

            import org.junit.jupiter.api.*;
            import org.junit.jupiter.params.ParameterizedTest;
            import org.junit.jupiter.params.provider.ValueSource;

            abstract class Grundlage {
              protected int vorbereitet;

              @BeforeEach
              void geerbtVorher() {
                vorbereitet = 41;
              }
            }

            public class MehrJUnitTest extends Grundlage {

              @Test
              void nutztDieGeerbteVorbereitung() {
                Assertions.assertEquals(42, vorbereitet + 1);
              }

              @ParameterizedTest
              @ValueSource(ints = {1, 2, 3})
              void istPositiv(int zahl) {
                Assertions.assertTrue(zahl > 0);
                Assertions.assertEquals(41, vorbereitet);
              }

              @Test
              void nurUnterBedingung() {
                Assumptions.assumeTrue(false, "Bedingung nicht erfüllt");
              }

              @Nested
              class Innen {
                @Test
                void laeuftAuch() {
                  Assertions.assertEquals(41, vorbereitet);
                }
              }
            }
            """;

    @Test
    void parameterizedNestedInheritedAndAssumptionsRunAsJUnitRunsThem() throws Throwable {
        List<JavaTestClass.Outcome> outcomes = JavaTestClass.run(JUNIT_FEATURES,
                new JUnitExport.Hooks(null, null, null));
        Map<String, JavaTestClass.Outcome> byName = byName(outcomes);
        String all = outcomes.toString();
        assertTrue(byName.get("nutztDieGeerbteVorbereitung").passed(), all);
        assertEquals(3, outcomes.stream().filter(outcome -> outcome.method().startsWith("istPositiv"
                + JavaTestClass.NAME_SEPARATOR) && outcome.passed()).count(), all);
        assertTrue(byName.get("Innen" + JavaTestClass.NAME_SEPARATOR + "laeuftAuch").passed(), all);
        JavaTestClass.Outcome assumption = byName.get("nurUnterBedingung");
        assertEquals(JavaTestClass.Result.ABORTED, assumption.result(), all);
        assertTrue(assumption.reason().contains("Bedingung nicht erfüllt"), all);
        assertEquals(6, outcomes.size(), all);
    }

    /** The screenshot comparison is handed in like the values, with JDK types only (Nachtrag 1b, C). */
    @Test
    void theScreenshotComparisonIsHandedInWithTheBrowserAndRunsOnlyWhenSet() throws Throwable {
        String source = """
                import org.junit.jupiter.api.*;
                public class BildTest {
                  public static java.util.function.Function<String, java.util.function.BiConsumer<String,
                      java.util.function.Supplier<byte[]>>> screenshots;
                  private static final String BROWSER = "chromium";
                  @Test
                  void vergleicht() {
                    if (screenshots != null) {
                      screenshots.apply(BROWSER).accept("start", () -> new byte[] {7});
                    }
                  }
                }
                """;
        List<String> compared = new ArrayList<>();
        List<JavaTestClass.Outcome> outcomes = JavaTestClass.run(source, new JUnitExport.Hooks(null, null, null,
                browser -> (name, shot) -> compared.add(browser + ":" + name + ":" + shot.get()[0])));
        assertTrue(outcomes.get(0).passed(), outcomes.toString());
        assertEquals(List.of("chromium:start:7"), compared);

        List<JavaTestClass.Outcome> without = JavaTestClass.run(source, new JUnitExport.Hooks(null, null, null));
        assertTrue(without.get(0).passed(), "without the field no comparison runs: " + without);
    }

    private static Map<String, JavaTestClass.Outcome> byName(List<JavaTestClass.Outcome> outcomes) {
        Map<String, JavaTestClass.Outcome> byName = new java.util.LinkedHashMap<>();
        outcomes.forEach(outcome -> byName.put(outcome.method(), outcome));
        return byName;
    }

    @Test
    void theClassNameComesFromPackageAndPublicClass() {
        assertEquals("beispiel.VonHandTest", JavaTestClass.className(HAND_WRITTEN));
        assertEquals("Ohne", JavaTestClass.className("import x.y;\npublic final class Ohne {}"));
        assertNull(JavaTestClass.className("class Versteckt {}"));
    }

    @Test
    void compilerErrorsNameTheirLine() {
        String broken = """
                import org.junit.jupiter.api.Test;
                public class KaputtTest {
                  @Test
                  void test() {
                    int x = "kein int";
                  }
                }
                """;
        List<InMemoryCompiler.Error> errors = JavaTestClass.check(broken);
        assertEquals(1, errors.size(), errors.toString());
        assertEquals(5, errors.get(0).line());
        JavaSource.CompileFailure failure = assertThrows(JavaSource.CompileFailure.class,
                () -> JavaTestClass.run(broken, new JUnitExport.Hooks(null, null, null)));
        assertTrue(failure.getMessage().contains("Zeile 5"), failure.getMessage());
        assertTrue(JavaTestClass.check(HAND_WRITTEN).isEmpty());
    }

    @Test
    void aClassWithoutTestMethodsSaysSo() {
        IllegalStateException none = assertThrows(IllegalStateException.class,
                () -> JavaTestClass.run("public class LeerTest {}", new JUnitExport.Hooks(null, null, null)));
        assertTrue(none.getMessage().contains("@Test"), none.getMessage());
    }
}
