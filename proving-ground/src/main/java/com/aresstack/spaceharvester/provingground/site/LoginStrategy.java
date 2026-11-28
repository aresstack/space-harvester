package com.aresstack.spaceharvester.provingground.site;

import com.microsoft.playwright.Page;

/**
 * A login adapter (moved from WD4J's {@code tools.LoginStrategy}, ADR 0050 section 6): logs {@code user} in on
 * {@code page}, which shows the website's login page. Every way to an adapter ends here (fields, a recorded test case,
 * own Java compiled at run time); an own adapter is a public class with a public no-argument constructor implementing
 * this interface.
 *
 * <p>Unlike WD4J the user is not a stored user with a decrypted password: {@link LoginUser} reads login, password and
 * one-time code from KeePass only when the adapter asks for them. An adapter never logs or returns them.</p>
 */
@FunctionalInterface
public interface LoginStrategy {

    void performLogin(Page page, LoginUser user);
}
