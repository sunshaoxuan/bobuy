package com.bobbuy.config;

import com.bobbuy.security.BearerTokenAuthenticationService;
import com.bobbuy.service.ChatAuthorizationService;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import java.util.regex.Pattern;

@Component
public class WebSocketAuthenticationChannelInterceptor implements ChannelInterceptor {
    private static final Pattern SUPPORT_TOPIC = Pattern.compile("^/topic/support/(\\d+)$");
    private static final String BEARER_PREFIX = "Bearer ";

    private final BearerTokenAuthenticationService bearerTokenAuthenticationService;
    private final ChatAuthorizationService chatAuthorizationService;
    private final com.bobbuy.support.SupportService supportService;

    public WebSocketAuthenticationChannelInterceptor(BearerTokenAuthenticationService bearerTokenAuthenticationService,
                                                     ChatAuthorizationService chatAuthorizationService,
                                                     com.bobbuy.support.SupportService supportService) {
        this.bearerTokenAuthenticationService = bearerTokenAuthenticationService;
        this.chatAuthorizationService = chatAuthorizationService;
        this.supportService = supportService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            accessor.setUser(authenticate(accessor));
            return message;
        }
        if (StompCommand.SUBSCRIBE.equals(accessor.getCommand()) || StompCommand.SEND.equals(accessor.getCommand())) {
            Authentication authentication = resolveAuthentication(accessor);
            String destination = accessor.getDestination();
            var support = destination == null ? null : SUPPORT_TOPIC.matcher(destination);
            if (support != null && support.matches()) {
                if (!supportService.canSubscribe(authentication, Long.parseLong(support.group(1))))
                    throw new org.springframework.security.access.AccessDeniedException("Support destination is forbidden");
                if (StompCommand.SEND.equals(accessor.getCommand()))
                    throw new org.springframework.security.access.AccessDeniedException("Support writes use REST");
            } else chatAuthorizationService.authorizeWebSocketDestination(authentication, destination);
        }
        return message;
    }

    private Authentication authenticate(StompHeaderAccessor accessor) {
        String header = firstNonBlankHeader(accessor, HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            throw new AuthenticationCredentialsNotFoundException("Missing websocket bearer token");
        }
        try {
            return bearerTokenAuthenticationService.authenticate(header.substring(BEARER_PREFIX.length()).trim());
        } catch (IllegalArgumentException exception) {
            throw new BadCredentialsException("Invalid websocket access token");
        }
    }

    private Authentication resolveAuthentication(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof Authentication authentication) {
            return authentication;
        }
        throw new AuthenticationCredentialsNotFoundException("Missing websocket authentication");
    }

    @Nullable
    private String firstNonBlankHeader(StompHeaderAccessor accessor, String... names) {
        for (String name : names) {
            String value = accessor.getFirstNativeHeader(name);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
