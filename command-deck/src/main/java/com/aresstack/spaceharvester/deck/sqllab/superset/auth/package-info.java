/**
 * Anmeldeverfahren für den Superset-Adapter von SQL Lab, über dessen Erweiterungspunkt
 * {@link com.aresstack.spaceharvester.deck.sqllab.superset.SupersetAuthentication}. Nativ über den HTTP-Client der
 * Verbindung und den erzeugten Superset-Client, ohne Browser.
 *
 * <p>{@link com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerTokenAuthentication} meldet mit einem
 * Bearer-Token an, zuerst mit dem persönlichen API-Schlüssel von Apache Superset. Woher das Token kommt, sagt der
 * Port {@link com.aresstack.spaceharvester.deck.sqllab.superset.auth.BearerTokenSource}; ein weiteres Verfahren zur
 * Beschaffung des Tokens ist eine weitere Implementierung dieses Ports.
 *
 * <p>{@link com.aresstack.spaceharvester.deck.sqllab.superset.auth.KeycloakSessionAuthentication} meldet mit
 * Benutzer und Kennwort über Keycloak an und arbeitet danach mit der Cookie-Sitzung von Superset; woher die
 * Zugangsdaten kommen, sagt der Port
 * {@link com.aresstack.spaceharvester.deck.sqllab.superset.auth.LoginCredentialsSource}.
 */
package com.aresstack.spaceharvester.deck.sqllab.superset.auth;
