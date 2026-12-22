package it.trinacria.market;

import it.trinacria.TradingProperties;
import it.trinacria.account.Balance;
import it.trinacria.account.BalanceRepository;
import it.trinacria.account.LedgerEntry;
import it.trinacria.account.LedgerEntry.Kind;
import it.trinacria.account.LedgerRepository;
import it.trinacria.agent.Agent;
import it.trinacria.agent.AgentRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Il cuore del mercato. Un solo thread esegue ogni operazione che muove soldi, una alla volta, in una transazione:
 * niente lock e nessun accavallamento. Gli altri thread accodano la richiesta e aspettano la risposta.
 *
 * <p>Il libro in memoria cambia durante la transazione; se questa fallisce viene ricostruito dal database.
 */
@Service
public class TradingEngine {

    /** Conti di servizio creati dalla migrazione. */
    public static final long WORLD = 1, FEES = 2;
    private static final BigDecimal MAX_VALUE = new BigDecimal("1000000"), HALF = new BigDecimal("0.5"),
            ONE_AND_HALF = new BigDecimal("1.5"), SLIPPAGE = new BigDecimal("0.05");
    private static final Logger log = LoggerFactory.getLogger(TradingEngine.class);

    private final OrderRepository orders;
    private final TradeRepository trades;
    private final BalanceRepository balances;
    private final LedgerRepository ledger;
    private final AgentRepository agents;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final TradingProperties settings;

