/**
 * Handgeschriebene Formular-Rümpfe für den erzeugten Superset-Client (ADR 0051).
 *
 * <p>Die Vorlage des OpenAPI Generators für {@code java.net.http} baut Formular- und Multipart-Rümpfe mit Apache
 * HttpClient (httpmime). Der Space Harvester nutzt Apache HttpClient nicht; die Vorlage unter {@code templates/}
 * verweist deshalb auf dieses Paket. Die Klassen tragen die Namen und genau die Methoden, die der erzeugte Code
 * aufruft, und brauchen nur das JDK. Erzeugter Code liegt in {@code com.aresstack.spaceharvester.superset.client}
 * unter {@code build/generated} und nie hier.
 */
package com.aresstack.spaceharvester.superset.form;
