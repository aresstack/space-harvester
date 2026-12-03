package com.aresstack.spaceharvester.deck.sqllab;

import java.util.List;

/**
 * Eine Seite der Dataset-Liste.
 *
 * @param datasets die Datasets dieser Seite, nach Namen
 * @param total    wie viele Datasets es zum Suchwort insgesamt gibt
 */
public record SqlDatasetPage(List<SqlDataset> datasets, int total) {

    public SqlDatasetPage {
        datasets = List.copyOf(datasets);
    }
}
