package com.aresstack.spaceharvester.provingground.site;

import com.aresstack.spaceharvester.provingground.model.TestUser;

import java.util.List;

/**
 * A website in the app-wide library (ADR 0050 section 6): entered once, used by tests and (later) the chat. Its roles
 * are Proving Ground's former test users: a name and a KeePass entry, whose URL field gives the address; one role is
 * the default. Nothing confidential and no address is stored here.
 *
 * @param id             stable id, referenced by test projects
 * @param name           what the website is called in the house
 * @param roles          the roles with their KeePass entries
 * @param defaultRole    the role of tests and the chat without one; null = a context without login
 * @param detection      how a run sees the login page
 * @param adapter        how it logs in
 * @param chatMayLogin   whether the chat may log in (default off; used from step 4 on)
 * @param recordingsToAi whether recordings of the website may go to the AI (default off; used from step 8 on)
 * @param passwordChange how a role's password is changed on the website (Auftrag 3b)
 */
public record Website(String id, String name, List<TestUser> roles, String defaultRole, LoginDetection detection,
                      LoginAdapter adapter, boolean chatMayLogin, boolean recordingsToAi,
                      PasswordChange passwordChange) {

    public Website {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Webseite ohne Kennung");
        }
        name = name == null || name.isBlank() ? id : name.strip();
        roles = roles == null ? List.of() : List.copyOf(roles);
        defaultRole = defaultRole == null || defaultRole.isBlank() ? null : defaultRole.strip();
        detection = detection == null ? LoginDetection.DEFAULTS : detection;
        adapter = adapter == null ? LoginAdapter.NONE : adapter;
        passwordChange = passwordChange == null ? PasswordChange.NONE : passwordChange;
    }

    /** Without a password change entered yet. */
    public Website(String id, String name, List<TestUser> roles, String defaultRole, LoginDetection detection,
                   LoginAdapter adapter, boolean chatMayLogin, boolean recordingsToAi) {
        this(id, name, roles, defaultRole, detection, adapter, chatMayLogin, recordingsToAi, null);
    }

    /** A new website without roles and login. */
    public static Website named(String id, String name) {
        return new Website(id, name, List.of(), null, null, null, false, false);
    }

    public TestUser role(String roleName) {
        return roles.stream().filter(role -> role.name().equals(roleName)).findFirst().orElse(null);
    }

    public Website withName(String value) {
        return new Website(id, value, roles, defaultRole, detection, adapter, chatMayLogin, recordingsToAi,
                passwordChange);
    }

    public Website withRoles(List<TestUser> value, String defaultRoleName) {
        return new Website(id, name, value, defaultRoleName, detection, adapter, chatMayLogin, recordingsToAi,
                passwordChange);
    }

    public Website withDetection(LoginDetection value) {
        return new Website(id, name, roles, defaultRole, value, adapter, chatMayLogin, recordingsToAi,
                passwordChange);
    }

    public Website withAdapter(LoginAdapter value) {
        return new Website(id, name, roles, defaultRole, detection, value, chatMayLogin, recordingsToAi,
                passwordChange);
    }

    public Website withChatMayLogin(boolean value) {
        return new Website(id, name, roles, defaultRole, detection, adapter, value, recordingsToAi,
                passwordChange);
    }

    public Website withRecordingsToAi(boolean value) {
        return new Website(id, name, roles, defaultRole, detection, adapter, chatMayLogin, value, passwordChange);
    }

    public Website withPasswordChange(PasswordChange value) {
        return new Website(id, name, roles, defaultRole, detection, adapter, chatMayLogin, recordingsToAi, value);
    }

    @Override
    public String toString() {
        return name;
    }
}
