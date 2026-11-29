package com.aresstack.spaceharvester.mainframe.reading;

import com.aresstack.spaceharvester.mainframe.outline.SourceLanguage;

import java.util.List;

/**
 * Ein Programmtext, gelesen als Darstellung seiner Fachlogik (Angelo 28.11.2026): die deklarierten Datenobjekte mit
 * den Zeilen, in denen sie gesetzt und gelesen werden, die Wörter, aus denen die Bezeichner gebaut sind, und die
 * Entscheidungen, Fallunterscheidungen, Wiederholungen und Berechnungen, die die Fachregeln tragen. Statisch und
 * lexikalisch: keine Laufzeit-, Pfad- oder Vollständigkeitsaussage.
 *
 * @param language    die Sprache, mit der gelesen wurde
 * @param dataObjects die deklarierten Datenobjekte in der Reihenfolge ihrer Deklaration
 * @param words       die Wortbestandteile der Bezeichner, die häufigsten zuerst
 * @param rules       die Fachregeln in der Reihenfolge des Programmtexts, benannte Zustände zuerst
 */
public record ProgramReading(SourceLanguage language, List<DataObject> dataObjects, List<Word> words,
                             List<Rule> rules) {

    public ProgramReading {
        dataObjects = List.copyOf(dataObjects);
        words = List.copyOf(words);
        rules = List.copyOf(rules);
    }

    /** Ein Ergebnis ohne Inhalt für eine Sprache, die keine Programmanalyse hat. */
    public static ProgramReading empty(SourceLanguage language) {
        return new ProgramReading(language, List.of(), List.of(), List.of());
    }

    public boolean isEmpty() {
        return dataObjects.isEmpty() && words.isEmpty() && rules.isEmpty();
    }

    /**
     * Ein deklariertes Datenobjekt.
     *
     * @param name   der Name, wie deklariert
     * @param area   wo es deklariert ist (WORKING-STORAGE SECTION, LOCAL, PARAMETER …)
     * @param level  die Stufennummer
     * @param format PIC bzw. Natural-Format, bei einem View dessen DDM
     * @param value  Anfangswert, Konstante oder Wert eines benannten Zustands
     * @param parent der Name der übergeordneten Gruppe, leer auf oberster Stufe
     * @param line   die Zeile der Deklaration, {@code 0} wenn sie in einem Copybook steht
     * @param writes die Zeilen, in denen es gesetzt wird
     * @param reads  die Zeilen, in denen es gelesen wird
     */
    public record DataObject(String name, String area, String level, String format, String value, String parent,
                             int line, List<Integer> writes, List<Integer> reads) {
        public DataObject {
            writes = List.copyOf(writes);
            reads = List.copyOf(reads);
        }
    }

    /**
     * Ein Wortbestandteil von Bezeichnern, etwa „KUNDE“ aus KUNDEN-NR und #KUNDE-STATUS.
     *
     * @param word        der Bestandteil in Großbuchstaben
     * @param occurrences wie oft Bezeichner mit diesem Bestandteil im Ablaufteil vorkommen
     * @param identifiers die Bezeichner, die ihn enthalten
     */
    public record Word(String word, int occurrences, List<String> identifiers) {
        public Word {
            identifiers = List.copyOf(identifiers);
        }
    }

    /** Was für eine Fachregel eine Stelle trägt. */
    public enum RuleKind {
        STATE("Benannter Zustand"),
        DECISION("Entscheidung"),
        CASE("Fallunterscheidung"),
        BRANCH("Fall"),
        LOOP("Wiederholung"),
        CALCULATION("Berechnung");

        private final String label;

        RuleKind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * Eine Stelle, die eine Fachregel trägt.
     *
     * @param line      die Zeile im Programmtext, {@code 0} für einen Zustand aus einem Copybook
     * @param kind      die Art der Regel
     * @param statement die Anweisung bzw. Bedingung, wie sie im Text steht
     * @param meaning   dieselbe Stelle mit aufgelösten benannten Zuständen (88-Stufen: Name (Feld = Wert))
     * @param objects   die beteiligten Datenobjekte
     */
    public record Rule(int line, RuleKind kind, String statement, String meaning, List<String> objects) {
        public Rule {
            objects = List.copyOf(objects);
        }
    }
}
