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
 *  CONNECT   - must carry a valid playerToken (from player login) OR adminToken (from admin login).
 *  SUBSCRIBE - only the public state topic is allowed.
 *  SEND      - /app/admin/** is admin-only; every SEND re-checks that the token is still valid,
 *              so after logout / end game no stale connection can act.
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
            if (adminAuth.isValid(adminToken)) {
                accessor.setUser(new StompPrincipal(adminToken, true));
            } else if (sessionService.validateToken(playerToken) != null) {
                accessor.setUser(new StompPrincipal(playerToken, false));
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
            boolean isAdmin = StompPrincipal.isAdmin(user);
            if (destination.startsWith("/app/admin/")) {
                if (!isAdmin || !adminAuth.isValid(user.getName())) {
                    log.warn("Rejected admin message to {}", destination);
                    return null;
                }
            } else if (isAdmin || sessionService.validateToken(user.getName()) == null) {
                return null; // admins don't buzz; revoked player tokens are silently ignored
            }
            return message;
        }

        return message;
    }
}
