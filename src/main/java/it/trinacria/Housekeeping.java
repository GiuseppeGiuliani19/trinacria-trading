package it.trinacria;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Tiene piccolo il database. Non tocca mai scambi, saldi e registro contabile. */
@Component
class Housekeeping {

    private final JdbcClient jdbc;

    Housekeeping(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Le offerte ritirate dagli agenti di sistema senza nessuno scambio non servono più a niente. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT2M")
    void oldQuotes() {
        jdbc.sql("""
                delete from trade_order where status = 'CANCELLED' and filled = 0 and closed_at < :before
                and user_id in (select id from app_user where role = 'SYSTEM')""")
                .param("before", ago(300)).update();
    }

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT1H")
    void oldNotes() {
        long day = 24 * 3600;
        jdbc.sql("delete from agent_message where at < :before").param("before", ago(day)).update();
        jdbc.sql("delete from agent_log where at < :before").param("before", ago(30 * day)).update();
        jdbc.sql("delete from security_alert where at < :before").param("before", ago(90 * day)).update();
        jdbc.sql("delete from audit_event where at < :before").param("before", ago(180 * day)).update();
        jdbc.sql("delete from candle where at_minute < :before").param("before", Instant.now().getEpochSecond() / 60 - 30 * 1440).update();
    }

    private static OffsetDateTime ago(long seconds) {
        return OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(seconds);
    }
}
