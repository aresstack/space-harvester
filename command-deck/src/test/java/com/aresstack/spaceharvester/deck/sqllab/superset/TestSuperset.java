package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.deck.http.HttpClientFactory;
import com.aresstack.spaceharvester.deck.sqllab.SqlDatabase;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import java.io.IOException;
import java.time.Duration;
import java.util.List;

/** Verbindet die Tests mit dem nachgestellten Superset-Server. */
final class TestSuperset {

    static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final SqlDatabase WAREHOUSE = new SqlDatabase(FakeSupersetServer.WAREHOUSE,
            FakeSupersetServer.WAREHOUSE_NAME, "postgresql", false, false);
    static final SqlDatabase FLEET = new SqlDatabase(FakeSupersetServer.FLEET, FakeSupersetServer.FLEET_NAME, "trino",
            true, true);

    private TestSuperset() {
    }

    /** Ohne Anmeldung, ohne echte Wartezeit zwischen den Nachfragen. */
    static SqlLabConnection connect(FakeSupersetServer fake) throws IOException {
        return connect(fake, time -> { }, SupersetLogin.none());
    }

    static SqlLabConnection connect(FakeSupersetServer fake, SupersetExecutor.Pause pause, SupersetLogin login)
            throws IOException {
        return server(pause, login).connect(profile(fake), step -> { });
    }

    static SupersetSqlLabServer server(SupersetExecutor.Pause pause, SupersetLogin... logins) {
        return new SupersetSqlLabServer(HttpClientFactory.direct(), () -> TIMEOUT, List.of(logins), pause);
    }

    static SqlLabProfile profile(FakeSupersetServer fake) {
        return new SqlLabProfile("test", fake.address(), "");
    }
}
