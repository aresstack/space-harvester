package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.sqllab.SqlCatalog;
import com.aresstack.spaceharvester.deck.sqllab.SqlExecutor;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import java.net.http.HttpClient;

/**
 * Eine Verbindung zu Superset: ein HTTP-Client und eine Anmeldung, darüber zwei getrennte Zugänge. Der Katalog
 * sendet nur über {@link SupersetAccess#METADATA}, der Executor nur über {@link SupersetAccess#EXECUTION}.
 */
final class SupersetConnection implements SqlLabConnection {

    private final String label;
    private final HttpClient client;
    private final SupersetAuthentication.Session session;
    private final SqlCatalog catalog;
    private final SqlExecutor executor;

    SupersetConnection(String label, HttpClient client, SupersetAuthentication.Session session, SqlCatalog catalog,
                       SqlExecutor executor) {
        this.label = label;
        this.client = client;
        this.session = session;
        this.catalog = catalog;
        this.executor = executor;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public SqlCatalog catalog() {
        return catalog;
    }

    @Override
    public SqlExecutor executor() {
        return executor;
    }

    @Override
    public void close() {
        try {
            session.close();
        } catch (Exception ignored) {
            // Abmelden ist ein Angebot; die Verbindung endet auch ohne.
        }
        client.shutdownNow();
    }
}
