package com.buzzer.config;

import com.buzzer.auth.AdminAuth;
import com.buzzer.service.GameSessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Set;

/**
 * Gatekeeper for every STOMP frame sent by a client.
 *
 *  CONNECT   - must carry a valid playerToken (player login), adminToken (admin login)
 *              or displayToken (read-only big screen, issued from the admin page).
 *  SUBSCRIBE - only the public state topic is allowed.
 *  SEND      - /app/admin/** is admin-only, /app/buzz is player-only, the display can't send anything.
 *              Every SEND re-checks that the token is still valid, so after logout / end game
 *              no stale connection can act.
 */
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthInterceptor.class);
    private static final Set<String> ALLOWED_SUBSCRIPTIONS = Set.of("/topic/state", "/app/state");

    private final GameSessionService sessionService;
    private final AdminAuth adminAuth;

    public StompAuthInterceptor(GameSessionService sessionService, AdminAuth adminAuth) {
        this.sessionService = sessionService;
        this.adminAuth = adminAuth;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        StompCommand command = accessor.getCommand();

        if (StompCommand.CONNECT.equals(command)) {
            String adminToken = accessor.getFirstNativeHeader("adminToken");
            String playerToken = accessor.getFirstNativeHeader("playerToken");
            String displayToken = accessor.getFirstNativeHeader("displayToken");
            if (adminAuth.hasRole(adminToken, AdminAuth.Role.BUZZER)) { // only the buzzer admin runs the game
                accessor.setUser(new StompPrincipal(adminToken, StompPrincipal.Role.ADMIN));
            } else if (sessionService.validateToken(playerToken) != null) {
                accessor.setUser(new StompPrincipal(playerToken, StompPrincipal.Role.PLAYER));
            } else if (adminAuth.isValidDisplay(displayToken)) {
                accessor.setUser(new StompPrincipal(displayToken, StompPrincipal.Role.DISPLAY));
            } else {
                throw new MessagingException("Unauthorized: please log in.");
            }
            return message;
        }

        if (StompCommand.SUBSCRIBE.equals(command)) {
            String destination = accessor.getDestination();
            if (accessor.getUser() == null || destination == null || !ALLOWED_SUBSCRIPTIONS.contains(destination)) {
                log.debug("Dropped SUBSCRIBE to {}", destination);
                return null;
            }
            return message;
        }

        if (StompCommand.SEND.equals(command)) {
            Principal user = accessor.getUser();
            String destination = accessor.getDestination();
            if (user == null || destination == null) {
                return null;
            }
            if (destination.startsWith("/app/admin/")) {
                if (!StompPrincipal.isAdmin(user) || !adminAuth.hasRole(user.getName(), AdminAuth.Role.BUZZER)) {
                    log.warn("Rejected admin message to {}", destination);
                    return null;
                }
            } else if (!StompPrincipal.hasRole(user, StompPrincipal.Role.PLAYER)
                    || sessionService.validateToken(user.getName()) == null) {
                return null; // only players buzz; revoked player tokens are silently ignored
            }
            return message;
        }

        return message;
    }
}
