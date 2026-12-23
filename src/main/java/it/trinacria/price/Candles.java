package it.trinacria.price;

import it.trinacria.market.EngineUpdate;
import it.trinacria.market.Market;
import it.trinacria.market.Trade;
import it.trinacria.market.TradeRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Candele da un minuto: in memoria per gli ultimi giorni, nel database per i riavvii. */
@Service
public class Candles {

    public static final Set<Integer> INTERVALS = Set.of(1, 5, 15, 60);
    /** REAL: prezzi veri di CoinGecko. SIM: inventata, solo se CoinGecko non risponde. TRADE: scambi di questo mercato. */
    public enum Source { REAL, SIM, TRADE }

    public record Candle(long minute, double open, double high, double low, double close, double volume, Source source) {
        Candle add(double price, double quantity) {
            return new Candle(minute, open, Math.max(high, price), Math.min(low, price), price, volume + quantity, source);
        }

        Candle join(Candle next) {
            return new Candle(minute, open, Math.max(high, next.high), Math.min(low, next.low), next.close,
                    volume + next.volume, source == next.source ? source : Source.TRADE);
        }
    }

    public record Ticker(double last, double open, double high, double low, double volume, double change) {}

    private static final long KEEP_IN_MEMORY = 7 * 24 * 60, DAY = 24 * 60;
    private final Map<Market, ConcurrentSkipListMap<Long, Candle>> byMarket = new ConcurrentHashMap<>();
    private final Map<Market, Set<Long>> unsaved = new ConcurrentHashMap<>();
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final TradeRepository trades;

