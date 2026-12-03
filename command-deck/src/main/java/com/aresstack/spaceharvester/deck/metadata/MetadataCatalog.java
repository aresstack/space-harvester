package com.aresstack.spaceharvester.deck.metadata;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Port „Metadaten lesen“. Jede Methode blockiert (nie auf dem EDT) und liest nur; einen Weg, Metadaten zu ändern,
 * gibt es hier nicht. Fehler kommen als {@link MetadataException} mit Grund.
 */
public interface MetadataCatalog {

    /** Filter für die Datenbanken eines Dienstes. */
    String SERVICE = "service";
    /** Filter für die Schemata einer Datenbank. */
    String DATABASE = "database";
    /** Filter für die Tabellen eines Schemas. */
    String DATABASE_SCHEMA = "databaseSchema";

    /**
     * Eine Seite der Objekte einer Art.
     *
     * @param filters Filter, wie die REST-API von OpenMetadata sie nennt (etwa {@link #SERVICE} = FQN des Dienstes)
     * @param after   Zeiger auf die Seite ({@link MetadataPage#after()}); {@code null} für die erste
     */
    MetadataPage<MetadataAsset> list(MetadataEntityType type, Map<String, String> filters, String after)
            throws IOException;

    /** Die Datenbankdienste (oberste Ebene des Objektbrowsers). */
    default MetadataPage<MetadataAsset> databaseServices(String after) throws IOException {
        return list(MetadataEntityType.DATABASE_SERVICE, Map.of(), after);
    }

    /** Die Datenbanken eines Datenbankdienstes. */
    default MetadataPage<MetadataAsset> databases(String serviceFqn, String after) throws IOException {
        return list(MetadataEntityType.DATABASE, Map.of(SERVICE, serviceFqn), after);
    }

    /** Die Schemata einer Datenbank. */
    default MetadataPage<MetadataAsset> schemas(String databaseFqn, String after) throws IOException {
        return list(MetadataEntityType.DATABASE_SCHEMA, Map.of(DATABASE, databaseFqn), after);
    }

    /** Die Tabellen eines Schemas. */
    default MetadataPage<MetadataAsset> tables(String schemaFqn, String after) throws IOException {
        return list(MetadataEntityType.TABLE, Map.of(DATABASE_SCHEMA, schemaFqn), after);
    }

    /** Ein Objekt in Kurzform, über seinen vollqualifizierten Namen. */
    MetadataAsset asset(MetadataEntityType type, String fqn) throws IOException;

    /** Eine Tabelle mit Spalten, Beschreibungen, Tags, Verantwortlichen und Domänen. */
    MetadataTableDetails table(String fqn) throws IOException;

    /** Das ganze Objekt, wie der Server es liefert (JSON), über seinen vollqualifizierten Namen. */
    String entityJson(MetadataEntityType type, String fqn) throws IOException;

    /**
     * Die Herkunft eines Objekts (JSON: Knoten und Kanten).
     *
     * @param upstream   wie viele Stufen aufwärts (woher die Daten kommen)
     * @param downstream wie viele Stufen abwärts (wohin sie gehen)
     */
    String lineageJson(MetadataEntityType type, String fqn, int upstream, int downstream) throws IOException;

    /** Die Änderungshistorie eines Objekts (JSON), über seine Kennung ({@link MetadataAsset#id()}). */
    String versionsJson(MetadataEntityType type, String id) throws IOException;

    /** Sucht Tabellen nach Name und Beschreibung (Suche des Servers), höchstens {@code limit} Treffer. */
    List<MetadataAsset> searchTables(String text, int limit) throws IOException;
}
