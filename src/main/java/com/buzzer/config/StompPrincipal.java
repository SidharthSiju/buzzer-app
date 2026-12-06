package com.buzzer.config;

import java.security.Principal;

/**
 * Identity attached to a STOMP session. The name is the session token; {@link #role()} says what kind.
 * Tokens are re-checked on every SEND, so logging out or ending the game takes effect even on
 * connections that are already open.
 */
public class StompPrincipal implements Principal {

    public enum Role {
        /** A logged-in player: may buzz. */
        PLAYER,
        /** The quiz host: may run the game. */
        ADMIN,
        /** The big screen: read-only, may only watch the game state. */
        DISPLAY
    }

    private final String name;
    private final Role role;

    public StompPrincipal(String name, Role role) {
        this.name = name;
        this.role = role;
    }

    @Override
    public String getName() {
        return name;
    }

    public Role role() {
        return role;
    }

    public static boolean isAdmin(Principal principal) {
        return hasRole(principal, Role.ADMIN);
    }

    public static boolean hasRole(Principal principal, Role role) {
        return principal instanceof StompPrincipal sp && sp.role == role;
    }
}
