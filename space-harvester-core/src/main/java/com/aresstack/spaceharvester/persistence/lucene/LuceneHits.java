package com.aresstack.spaceharvester.persistence.lucene;

import java.io.IOException;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;

/**
 * Alle Treffer einer Abfrage, mit Kosten nach Trefferzahl (Angelo 01.12.2026, die Chat-Suche belegte 4–5 GB und viel
 * CPU). {@code searcher.search(query, Integer.MAX_VALUE)} begrenzt Lucene nur auf die Dokumentzahl des Index und legt
 * dafür einen Heap über alle Dokumente an, auch für drei Treffer: gemessen bei 1,66 Mio. Dokumenten in der
 * Anreicherungsablage 13 MB je Abfrage, im Werkzeuglauf des Chats rund 26 GB in gut zwei Minuten. Hier wird zuerst
 * gezählt und dann genau so viele Treffer gesammelt, auf demselben Searcher und damit demselben Stand.
 */
final class LuceneHits {

    private static final ScoreDoc[] NONE = new ScoreDoc[0];

    private LuceneHits() {
    }

    /** Alle Treffer in der Reihenfolge von {@link IndexSearcher#search(Query, int)}; leer ohne Treffer. */
    static ScoreDoc[] all(IndexSearcher searcher, Query query) throws IOException {
        int count = searcher.count(query);
        return count == 0 ? NONE : searcher.search(query, count).scoreDocs;
    }
}
