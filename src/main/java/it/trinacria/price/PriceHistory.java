package it.trinacria.price;

import it.trinacria.market.Market;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Storico dei prezzi reali per il laboratorio, conservato nel database per non richiederlo ogni volta. */
@Service
public class PriceHistory {

    public static final Set<Integer> DAYS = Set.of(30, 90, 365);

    public record Series(List<PriceSource.Point> points, Instant fetchedAt) {}

    private static final Duration FRESH = Duration.ofHours(1);
    private final PriceSource source;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    PriceHistory(PriceSource source, JdbcClient jdbc, TransactionTemplate tx) {
        this.source = source;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    /** Una richiesta alla volta: chi arriva dopo trova i dati già salvati. */
    public synchronized Series load(Market market, int days) {
        Optional<Series> saved = read(market, days);
        if (saved.isPresent() && saved.get().fetchedAt().isAfter(Instant.now().minus(FRESH))) return saved.get();
        try {
            Series series = new Series(source.history(market, days), Instant.now());
            save(market, days, series);
            return series;
        } catch (PriceSource.Unavailable e) {
            // Uno storico di qualche ora fa va benissimo per una prova
            return saved.orElseThrow(() -> e);
        }
    }

    boolean saved(Market market, int days) {
        return read(market, days).isPresent();
    }

    private Optional<Series> read(Market market, int days) {
        return jdbc.sql("select points, fetched_at from price_history where market = :market and days = :days")
                .param("market", market.name()).param("days", days)
                .query((rs, n) -> new Series(decode(rs.getString(1)), rs.getObject(2, OffsetDateTime.class).toInstant()))
                .optional();
    }

    private void save(Market market, int days, Series series) {
        String text = series.points().stream().map(p -> p.epochSecond() + ":" + p.price()).collect(Collectors.joining(","));
        tx.executeWithoutResult(status -> {
            jdbc.sql("delete from price_history where market = :market and days = :days")
                    .param("market", market.name()).param("days", days).update();
            jdbc.sql("insert into price_history (market, days, source, fetched_at, points) values (:market, :days, 'REAL', :at, :points)")
                    .param("market", market.name()).param("days", days)
                    .param("at", series.fetchedAt().atOffset(ZoneOffset.UTC)).param("points", text).update();
        });
    }

    private static List<PriceSource.Point> decode(String text) {
        return java.util.Arrays.stream(text.split(",")).map(item -> {
            int at = item.indexOf(':');
            return new PriceSource.Point(Long.parseLong(item.substring(0, at)), Double.parseDouble(item.substring(at + 1)));
        }).toList();
    }
}
