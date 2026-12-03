package com.aresstack.spaceharvester.deck.sqllab.superset;

import com.aresstack.spaceharvester.superset.client.ApiClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Der Zugang des erzeugten Clients zum Server: immer über den gefilterten HTTP-Client ({@link SupersetHttp}) und mit
 * dem JSON-Leser dieses Adapters ({@link SupersetJson}).
 */
final class SupersetApiClient extends ApiClient {

    private final HttpClient http;

    /**
     * @param timeout so lange darf eine Anfrage auf ihre Antwort warten
     */
    SupersetApiClient(HttpClient http, URI server, Duration timeout) {
        super(HttpClient.newBuilder(), SupersetJson.mapper(), server.toString());
        this.http = http;
        setReadTimeout(timeout);
    }

    @Override
    public HttpClient getHttpClient() {
        return http;
    }
}
