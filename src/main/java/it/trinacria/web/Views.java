package it.trinacria.web;

import it.trinacria.agent.Agent;
import it.trinacria.lab.Strategy;
import it.trinacria.market.BookSnapshot;
import it.trinacria.market.Market;
import it.trinacria.market.OrderBook;
import it.trinacria.market.Side;
import it.trinacria.market.TradeOrder;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.Candles;
import it.trinacria.price.ReferencePrices;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Ciò che esce dal server. Le entità non si mandano mai direttamente: contengono dati di altri utenti. */
@Component
class Views {

    record Ticker(String symbol, String base, String label, int priceDecimals, int quantityDecimals, BigDecimal last, Double change, Double high,
                  Double low, Double volume, Double reference, Double referenceChange, boolean referenceLive, boolean halted) {}

    record Book(List<BigDecimal[]> bids, List<BigDecimal[]> asks) {}

    record Trade(long id, BigDecimal price, BigDecimal quantity, Side side, Instant at) {}

    record MyTrade(long id, String market, Side side, BigDecimal price, BigDecimal quantity, BigDecimal value,
                   BigDecimal fee, Instant at) {}

    record Order(long id, String market, Side side, TradeOrder.Type type, BigDecimal price, BigDecimal average,
                 BigDecimal quantity, BigDecimal filled, TradeOrder.Status status, String note, Long agentId,
                 Instant createdAt, Instant closedAt) {}

    record AgentView(long id, String name, String market, Strategy strategy, String strategyLabel, Map<String, Integer> params,
                     int interval, Agent.Status status, BigDecimal budget, BigDecimal cash, BigDecimal position,
                     BigDecimal equity, BigDecimal result, long trades, int maxLossPct, Instant createdAt) {}

    record Page<T>(List<T> items, long total, int page, int pages) {
        static <E, T> Page<T> of(org.springframework.data.domain.Page<E> source, java.util.function.Function<E, T> map) {
            return new Page<>(source.map(map).getContent(), source.getTotalElements(), source.getNumber(), source.getTotalPages());
        }
    }

    private final TradingEngine engine;
    private final Candles candles;
    private final ReferencePrices reference;

    Views(TradingEngine engine, Candles candles, ReferencePrices reference) {
        this.engine = engine;
        this.candles = candles;
        this.reference = reference;
    }

    Ticker ticker(Market market) {
        var day = candles.ticker(market);
        var real = reference.get(market);
        return new Ticker(market.symbol(), market.base.name(), market.label, market.priceDecimals, market.quantityDecimals, engine.lastPrice(market),
                day == null ? null : day.change(), day == null ? null : day.high(), day == null ? null : day.low(),
                day == null ? null : day.volume(), real == null ? null : real.price(), real == null ? null : real.change24h(),
                real != null && real.live(), engine.isHalted(market));
    }

    List<Ticker> tickers() {
        return Arrays.stream(Market.values()).map(this::ticker).toList();
    }

    static Book book(BookSnapshot snapshot) {
        return new Book(levels(snapshot.bids()), levels(snapshot.asks()));
    }

    private static List<BigDecimal[]> levels(List<OrderBook.Level> levels) {
        return levels.stream().map(l -> new BigDecimal[] {l.price(), l.quantity()}).toList();
    }

    static Trade trade(it.trinacria.market.Trade t) {
        return new Trade(t.getId(), t.getPrice(), t.getQuantity(), t.getTakerSide(), t.getExecutedAt());
    }

    static MyTrade myTrade(it.trinacria.market.Trade t, long userId) {
        Side side = t.getBuyerId() == userId ? Side.BUY : Side.SELL;
        return new MyTrade(t.getId(), t.getMarket().symbol(), side, t.getPrice(), t.getQuantity(),
                t.getPrice().multiply(t.getQuantity()), t.getTakerSide() == side ? t.getFee() : BigDecimal.ZERO, t.getExecutedAt());
    }

    static Order order(TradeOrder o) {
        BigDecimal average = o.getFilled().signum() == 0 ? null : o.getTraded().divide(o.getFilled(), 8, RoundingMode.HALF_UP);
        return new Order(o.getId(), o.getMarket().symbol(), o.getSide(), o.getType(), o.getPrice(), average, o.getQuantity(),
                o.getFilled(), o.getStatus(), o.getNote(), o.getAgentId(), o.getCreatedAt(), o.getClosedAt());
    }

    AgentView agent(Agent a) {
        BigDecimal price = engine.lastPrice(a.getMarket());
        BigDecimal equity = price == null ? a.getCash() : a.equity(price);
        return new AgentView(a.getId(), a.getName(), a.getMarket().symbol(), a.getStrategy(), a.getStrategy().label, a.getParams(),
                a.getIntervalMin(), a.getStatus(), a.getBudget(), a.getCash(), a.getPosition(), equity,
                equity.subtract(a.getBudget()), a.getTrades(), a.getMaxLossPct(), a.getCreatedAt());
    }
}
