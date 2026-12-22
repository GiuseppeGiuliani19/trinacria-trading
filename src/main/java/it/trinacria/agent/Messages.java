package it.trinacria.agent;

import it.trinacria.market.Market;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** I messaggi che gli agenti di sistema si scambiano, come il {@code .send} di Jason. */
@Service
public class Messages {

    /** {@code performative}: tell (ti informo) oppure ask (ti chiedo). */
    public record Message(Instant at, String sender, String receiver, String market, String performative, String content) {}

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Messages(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    void send(String sender, String receiver, Market market, String performative, String content) {
        Message message = new Message(Instant.now(), sender, receiver, market.symbol(), performative, content);
        jdbc.sql("""
                insert into agent_message (at, sender, receiver, market, performative, content)
                values (:at, :sender, :receiver, :market, :performative, :content)""")
                .param("at", message.at().atOffset(ZoneOffset.UTC)).param("sender", sender).param("receiver", receiver)
                .param("market", message.market()).param("performative", performative).param("content", content).update();
        events.publishEvent(message);
    }

    public List<Message> latest() {
        return jdbc.sql("select at, sender, receiver, market, performative, content from agent_message order by id desc limit 40")
                .query((rs, n) -> new Message(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getString(2),
                        rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6))).list();
    }
}
