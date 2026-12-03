/**
 * Anmeldung an einer Anwendung, die ihre Benutzer über Keycloak anmeldet (OpenID Connect, Authorization Code Flow),
 * nativ über HTTP und ohne Browser: {@link com.aresstack.spaceharvester.deck.keycloak.KeycloakFormLogin} geht den Weg
 * von der Anwendung zu Keycloak und zurück. Das Paket kennt keine bestimmte Anwendung; SQL Lab (Apache Superset)
 * nutzt es als erstes.
 */
package com.aresstack.spaceharvester.deck.keycloak;
