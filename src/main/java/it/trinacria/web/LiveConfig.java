package it.trinacria.web;

import it.trinacria.market.Market;
import it.trinacria.security.LiveSessions;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;

/** Aggiornamenti in tempo reale. Il collegamento è a senso unico: il browser ascolta e basta. */
@Configuration
@EnableWebSocketMessageBroker
class LiveConfig implements WebSocketMessageBrokerConfigurer {

    static final String MARKETS = "/topic/markets", MARKET = "/topic/market.", AGENTS = "/topic/agents", MINE = "/queue/events";
    private static final Set<String> ALLOWED = Arrays.stream(Market.values()).map(m -> MARKET + m.symbol())
            .collect(Collectors.toCollection(() -> new java.util.HashSet<>(Set.of(MARKETS, AGENTS, "/user" + MINE))));
    private static final int MAX_SUBSCRIPTIONS = 40;

    private final LiveSessions sessions;
    private final TaskScheduler heartbeat;

    LiveConfig(LiveSessions sessions, @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler heartbeat) {
        this.sessions = sessions;
        this.heartbeat = heartbeat;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Senza origini extra Spring accetta solo pagine dello stesso sito: un altro sito non può collegarsi
        registry.addEndpoint("/ws").addInterceptors(new HttpSessionHandshakeInterceptor());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue").setHeartbeatValue(new long[] {15_000, 15_000}).setTaskScheduler(heartbeat);
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.setMessageSizeLimit(4 * 1024).setSendBufferSizeLimit(512 * 1024).setSendTimeLimit(10_000)
                .addDecoratorFactory(sessions);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                var headers = StompHeaderAccessor.wrap(message);
                if (headers.getCommand() == null) return message;
                return switch (headers.getCommand()) {
                    case CONNECT, STOMP, DISCONNECT, UNSUBSCRIBE -> message;
                    case SUBSCRIBE -> ALLOWED.contains(headers.getDestination()) && oneMore(headers.getSessionAttributes()) ? message : null;
                    // Un messaggio inviato da un browser finirebbe agli altri utenti come se fosse nostro
                    default -> null;
                };
            }
        });
    }

    private static boolean oneMore(Map<String, Object> attributes) {
        if (attributes == null) return false;
        return ((AtomicInteger) attributes.computeIfAbsent("subscriptions", key -> new AtomicInteger())).incrementAndGet() <= MAX_SUBSCRIPTIONS;
    }
}
