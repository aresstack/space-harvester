package com.aresstack.spaceharvester.app.ui.deck.betaview;

import java.net.URI;

/** Für Tests außerhalb dieses Pakets: von Hand anmelden. Auf dem EDT. */
public final class BetaViewTestLogin {

    private BetaViewTestLogin() {
    }

    public static void login(BetaViewWorkspace workspace, URI address, String user, String password) {
        BetaViewConnectForm form = workspace.form();
        form.login.select(BetaViewConnectForm.MANUAL);
        form.address.setText(address.toString());
        form.user.setText(user);
        form.password.setText(password);
        form.submit();
    }
}