    private volatile Thread engineThread;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(2000), task -> engineThread = new Thread(task, "motore"));

    // Usati solo dal thread del motore
    private final Map<Market, OrderBook> books = new EnumMap<>(Market.class);
    private final Set<Market> stale = EnumSet.allOf(Market.class);
    private long lastTxn;

    // Letti anche dagli altri thread
    private final Map<Market, BookSnapshot> snapshots = new ConcurrentHashMap<>();
    private final Map<Market, BigDecimal> lastPrices = new ConcurrentHashMap<>();
    /** Il centro delle offerte di chi fa il mercato: segue il prezzo reale anche quando nessuno scambia. */
    private final Map<Market, BigDecimal> centers = new ConcurrentHashMap<>();
    private final Set<Market> halted = ConcurrentHashMap.newKeySet();

    public TradingEngine(OrderRepository orders, TradeRepository trades, BalanceRepository balances,
                         LedgerRepository ledger, AgentRepository agents, JdbcClient jdbc, TransactionTemplate tx,
                         ApplicationEventPublisher events, TradingProperties settings) {
        this.orders = orders;
        this.trades = trades;
        this.balances = balances;
        this.ledger = ledger;
        this.agents = agents;
        this.jdbc = jdbc;
        this.tx = tx;
        this.events = events;
        this.settings = settings;
    }

    @PostConstruct
    void start() {
        call(() -> {
            lastTxn = jdbc.sql("select coalesce(max(txn), 0) from ledger_entry").query(Long.class).single();
            jdbc.sql("select market from market_state where halted").query(String.class).list()
                    .forEach(name -> halted.add(Market.valueOf(name)));
            for (Market market : Market.values()) {
                trades.findTop50ByMarketOrderByIdDesc(market).stream().findFirst()
                        .ifPresent(trade -> lastPrices.put(market, trade.getPrice()));
            }
            reloadStale();
            return null;
        });
    }

    @PreDestroy
    void stop() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(10, TimeUnit.SECONDS)) log.warn("Il motore non si è fermato in tempo");
    }

    // ---- Operazioni ----

    public TradeOrder place(NewOrder request) {
        return change(work -> placeIn(work, request));
    }

    public TradeOrder cancel(long orderId, long userId) {
        return change(work -> {
            TradeOrder order = orders.findByIdAndUserId(orderId, userId).orElseThrow(NotFound::new);
            if (order.getStatus() != TradeOrder.Status.OPEN) throw new OrderRejected("L'ordine non è più aperto.");
            cancelIn(work, order, null);
            return order;
        });
    }

    /** Annulla gli ordini aperti dell'utente; con {@code agentId} solo quelli di quell'agente. */
    public int cancelAll(long userId, Long agentId) {
        return change(work -> cancelAllIn(work, userId, agentId));
    }

    /** Sostituisce in un colpo solo tutti gli ordini di chi fa il mercato; quelli non validi vengono saltati. */
    public void requote(long userId, Market market, BigDecimal center, List<NewOrder> quotes) {
        change(work -> {
            centers.put(market, center);
            for (TradeOrder order : orders.findByUserIdAndStatusOrderByIdDesc(userId, TradeOrder.Status.OPEN)) {
                if (order.getMarket() == market) cancelIn(work, order, null);
            }
            for (NewOrder quote : quotes) {
                try {
                    placeIn(work, quote);
                } catch (OrderRejected e) {
                    log.debug("Quotazione saltata: {}", e.getMessage());
                }
            }
            return null;
        });
    }

    /** Soldi finti in arrivo dal «mondo esterno», che va in negativo della stessa cifra. */
    public void deposit(long userId, Asset asset, BigDecimal amount) {
        change(work -> {
            depositIn(work, userId, asset, amount);
            return null;
        });
    }

    public void setHalted(Market market, boolean value) {
        call(() -> tx.execute(status -> {
            int updated = jdbc.sql("update market_state set halted = :halted where market = :market")
                    .param("halted", value).param("market", market.name()).update();
            if (updated == 0) {
                jdbc.sql("insert into market_state (market, halted) values (:market, :halted)")
                        .param("market", market.name()).param("halted", value).update();
            }
            return null;
        }));
        if (value) halted.add(market);
        else halted.remove(market);
    }

    /** Esegue un'azione sul thread del motore, in transazione: nessun saldo può cambiare nel frattempo. */
    public <T> T exclusively(Supplier<T> action) {
        return call(() -> tx.execute(status -> action.get()));
    }

    // ---- Letture, da qualunque thread ----

    public BookSnapshot book(Market market) {
        return snapshots.getOrDefault(market, BookSnapshot.EMPTY);
    }

    /** L'ultimo prezzo scambiato, o null se il mercato non è ancora partito. */
    public BigDecimal lastPrice(Market market) {
        return lastPrices.get(market);
    }

    public void initialPrice(Market market, BigDecimal price) {
        lastPrices.putIfAbsent(market, price);
    }

    public boolean isHalted(Market market) {
        return halted.contains(market);
    }

    // ---- Interno: da qui in poi solo sul thread del motore ----

    /** Tutto ciò che una transazione ha toccato, per aggiornare gli altri a cose fatte. */
    private final class Work {
        private record Key(long userId, Asset asset) {}

        final Map<Key, Balance> balancesUsed = new LinkedHashMap<>();
        final Map<Long, TradeOrder> ordersUsed = new LinkedHashMap<>();
        final List<Trade> tradesDone = new ArrayList<>();
        final Set<Market> booksChanged = EnumSet.noneOf(Market.class);

        Balance balance(long userId, Asset asset) {
            return balancesUsed.computeIfAbsent(new Key(userId, asset), key -> balances
                    .findByUserIdAndAsset(userId, asset)
                    .orElseGet(() -> balances.save(new Balance(userId, asset))));
        }

        TradeOrder order(long id) {
            return ordersUsed.computeIfAbsent(id, key -> orders.findById(id).orElseThrow());
        }

        void post(long txn, Kind kind, long userId, Asset asset, BigDecimal amount, Long tradeId) {
            balance(userId, asset).move(amount);
            ledger.save(new LedgerEntry(txn, kind, userId, asset, amount, tradeId));
        }
    }

    private TradeOrder placeIn(Work work, NewOrder request) {
        if (request.clientId() != null) {
            var sameRequest = orders.findByUserIdAndClientId(request.userId(), request.clientId());
            if (sameRequest.isPresent()) return sameRequest.get();
        }
        if (request.agentId() != null) checkAgent(request);
        Market market = request.market();
        Side side = request.side();
        OrderBook book = books.get(market);
        BigDecimal limit = validLimit(request, book);
        BigDecimal value = limit.multiply(request.quantity());
        if (value.compareTo(BigDecimal.ONE) < 0) throw new OrderRejected("L'ordine minimo vale 1 €.");
        if (value.compareTo(MAX_VALUE) > 0) throw new OrderRejected("L'ordine massimo vale 1.000.000 €.");

        boolean buying = side == Side.BUY;
        BigDecimal reserve = buying
                ? value.add(value.multiply(settings.fee()).setScale(8, RoundingMode.UP)) : request.quantity();
        Balance funds = work.balance(request.userId(), buying ? Asset.EUR : market.base);
        if (funds.available().compareTo(reserve) < 0) {
            throw new OrderRejected(buying
                    ? "Non hai abbastanza euro disponibili: ne servono " + euro(reserve) + ", commissione compresa."
                    : "Non hai abbastanza " + market.base + " disponibili.");
        }
        funds.reserve(reserve);
        TradeOrder order = orders.save(new TradeOrder(request, limit, reserve));
        work.ordersUsed.put(order.getId(), order);

        OrderBook.Resting maker;
        while (order.remaining().signum() > 0
                && OrderBook.crosses(side, limit, maker = book.best(side.opposite()))) {
            if (maker.userId() == request.userId()) {
                cancelIn(work, work.order(maker.id()), "Annullato: avrebbe scambiato con un altro tuo ordine.");
            } else {
                fill(work, order, work.order(maker.id()), order.remaining().min(maker.remaining()));
            }
        }
        if (order.remaining().signum() == 0) {
            keepReserved(work, order, BigDecimal.ZERO);
        } else if (order.getType() == TradeOrder.Type.MARKET) {
            keepReserved(work, order, BigDecimal.ZERO);
            order.close(TradeOrder.Status.CANCELLED, "Eseguito solo in parte: mancavano offerte a un prezzo vicino.");
        } else {
            // Da ora aspetta nel libro: chi aspetta non paga commissioni, quindi quella parte si libera
            keepReserved(work, order, buying ? limit.multiply(order.remaining()) : order.remaining());
            work.booksChanged.add(market);
            book.add(new OrderBook.Resting(order.getId(), order.getUserId(), side, limit, order.remaining()));
        }
        return order;
    }

    /** L'agente decide su un altro thread: nel frattempo l'utente può averlo fermato, o può aver già venduto. */
    private void checkAgent(NewOrder request) {
        Agent agent = agents.findByIdAndUserId(request.agentId(), request.userId()).orElseThrow(NotFound::new);
        boolean allowed = request.side() == Side.BUY ? agent.getStatus() == Agent.Status.RUNNING
                : agent.getStatus() != Agent.Status.CLOSED && request.quantity().compareTo(agent.getPosition()) <= 0;
        if (!allowed) throw new OrderRejected("L'agente nel frattempo è stato fermato.");
    }

    /** Controlla la richiesta e restituisce il prezzo peggiore accettabile, con i decimali del mercato. */
    private BigDecimal validLimit(NewOrder request, OrderBook book) {
        Market market = request.market();
        if (halted.contains(market)) throw new OrderRejected("Il mercato " + market.symbol() + " è sospeso.");
        BigDecimal quantity = request.quantity();
        if (quantity == null || quantity.signum() <= 0) throw new OrderRejected("La quantità deve essere maggiore di zero.");
        if (decimals(quantity) > market.quantityDecimals) {
            throw new OrderRejected("La quantità può avere al massimo " + market.quantityDecimals + " decimali.");
        }
        if (quantity.compareTo(new BigDecimal("1000000000")) > 0) throw new OrderRejected("La quantità è troppo grande.");
        if (request.agentId() == null && orders.countByUserIdAndStatus(request.userId(), TradeOrder.Status.OPEN)
                >= settings.maxOpenOrders()) {
            throw new OrderRejected("Hai già " + settings.maxOpenOrders() + " ordini aperti: annullane qualcuno.");
        }
        if (request.type() == TradeOrder.Type.MARKET) {
            BigDecimal best = book.sweepPrice(request.side(), BigDecimal.ZERO, request.userId());
            if (best == null) throw new OrderRejected("In questo momento non c'è nessuna controparte.");
            BigDecimal sweep = book.sweepPrice(request.side(), quantity, request.userId());
            return request.side() == Side.BUY
                    ? sweep.min(best.multiply(BigDecimal.ONE.add(SLIPPAGE)).setScale(market.priceDecimals, RoundingMode.DOWN))
                    : sweep.max(best.multiply(BigDecimal.ONE.subtract(SLIPPAGE)).setScale(market.priceDecimals, RoundingMode.UP));
        }
        BigDecimal price = request.price();
        if (price == null || price.signum() <= 0) throw new OrderRejected("Il prezzo deve essere maggiore di zero.");
        if (decimals(price) > market.priceDecimals) {
            throw new OrderRejected("Il prezzo può avere al massimo " + market.priceDecimals + " decimali.");
        }
        BigDecimal last = centers.getOrDefault(market, lastPrices.get(market));
        if (last != null && (price.compareTo(last.multiply(HALF)) < 0 || price.compareTo(last.multiply(ONE_AND_HALF)) > 0)) {
            throw new OrderRejected("Prezzo troppo lontano dal mercato: ora si scambia attorno a " + euro(last)
                    + " e puoi scostarti al massimo del 50%.");
        }
        return price.setScale(market.priceDecimals, RoundingMode.UNNECESSARY);
    }

    private static int decimals(BigDecimal value) {
        // La precisione si controlla prima di togliere gli zeri, che su 1E+1000000000 sarebbe un calcolo enorme
        if (Math.abs((long) value.scale()) > 40 || value.precision() > 40) throw new OrderRejected("Numero non valido.");
        return Math.max(0, value.stripTrailingZeros().scale());
    }

    /** Uno scambio al prezzo di chi aspettava nel libro. Chi arriva ora paga la commissione. */
    private void fill(Work work, TradeOrder taker, TradeOrder maker, BigDecimal quantity) {
        boolean buying = taker.getSide() == Side.BUY;
        TradeOrder buy = buying ? taker : maker, sell = buying ? maker : taker;
        Market market = taker.getMarket();
        BigDecimal price = maker.getPrice(), value = price.multiply(quantity).setScale(8, RoundingMode.UNNECESSARY);
        // Per difetto: la somma delle commissioni non supera mai quanto era stato impegnato
        BigDecimal fee = value.multiply(settings.fee()).setScale(8, RoundingMode.DOWN);
        BigDecimal spent = buying ? value.add(fee) : value, earned = buying ? value : value.subtract(fee);

        useReserved(work, buy, spent);
        useReserved(work, sell, quantity);
        work.balance(buy.getUserId(), market.base).bought(spent);
        work.balance(sell.getUserId(), market.base).sold(quantity);

        Trade trade = trades.save(new Trade(buy, sell, taker.getSide(), price, quantity, fee));
        long txn = ++lastTxn;
        work.post(txn, Kind.TRADE, buy.getUserId(), Asset.EUR, value.negate(), trade.getId());
        work.post(txn, Kind.TRADE, sell.getUserId(), Asset.EUR, value, trade.getId());
        work.post(txn, Kind.TRADE, sell.getUserId(), market.base, quantity.negate(), trade.getId());
        work.post(txn, Kind.TRADE, buy.getUserId(), market.base, quantity, trade.getId());
        if (fee.signum() > 0) {
            work.post(txn, Kind.FEE, taker.getUserId(), Asset.EUR, fee.negate(), trade.getId());
            work.post(txn, Kind.FEE, FEES, Asset.EUR, fee, trade.getId());
        }
        buy.fill(quantity, value);
        sell.fill(quantity, value);
        updateAgent(buy, quantity, spent);
        updateAgent(sell, quantity, earned);
        work.tradesDone.add(trade);
        work.booksChanged.add(market);
        books.get(market).reduce(maker.getId(), quantity);
    }

    private void updateAgent(TradeOrder order, BigDecimal quantity, BigDecimal euro) {
        if (order.getAgentId() != null) {
            agents.findById(order.getAgentId()).orElseThrow().applyFill(order.getSide(), quantity, euro);
        }
    }

    private Balance fundsOf(Work work, TradeOrder order) {
        return work.balance(order.getUserId(), order.getSide() == Side.BUY ? Asset.EUR : order.getMarket().base);
    }

    private void useReserved(Work work, TradeOrder order, BigDecimal amount) {
        fundsOf(work, order).release(amount);
        order.setReserved(order.getReserved().subtract(amount));
    }

    private void keepReserved(Work work, TradeOrder order, BigDecimal amount) {
        useReserved(work, order, order.getReserved().subtract(amount));
    }

    private void cancelIn(Work work, TradeOrder order, String why) {
        work.ordersUsed.put(order.getId(), order);
        work.booksChanged.add(order.getMarket());
        books.get(order.getMarket()).remove(order.getId());
        keepReserved(work, order, BigDecimal.ZERO);
        order.close(TradeOrder.Status.CANCELLED, why);
    }

    private int cancelAllIn(Work work, long userId, Long agentId) {
        List<TradeOrder> open = agentId == null
                ? orders.findByUserIdAndStatusOrderByIdDesc(userId, TradeOrder.Status.OPEN)
                : orders.findByAgentIdAndStatus(agentId, TradeOrder.Status.OPEN);
        open.stream().filter(order -> order.getUserId() == userId).forEach(order -> cancelIn(work, order, null));
        return open.size();
    }

    private void depositIn(Work work, long userId, Asset asset, BigDecimal amount) {
        if (amount.signum() <= 0) throw new IllegalArgumentException("Deposito non positivo");
        long txn = ++lastTxn;
        if (asset != Asset.EUR) {
            BigDecimal price = lastPrices.get(Market.valueOf(asset.name()));
            if (price != null) work.balance(userId, asset).bought(price.multiply(amount).setScale(8, RoundingMode.HALF_UP));
        }
        work.post(txn, Kind.DEPOSIT, WORLD, asset, amount.negate(), null);
        work.post(txn, Kind.DEPOSIT, userId, asset, amount, null);
    }

    private <T> T change(Function<Work, T> action) {
        return call(() -> {
            reloadStale();
            Work work = new Work();
            T result;
            try {
                result = tx.execute(status -> action.apply(work));
            } catch (RuntimeException | Error e) {
                // La transazione è annullata: il libro in memoria va riallineato al database
                stale.addAll(work.booksChanged);
                throw e;
            }
            for (Trade trade : work.tradesDone) lastPrices.put(trade.getMarket(), trade.getPrice());
            for (Market market : work.booksChanged) snapshots.put(market, BookSnapshot.of(books.get(market)));
            publish(new EngineUpdate(work.booksChanged, work.tradesDone, work.ordersUsed.values(),
                    work.balancesUsed.values()));
            return result;
        });
    }

    private void publish(EngineUpdate update) {
        try {
            events.publishEvent(update);
        } catch (RuntimeException e) {
            log.error("Operazione riuscita, ma un ascoltatore ha dato errore", e);
        }
    }

    private void reloadStale() {
        for (Market market : List.copyOf(stale)) {
            OrderBook book = new OrderBook();
            for (TradeOrder order : orders.findByMarketAndStatus(market, TradeOrder.Status.OPEN)) {
                book.add(new OrderBook.Resting(order.getId(), order.getUserId(), order.getSide(), order.getPrice(),
                        order.remaining()));
            }
            books.put(market, book);
            snapshots.put(market, BookSnapshot.of(book));
            stale.remove(market);
        }
    }

    /** Il libro in memoria, per i controlli: chiamare solo dentro {@link #exclusively}. */
    Collection<OrderBook.Resting> bookOrders(Market market) {
        return books.get(market).orders().values();
    }

    private <T> T call(java.util.concurrent.Callable<T> task) {
        try {
            if (Thread.currentThread() == engineThread) return task.call();
            Future<T> future = executor.submit(task);
            return future.get(15, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            throw new EngineBusy("Il mercato è molto carico: riprova tra poco.");
        } catch (TimeoutException e) {
            throw new EngineBusy("L'operazione è ancora in coda: controlla i tuoi ordini prima di riprovare.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EngineBusy("Operazione interrotta.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException(e.getCause());
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String euro(BigDecimal value) {
        return String.format(java.util.Locale.ITALY, value.compareTo(BigDecimal.TEN) < 0 ? "%,.4f €" : "%,.2f €", value);
    }

    public static class NotFound extends RuntimeException {
        public NotFound() {
            super("Non trovato", null, false, false);
        }
    }

    public static class EngineBusy extends RuntimeException {
        EngineBusy(String message) {
            super(message, null, false, false);
        }
    }
}
