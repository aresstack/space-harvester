package com.aresstack.spaceharvester.provingground.player;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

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

        assertEquals(List.of("schleifeUndEigeneMethode", "zeigtEinenFehler"),
                outcomes.stream().map(JavaTestClass.Outcome::method).toList(), "@Disabled is left out");
        assertTrue(outcomes.get(0).passed(), String.valueOf(outcomes.get(0).failure()));
        assertFalse(outcomes.get(1).passed());
        assertTrue(outcomes.get(1).failure().getMessage().contains("absichtlich falsch"));
        assertEquals(List.of("{{user.login}}@sb"), asked);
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
