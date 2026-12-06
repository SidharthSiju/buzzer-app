package com.buzzer.config;

import java.security.Principal;

/**
 * Identity attached to a STOMP session. The name is the session token (player token or admin token);
 * {@code admin} says which kind it is. Both are re-checked on every SEND, so logging out or ending
 * the game takes effect even on connections that are already open.
 */
public class StompPrincipal implements Principal {

    private final String name;
    private final boolean admin;

    public StompPrincipal(String name, boolean admin) {
        this.name = name;
        this.admin = admin;
    }

    @Override
    public String getName() {
        return name;
    }

    public boolean isAdmin() {
        return admin;
    }

    public static boolean isAdmin(Principal principal) {
        return principal instanceof StompPrincipal sp && sp.isAdmin();
    }
}
