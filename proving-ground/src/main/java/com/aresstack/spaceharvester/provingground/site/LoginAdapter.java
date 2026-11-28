package com.aresstack.spaceharvester.provingground.site;

/**
 * Which way the website's login adapter is made (ADR 0050 section 6). All three end as Java on Playwright's
 * {@code Page}, compiled at run time.
 *
 * @param kind          the way
 * @param fields        the form's fields ({@link Kind#FIELDS})
 * @param recordedIn    the directory of the test project with the recorded test case ({@link Kind#RECORDED})
 * @param recordedCase  the recorded test case as {@code <suite>/<case>} ({@link Kind#RECORDED})
 * @param javaFile      the file of the own Java class in the library's directory ({@link Kind#JAVA})
 */
public record LoginAdapter(Kind kind, LoginFields fields, String recordedIn, String recordedCase, String javaFile) {

    public enum Kind {
        /** No login: the context runs without one, as before. */
        NONE("Keiner"),
        /** Fill user name, password and one-time code into fields, then submit. */
        FIELDS("Über Felder"),
        /** Play a recorded test case such as "Anmelden". */
        RECORDED("Aufgenommener Testfall"),
        /** An own class implementing {@link LoginStrategy}. */
        JAVA("Eigenes Java");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public static final LoginAdapter NONE = new LoginAdapter(Kind.NONE, null, null, null, null);

    public LoginAdapter {
        kind = kind == null ? Kind.NONE : kind;
        fields = fields == null ? LoginFields.DEFAULTS : fields;
        recordedIn = blankToNull(recordedIn);
        recordedCase = blankToNull(recordedCase);
        javaFile = blankToNull(javaFile);
    }

    public LoginAdapter withKind(Kind value) {
        return new LoginAdapter(value, fields, recordedIn, recordedCase, javaFile);
    }

    public LoginAdapter withFields(LoginFields value) {
        return new LoginAdapter(kind, value, recordedIn, recordedCase, javaFile);
    }

    public LoginAdapter withRecorded(String projectDirectory, String reference) {
        return new LoginAdapter(kind, fields, projectDirectory, reference, javaFile);
    }

    public LoginAdapter withJavaFile(String value) {
        return new LoginAdapter(kind, fields, recordedIn, recordedCase, value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
