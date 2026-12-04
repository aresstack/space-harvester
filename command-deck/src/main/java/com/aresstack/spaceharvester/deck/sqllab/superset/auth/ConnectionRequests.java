package com.aresstack.spaceharvester.deck.sqllab.superset.auth;

import com.aresstack.spaceharvester.superset.client.ApiClient;
import java.net.URI;
import java.net.http.HttpClient;

/** Der erzeugte Client für die eigenen Aufrufe einer Anmeldung, über den HTTP-Client der Verbindung. */
final class ConnectionRequests extends ApiClient {

    private final HttpClient http;

    ConnectionRequests(HttpClient http, URI server) {
        super(HttpClient.newBuilder(), ApiClient.createDefaultObjectMapper(), server.toString());
        this.http = http;
        http.connectTimeout().ifPresent(this::setReadTimeout);
    }

    /** @param userAgent die Kennung, mit der jede Anfrage auftritt (dieselbe wie beim Anmeldeweg) */
    ConnectionRequests(HttpClient http, URI server, String userAgent) {
        this(http, server);
        setRequestInterceptor(request -> request.setHeader("User-Agent", userAgent));
    }

    @Override
    public HttpClient getHttpClient() {
        return http;
    }
}
