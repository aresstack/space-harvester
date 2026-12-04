package com.aresstack.spaceharvester.app.ui.content;

import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Die Reiter, in denen die Suche ihre Suchen zeigt (ADR 0053 §4): Seit die Suche keinen eigenen Bereich mehr hat, sind es
 * Reiter der Leseansicht ({@link ReaderTabs}) neben Seiten und Artefakten. Die Suchansicht kennt nur diese drei
 * Schritte; Parken und Zeigen ihres Stands übernimmt der Reiterverwalter.
 *
 * @param <S> der gemerkte Stand einer Suche
 */
public interface SearchTabHost<S> {

    /**
     * Vor einer Suche, die der Benutzer startet: Zeigt der vordere Reiter schon eine Suche oder etwas anderes, bleibt
     * das in seinem Reiter stehen, und ein neuer Suchreiter kommt nach vorn, in dem die neue Suche läuft.
     */
    void beforeSearch();

    /**
     * Holt den Suchreiter nach vorn, dessen Stand {@code matches} erfüllt (etwa dieselbe Suche aus dem Verlauf).
     *
     * @return ob es ihn gibt; der vordere zählt mit
     */
    boolean select(Predicate<S> matches);

    /**
     * Dieselbe Suche noch einmal: Der Suchreiter, dessen Suche die Suchansicht trägt, kommt nach vorn (steht etwa eine
     * Seite vorn, läuft die Suche dort weiter, wo sie zu sehen ist).
     */
    void showShown();

    /** Der vordere Suchreiter trägt den Titel seiner Suche. */
    void titled(String title);

    /**
     * Ohne Reiterzeile (etwa eine Suchansicht allein im Test): eine einzige Suche, die jede neue ersetzt.
     *
     * @param shown der Stand der gezeigten Suche, {@code null} ohne
     */
    static <S> SearchTabHost<S> single(Supplier<S> shown) {
        return new SearchTabHost<>() {
            @Override
            public void beforeSearch() {
            }

            @Override
            public boolean select(Predicate<S> matches) {
                S current = shown.get();
                return current != null && matches.test(current);
            }

            @Override
            public void showShown() {
            }

            @Override
            public void titled(String title) {
            }
        };
    }
}
