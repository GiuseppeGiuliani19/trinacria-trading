package it.trinacria.security;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.springframework.context.event.EventListener;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;

/** I collegamenti in tempo reale aperti: quando l'accesso finisce devono chiudersi anche loro. */
@Component
public class LiveSessions implements WebSocketHandlerDecoratorFactory {

    private static final int PER_USER = 10;
    private final Map<String, WebSocketSession> open = new ConcurrentHashMap<>();

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                if (session.getPrincipal() == null || count(session.getPrincipal().getName()) >= PER_USER) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                open.put(session.getId(), session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                open.remove(session.getId());
                super.afterConnectionClosed(session, status);
            }
        };
    }

    private long count(String username) {
        return open.values().stream().filter(s -> username.equals(s.getPrincipal().getName())).count();
    }

    void closeUser(String username, String keepHttpSession) {
        closeAll(s -> username.equals(s.getPrincipal().getName()) && !httpSession(s).equals(keepHttpSession));
    }

    @EventListener
    void onHttpSessionEnd(HttpSessionDestroyedEvent event) {
        closeSession(event.getId());
    }

    void closeSession(String id) {
        closeAll(s -> httpSession(s).equals(id));
    }

    private static String httpSession(WebSocketSession session) {
        return String.valueOf(session.getAttributes().get(HttpSessionHandshakeInterceptor.HTTP_SESSION_ID_ATTR_NAME));
    }

    private void closeAll(Predicate<WebSocketSession> which) {
        open.values().stream().filter(which).forEach(session -> {
            try {
                session.close(CloseStatus.POLICY_VIOLATION);
            } catch (IOException e) {
                open.remove(session.getId());
            }
        });
    }

    public int size() {
        return open.size();
    }
}
