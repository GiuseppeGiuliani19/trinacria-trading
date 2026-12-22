package it.trinacria.lab;

import it.trinacria.TradingProperties;
import it.trinacria.market.Market;
import it.trinacria.market.OrderRejected;
import it.trinacria.price.PriceHistory;
import it.trinacria.price.PriceSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/** Laboratorio: prova le strategie sui prezzi veri del passato e cerca i parametri migliori. */
@Service
public class Lab {

    public record RunReport(Map<String, Integer> params, Instant dataAt, Backtester.Result result, long[] times) {}

    public record Attempt(Map<String, Integer> params, double training, double check, double drawdown, int trades) {}

    /** {@code training} è il primo 70% del periodo, {@code check} il resto, mai visto durante la scelta. */
    public record SearchReport(Instant dataAt, int tried, double holdTraining, double holdCheck, long splitAt,
                               List<Attempt> best, List<Attempt> all) {}

    private final PriceHistory history;
    private final double fee;
    /** Al massimo due calcoli insieme, così il laboratorio non rallenta il mercato. */
    private final Semaphore slots = new Semaphore(2);

    Lab(PriceHistory history, TradingProperties settings) {
        this.history = history;
        this.fee = settings.fee().doubleValue();
    }

    public RunReport run(Market market, int days, Strategy strategy, Map<String, Integer> given) {
        Map<String, Integer> params = strategy.validate(given);
        return limited(() -> {
            var series = load(market, days);
            double[] closes = closes(series);
            int from = start(closes, strategy.warmup(params));
            var result = Backtester.run(closes, from, closes.length, strategy, params, fee);
            long[] times = series.points().stream().skip(from).mapToLong(PriceSource.Point::epochSecond).toArray();
            return new RunReport(params, series.fetchedAt(), result, times);
        });
    }

    public SearchReport search(Market market, int days, Strategy strategy) {
        return limited(() -> {
            var series = load(market, days);
            double[] closes = closes(series);
            List<Map<String, Integer>> candidates = combinations(strategy);
            // Stesso punto di partenza per tutte, altrimenti il confronto non sarebbe alla pari
            int from = start(closes, candidates.stream().mapToInt(strategy::warmup).max().orElse(1));
            int split = from + (closes.length - from) * 7 / 10;
            List<Attempt> attempts = candidates.stream().map(params -> {
                var training = Backtester.run(closes, from, split, strategy, params, fee);
                var check = Backtester.run(closes, split, closes.length, strategy, params, fee);
                return new Attempt(params, training.totalReturn(), check.totalReturn(), check.maxDrawdown(),
                        training.trades() + check.trades());
            }).sorted(Comparator.comparingDouble(Attempt::training).reversed()).toList();
            var any = candidates.getFirst();
            return new SearchReport(series.fetchedAt(), attempts.size(),
                    Backtester.run(closes, from, split, strategy, any, fee).holdReturn(),
                    Backtester.run(closes, split, closes.length, strategy, any, fee).holdReturn(),
                    series.points().get(split).epochSecond(), attempts.stream().limit(5).toList(), attempts);
        });
    }

    static List<Map<String, Integer>> combinations(Strategy strategy) {
        List<Map<String, Integer>> result = List.of(Map.of());
        for (Strategy.Param param : strategy.params) {
            List<Map<String, Integer>> next = new ArrayList<>();
            for (var partial : result) {
                for (int value : param.grid()) {
                    Map<String, Integer> params = new TreeMap<>(partial);
                    params.put(param.key(), value);
                    next.add(params);
                }
            }
            result = next;
        }
        return result.stream().filter(params -> strategy.problem(params) == null).toList();
    }

    private PriceHistory.Series load(Market market, int days) {
        if (!PriceHistory.DAYS.contains(days)) throw new OrderRejected("Scegli 30, 90 o 365 giorni.");
        return history.load(market, days);
    }

    private static double[] closes(PriceHistory.Series series) {
        return series.points().stream().mapToDouble(PriceSource.Point::price).toArray();
    }

    private static int start(double[] closes, int warmup) {
        int from = Math.max(0, warmup - 1);
        if (closes.length - from < 30) throw new OrderRejected("Con questi parametri il periodo è troppo corto: allungalo.");
        return from;
    }

    private <T> T limited(Supplier<T> work) {
        if (!slots.tryAcquire()) throw new OrderRejected("Il laboratorio è occupato: riprova tra qualche secondo.");
        try {
            return work.get();
        } finally {
            slots.release();
        }
    }
}