    Candles(JdbcClient jdbc, TransactionTemplate tx, TradeRepository trades) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.trades = trades;
    }

    public static long minute(Instant at) {
        return at.getEpochSecond() / 60;
    }

    @PostConstruct
    void load() {
        for (Market market : Market.values()) {
            var candles = new ConcurrentSkipListMap<Long, Candle>();
            jdbc.sql("select at_minute, o, h, l, c, volume, source from candle where market = :market and at_minute > :from")
                    .param("market", market.name()).param("from", minute(Instant.now()) - KEEP_IN_MEMORY)
                    .query((rs, n) -> new Candle(rs.getLong(1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4),
                            rs.getDouble(5), rs.getDouble(6), Source.valueOf(rs.getString(7))))
                    .list().forEach(c -> candles.put(c.minute(), c));
            byMarket.put(market, candles);
            unsaved.put(market, ConcurrentHashMap.newKeySet());
            // L'ultima candela può essere stata salvata a metà: si rifà dagli scambi
            long since = candles.isEmpty() ? minute(Instant.now()) - DAY : candles.lastKey();
            candles.remove(since);
            trades.findByMarketAndExecutedAtGreaterThanEqualOrderById(market, Instant.ofEpochSecond(since * 60)).forEach(this::add);
        }
    }

    /** Sul thread del motore, dopo ogni operazione andata a buon fine. */
    @EventListener
    public void onUpdate(EngineUpdate update) {
        update.trades().forEach(this::add);
    }

    private void add(Trade trade) {
        double price = trade.getPrice().doubleValue(), quantity = trade.getQuantity().doubleValue();
        long minute = minute(trade.getExecutedAt());
        byMarket.get(trade.getMarket()).compute(minute, (key, candle) -> candle == null
                ? new Candle(minute, price, price, price, price, quantity, Source.TRADE) : candle.add(price, quantity));
        unsaved.get(trade.getMarket()).add(minute);
    }

    /** Riempie il passato solo dove non ci sono già candele. */
    public void backfill(Market market, List<PriceSource.Point> points, Source source) {
        var candles = byMarket.get(market);
        double previous = points.getFirst().price();
        for (PriceSource.Point point : points) {
            long minute = point.epochSecond() / 60;
            double price = point.price();
            Candle candle = new Candle(minute, previous, Math.max(previous, price), Math.min(previous, price), price, 0, source);
            if (candles.putIfAbsent(minute, candle) == null) unsaved.get(market).add(minute);
            previous = price;
        }
    }

    /** I prezzi veri sono arrivati: quelli simulati non servono più. */
    public synchronized void replaceSimulated(Market market, List<PriceSource.Point> points) {
        byMarket.get(market).values().removeIf(candle -> candle.source() == Source.SIM);
        jdbc.sql("delete from candle where market = :market and source = 'SIM'").param("market", market.name()).update();
        backfill(market, points, Source.REAL);
    }

    public boolean simulatedLastDay(Market market) {
        return byMarket.get(market).tailMap(minute(Instant.now()) - DAY).values().stream().anyMatch(c -> c.source() == Source.SIM);
    }

    public Long lastMinute(Market market) {
        var candles = byMarket.get(market);
        return candles.isEmpty() ? null : candles.lastKey();
    }

    /** Quanti minuti copre lo storico delle ultime 24 ore. */
    public int countLastDay(Market market) {
        return byMarket.get(market).tailMap(minute(Instant.now()) - DAY).size();
    }

    /** Le ultime {@code limit} candele da {@code interval} minuti, dalla più vecchia. */
    public List<Candle> list(Market market, int interval, int limit) {
        List<Candle> result = new ArrayList<>();
        Candle current = null;
        for (Candle candle : byMarket.get(market).tailMap(minute(Instant.now()) - (long) interval * limit).values()) {
            long bucket = candle.minute() / interval * interval;
            if (current != null && current.minute() == bucket) {
                current = current.join(candle);
            } else {
                if (current != null) result.add(current);
                current = new Candle(bucket, candle.open(), candle.high(), candle.low(), candle.close(), candle.volume(), candle.source());
            }
        }
        if (current != null) result.add(current);
        return result.size() > limit ? result.subList(result.size() - limit, result.size()) : result;
    }

    /** Le chiusure delle candele già finite: quella in corso può ancora cambiare. */
    public double[] closes(Market market, int interval, int limit) {
        long running = minute(Instant.now()) / interval * interval;
        return list(market, interval, limit).stream().filter(c -> c.minute() < running).mapToDouble(Candle::close).toArray();
    }

    public Ticker ticker(Market market) {
        var day = byMarket.get(market).tailMap(minute(Instant.now()) - DAY).values();
        double open = 0, high = 0, low = Double.MAX_VALUE, volume = 0, last = 0;
        for (Candle candle : day) {
            if (open == 0) open = candle.open();
            high = Math.max(high, candle.high());
            low = Math.min(low, candle.low());
            volume += candle.volume();
            last = candle.close();
        }
        if (open == 0) return null;
        return new Ticker(last, open, high, low, volume, (last / open - 1) * 100);
    }

    @Scheduled(fixedDelayString = "PT10S")
    @PreDestroy
    public synchronized void save() {
        for (Market market : Market.values()) {
            List<Long> minutes = List.copyOf(unsaved.get(market));
            if (minutes.isEmpty()) continue;
            unsaved.get(market).removeAll(Set.copyOf(minutes));
            try {
                tx.executeWithoutResult(status -> minutes.forEach(minute -> save(market, byMarket.get(market).get(minute))));
            } catch (RuntimeException e) {
                unsaved.get(market).addAll(minutes);
                throw e;
            }
            byMarket.get(market).headMap(minute(Instant.now()) - KEEP_IN_MEMORY).clear();
        }
    }

    private void save(Market market, Candle candle) {
        if (candle == null) return;
        String update = "update candle set o = :o, h = :h, l = :l, c = :c, volume = :volume, source = :source where market = :market and at_minute = :minute";
        String insert = "insert into candle (market, at_minute, o, h, l, c, volume, source) values (:market, :minute, :o, :h, :l, :c, :volume, :source)";
        for (String sql : List.of(update, insert)) {
            int rows = jdbc.sql(sql).param("market", market.name()).param("minute", candle.minute())
                    .param("o", decimal(candle.open())).param("h", decimal(candle.high())).param("l", decimal(candle.low()))
                    .param("c", decimal(candle.close())).param("volume", decimal(candle.volume()))
                    .param("source", candle.source().name()).update();
            if (rows > 0) return;
        }
    }

    private static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value).setScale(8, java.math.RoundingMode.HALF_UP);
    }
}
