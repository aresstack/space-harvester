package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.model.TestCase;

/**
 * How a run logs in at its website: the detection of the login page and the adapter, either as Java
 * ({@code strategy}: fields or own class) or as the recorded test case played by the run itself ({@code recorded}).
 * {@code alsoWhenOpened}: log in also when a page opens the login page directly, without a redirect ("Anmeldung
 * testen", whose address from KeePass may be the login page itself); tests log in only after a redirect, so a test
 * that opens the login page on purpose keeps doing its own login.
 */
public record SiteLogin(LoginDetection detection, LoginStrategy strategy, TestCase recorded, boolean alsoWhenOpened) {

    public SiteLogin {
        detection = detection == null ? LoginDetection.DEFAULTS : detection;
        if (strategy == null && recorded == null) {
            throw new IllegalArgumentException("Anmeldung ohne Adapter");
        }
    }

    public SiteLogin(LoginDetection detection, LoginStrategy strategy, TestCase recorded) {
        this(detection, strategy, recorded, false);
    }
}
