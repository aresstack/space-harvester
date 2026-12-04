package com.aresstack.spaceharvester.deck.betaview;

import java.util.Objects;

/**
 * Eine Trefferliste mit ihrer Herkunft, wie {@link BetaViewSession#search} und {@link BetaViewSession#run} sie
 * liefern. Treffer gehen beim Server über ihre Nummer in der zuletzt gesuchten Liste; geöffnet wird darum immer über
 * diese Liste und eine ihrer Zeilen ({@link BetaViewSession#open(Hits, ResultTable.Row)}), nie über die rohe Aktion.
 *
 * <p>Gleichheit ist Identität: Zwei Suchen mit derselben Auswahl sind zwei Listen. Gilt beim Server eine andere als
 * diese, sucht die Sitzung sie vor dem Öffnen erneut.
 */
public final class Hits {

    private final ResultTable table;
    private final SearchOrigin origin;

    Hits(ResultTable table, SearchOrigin origin) {
        this.table = Objects.requireNonNull(table, "table");
        this.origin = Objects.requireNonNull(origin, "origin");
    }

    /** Spalten und Zeilen, wie der Server sie lieferte. */
    public ResultTable table() {
        return table;
    }

    /** Die Suche, aus der die Liste stammt. */
    public SearchOrigin origin() {
        return origin;
    }
}
