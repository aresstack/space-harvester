package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.compile.InMemoryCompiler;
import com.aresstack.spaceharvester.provingground.compile.JavaSource;

import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * Own login adapters as Java (ADR 0050 section 6, third way): a public class implementing {@link LoginStrategy},
 * compiled at run time by the one compiler, so a new adapter needs no new build. The source is the website's
 * {@code .java} file in the library.
 */
public final class LoginAdapters {

    /** What an own adapter is called in compile messages. */
    public static final String WHAT = "Anmelde-Adapter";

    /** What adapter code uses directly; their JARs make the compiler's class path. */
    static final List<Class<?>> ANCHORS = List.of(com.microsoft.playwright.Page.class,
            com.microsoft.playwright.options.AriaRole.class,
            com.microsoft.playwright.assertions.PlaywrightAssertions.class, LoginStrategy.class);

    private LoginAdapters() {
    }

    /** A new adapter class named {@code className} that logs in over the default fields (to start from). */
    public static String template(String className) {
        return """
                import com.microsoft.playwright.Page;
                import com.aresstack.spaceharvester.provingground.site.LoginStrategy;
                import com.aresstack.spaceharvester.provingground.site.LoginUser;

                /** Meldet an der Webseite an: Benutzer, Passwort und Einmalcode kommen aus KeePass (user). */
                public class %s implements LoginStrategy {

                    @Override
                    public void performLogin(Page page, LoginUser user) {
                        page.locator("%s").waitFor();
                        page.fill("%s", user.login());
                        page.fill("%s", user.password());
                        if (user.hasOtp()) {
                            page.fill("%s", user.otp());
                        }
                        page.click("%s");
                    }
                }
                """.formatted(className, LoginFields.DEFAULT_USERNAME, LoginFields.DEFAULT_USERNAME,
                LoginFields.DEFAULT_PASSWORD, LoginFields.DEFAULT_OTP, LoginFields.DEFAULT_SUBMIT);
    }

    /** The compile errors of {@code source} with their lines (empty when it compiles to an adapter). */
    public static List<InMemoryCompiler.Error> check(String source) {
        try {
            compile(source);
            return List.of();
        } catch (JavaSource.CompileFailure failure) {
            return failure.errors().isEmpty() ? List.of(new InMemoryCompiler.Error(0, failure.getMessage()))
                    : failure.errors();
        }
    }

    /**
     * The adapter of {@code source}: compiled and created with its no-argument constructor.
     *
     * @throws JavaSource.CompileFailure when it does not compile or is no {@link LoginStrategy}
     */
    public static LoginStrategy compile(String source) {
        Class<?> type = JavaSource.compile(WHAT, source, LoginAdapters.class.getClassLoader(), ANCHORS);
        if (!LoginStrategy.class.isAssignableFrom(type)) {
            throw new JavaSource.CompileFailure(WHAT, "Die Klasse " + type.getSimpleName()
                    + " implementiert LoginStrategy nicht", List.of());
        }
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return (LoginStrategy) constructor.newInstance();
        } catch (NoSuchMethodException none) {
            throw new JavaSource.CompileFailure(WHAT, "Die Klasse " + type.getSimpleName()
                    + " braucht einen Konstruktor ohne Parameter", List.of());
        } catch (InvocationTargetException failed) {
            throw new IllegalStateException(WHAT + " " + type.getSimpleName() + ": "
                    + failed.getCause().getMessage(), failed.getCause());
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException(WHAT + " " + type.getSimpleName() + ": " + failed.getMessage(), failed);
        }
    }
}
