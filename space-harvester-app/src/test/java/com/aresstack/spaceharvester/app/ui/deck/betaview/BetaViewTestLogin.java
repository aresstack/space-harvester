package com.aresstack.spaceharvester.app.ui.deck.betaview;

import java.net.URI;
import javax.swing.JCheckBox;

/** Für Tests außerhalb dieses Pakets: von Hand anmelden und das Häkchen des Chats einer Sitzung erreichen. Auf dem EDT. */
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

    public static JCheckBox chatAllowed(BetaViewWorkspace workspace) {
        return workspace.panel(workspace.selected()).chatAllowed;
    }

    /** Vergisst das Häkchen aller Verbindungen dieses Tests. */
    public static void forget(com.aresstack.spaceharvester.deck.betaview.BetaViewProfile profile) {
        BetaViewChatPermission.allow(profile, false);
    }
}
