package com.aresstack.spaceharvester.deck.metadata.openmetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aresstack.spaceharvester.deck.metadata.MetadataEntityType;
import com.aresstack.spaceharvester.deck.metadata.MetadataException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openmetadata.sdk.network.HttpMethod;

/**
 * Technische Sperre gegen Änderungen: Was nicht GET ist, verlässt das Programm nicht, auch wenn ein Dienst des SDK
 * es verlangt (anlegen, ändern, löschen).
 */
class ReadOnlyTest {

    private final FakeOpenMetadataServer fake = new FakeOpenMetadataServer();
    private final OpenMetadataHttp http = new OpenMetadataHttp(HttpClient.newHttpClient(), fake.address(),
            () -> Duration.ofSeconds(5), request -> { });

    @AfterEach
    void stop() {
        fake.close();
    }

    @ParameterizedTest
    @EnumSource(value = HttpMethod.class, names = "GET", mode = EnumSource.Mode.EXCLUDE)
    void nothingButGetLeavesTheProgram(HttpMethod method) {
        assertThatThrownBy(() -> http.executeForString(method, "/v1/tables", "{}"))
                .isInstanceOf(OpenMetadataHttp.ReadOnlyRefusal.class);
        assertThat(fake.requests()).isEmpty();
    }

    @Test
    void sdkServicesCannotDeleteOrChangeThroughTheAdapter() {
        SdkServices services = new SdkServices(http);
        assertThatThrownBy(() -> services.of(MetadataEntityType.TABLE).delete(FakeOpenMetadataServer.ITEMS_ID))
                .isInstanceOf(OpenMetadataHttp.ReadOnlyRefusal.class);
        assertThatThrownBy(() -> services.of(MetadataEntityType.GLOSSARY).deleteByName("Lagerbegriffe"))
                .isInstanceOf(OpenMetadataHttp.ReadOnlyRefusal.class);
        assertThat(fake.requests()).isEmpty();
        assertThat(OpenMetadataErrors.of(new OpenMetadataHttp.ReadOnlyRefusal("DELETE /v1/tables")).reason())
                .isEqualTo(MetadataException.Reason.NOT_ALLOWED);
    }

    @Test
    void onlyPathsBelowTheApiOfTheOwnServer() {
        assertThatThrownBy(() -> http.address("//fremd.example/v1/tables", null))
                .isInstanceOf(OpenMetadataHttp.ReadOnlyRefusal.class);
        assertThatThrownBy(() -> http.address("/v1/../../admin", null))
                .isInstanceOf(OpenMetadataHttp.ReadOnlyRefusal.class);
        assertThat(http.address("/v1/tables", null).toString())
                .isEqualTo(fake.address() + "/api/v1/tables");
    }
}
