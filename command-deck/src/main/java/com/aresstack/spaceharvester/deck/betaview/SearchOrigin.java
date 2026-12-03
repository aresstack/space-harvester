package com.aresstack.spaceharvester.deck.betaview;

/**
 * Woher eine Trefferliste stammt: eine Auswahl ({@link SearchFilter}) oder eine gespeicherte Suche
 * ({@link SavedSearch}). Die Sitzung führt sie erneut aus, wenn beim Server inzwischen eine andere Liste gilt.
 */
public sealed interface SearchOrigin permits SearchFilter, SavedSearch {
}
