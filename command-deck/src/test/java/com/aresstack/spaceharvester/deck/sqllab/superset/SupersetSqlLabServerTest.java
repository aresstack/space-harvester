package com.aresstack.spaceharvester.deck.sqllab.superset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.sqllab.SqlLabConnection;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabException;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabLogin;
import com.aresstack.spaceharvester.deck.sqllab.SqlLabProfile;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Der Adapter als Ganzes: Anmeldeverfahren anbieten, verbinden, trennen. */
class SupersetSqlLabServerTest {

    @Test
    void offersItsLoginsInTheirOrder() {
        SupersetSqlLabServer server = TestSuperset.server(time -> { }, SupersetLogin.none(),
                new SupersetLogin("token", "Mit Token", SupersetAuthentication.none()));

        assertThat(server.logins()).containsExactly(new SqlLabLogin(SupersetLogin.NONE, "Ohne Anmeldung"),
                new SqlLabLogin("token", "Mit Token"));
    }

    @Test
    void needsAtLeastOneLoginAndDistinctIds() {
        assertThatThrownBy(() -> TestSuperset.server(time -> { })).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TestSuperset.server(time -> { }, SupersetLogin.none(), SupersetLogin.none()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void usesTheLoginTheProfileNames() throws Exception {
        List<String> opened = new ArrayList<>();
        SupersetAuthentication first = (client, server) -> {
            opened.add("erstes");
            return (request, method, uri) -> { };
        };
        SupersetAuthentication second = (client, server) -> {
            opened.add("zweites");
            return (request, method, uri) -> { };
        };
        SupersetSqlLabServer server = TestSuperset.server(time -> { }, new SupersetLogin("a", "A", first),
                new SupersetLogin("b", "B", second));
        try (FakeSupersetServer fake = new FakeSupersetServer()) {
            server.connect(TestSuperset.profile(fake), step -> { }).close();
            server.connect(TestSuperset.profile(fake).withLogin("b"), step -> { }).close();

            assertThat(opened).containsExactly("erstes", "zweites");
            assertThatThrownBy(() -> server.connect(TestSuperset.profile(fake).withLogin("gibt-es-nicht"),
                    step -> { })).isInstanceOfSatisfying(SqlLabException.class,
                    e -> assertThat(e).hasMessageContaining("gibt-es-nicht"));
        }
    }

    @Test
    void closesTheSessionOfTheLoginWithTheConnection() throws Exception {
        List<String> closed = new ArrayList<>();
        SupersetAuthentication login = (client, server) -> new SupersetAuthentication.Session() {
            @Override
            public void apply(java.net.http.HttpRequest.Builder request, String method, URI uri) {
            }

            @Override
            public void close() {
                closed.add("abgemeldet");
            }
        };
        try (FakeSupersetServer fake = new FakeSupersetServer()) {
            SqlLabConnection connection = TestSuperset.connect(fake, time -> { }, new SupersetLogin("x", "X", login));
            assertThat(connection.label()).isEqualTo("test");

            connection.close();

            assertThat(closed).containsExactly("abgemeldet");
        }
    }

    @Test
    void reportsAServerThatIsNotThere() throws Exception {
        URI nowhere;
        try (FakeSupersetServer fake = new FakeSupersetServer()) {
            nowhere = fake.address();
        }
        try (SqlLabConnection connection = TestSuperset.server(time -> { }, SupersetLogin.none())
                .connect(new SqlLabProfile("fort", nowhere, ""), step -> { })) {
            assertThatThrownBy(() -> connection.catalog().databases())
                    .isInstanceOfSatisfying(SqlLabException.class, e -> {
                        assertThat(e.reason()).isEqualTo(SqlLabException.Reason.UNREACHABLE);
                        assertThat(e).hasMessageStartingWith("Datenbankverbindungen lesen: Server nicht erreichbar");
                    });
        }
    }
}
