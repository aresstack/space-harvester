package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.model.TestCase;

/**
 * How a run logs in at its website: the detection of the login page and the adapter, either as Java
 * ({@code strategy}: fields or own class) or as the recorded test case played by the run itself ({@code recorded}).
 */
public record SiteLogin(LoginDetection detection, LoginStrategy strategy, TestCase recorded) {

    public SiteLogin {
        detection = detection == null ? LoginDetection.DEFAULTS : detection;
        if (strategy == null && recorded == null) {
            throw new IllegalArgumentException("Anmeldung ohne Adapter");
        }
    }
}
