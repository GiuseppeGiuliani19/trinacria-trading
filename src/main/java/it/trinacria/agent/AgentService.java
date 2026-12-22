package it.trinacria.agent;

import it.trinacria.account.BalanceRepository;
import it.trinacria.lab.Strategy;
import it.trinacria.market.Asset;
import it.trinacria.market.Market;
import it.trinacria.market.NewOrder;
import it.trinacria.market.OrderRejected;
import it.trinacria.market.Side;
import it.trinacria.market.TradeOrder;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.Candles;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Gli agenti creati dagli utenti: nascita, decisioni, limite di perdita e chiusura. */
@Service
public class AgentService {

    public static final int MAX_PER_USER = 5;
    private static final List<Agent.Status> ALIVE = List.of(Agent.Status.RUNNING, Agent.Status.PAUSED);
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);

    public record LogLine(Instant at, String kind, String message) {}

    private final AgentRepository agents;
    private final BalanceRepository balances;
    private final TradingEngine engine;
    private final Candles candles;
    private final JdbcClient jdbc;
    /** L'ultima candela valutata da ogni agente e l'ultima nota scritta, per non ripetersi. */
    private final Map<Long, Long> evaluated = new ConcurrentHashMap<>();
    private final Map<Long, String> lastNote = new ConcurrentHashMap<>();

    AgentService(AgentRepository agents, BalanceRepository balances, TradingEngine engine, Candles candles, JdbcClient jdbc) {
        this.agents = agents;
        this.balances = balances;
        this.engine = engine;
        this.candles = candles;
        this.jdbc = jdbc;
    }

    public List<Agent> of(long userId) {
        return agents.findByUserIdAndStatusInOrderByIdDesc(userId, ALIVE);
    }

    public Agent find(long id, long userId) {
        return agents.findByIdAndUserId(id, userId).filter(a -> a.getStatus() != Agent.Status.CLOSED)
                .orElseThrow(TradingEngine.NotFound::new);
    }

    public Agent create(long userId, String name, Market market, Strategy strategy, Map<String, Integer> given,
                        int interval, BigDecimal budget, int maxLossPct) {
        Map<String, Integer> params = strategy.validate(given);
        if (!Candles.INTERVALS.contains(interval)) throw new OrderRejected("Scegli un intervallo tra 1, 5, 15 e 60 minuti.");
        // Sul thread del motore: due richieste insieme non possono superare i limiti
        Agent agent = engine.exclusively(() -> {
            List<Agent> alive = of(userId);
            if (alive.size() >= MAX_PER_USER) throw new OrderRejected("Puoi avere al massimo " + MAX_PER_USER + " agenti.");
            if (budget.compareTo(new BigDecimal("50")) < 0) throw new OrderRejected("Il budget minimo è 50 €.");
            BigDecimal free = balances.findByUserIdAndAsset(userId, Asset.EUR).map(b -> b.available()).orElse(BigDecimal.ZERO);
            for (Agent other : alive) free = free.subtract(other.getCash().max(BigDecimal.ZERO));
            if (budget.compareTo(free) > 0) {
                throw new OrderRejected(String.format(Locale.ITALY,
                        "Il budget supera gli euro liberi: puoi usare fino a %,.2f €.", free.max(BigDecimal.ZERO).setScale(2, RoundingMode.DOWN)));
            }
            return agents.save(new Agent(userId, name, market, strategy, params, interval, budget, maxLossPct));
        });
        note(agent, "INFO", "Creato: " + strategy.label + " su " + market.symbol() + ".");
        return agent;
    }

    public Agent setRunning(long id, long userId, boolean running) {
        Agent agent = engine.exclusively(() -> {
            Agent found = find(id, userId);
            found.setStatus(running ? Agent.Status.RUNNING : Agent.Status.PAUSED);
            return found;
        });
        evaluated.remove(id);
        note(agent, "INFO", running ? "Riavviato." : "Messo in pausa.");
        return agent;
    }

    /** Chiude l'agente; con {@code sell} vende prima ciò che ha in mano. */
    public void close(long id, long userId, boolean sell) {
        Agent agent = setRunning(id, userId, false);
        engine.cancelAll(userId, id);
        if (sell && agent.getPosition().signum() > 0) order(agent, Side.SELL, agent.getPosition());
        engine.exclusively(() -> {
            find(id, userId).setStatus(Agent.Status.CLOSED);
            return null;
        });
        note(agent, "INFO", "Chiuso.");
        evaluated.remove(id);
        lastNote.remove(id);
    }

    @Scheduled(initialDelay = 10_000, fixedDelay = 5_000)
    void tick() {
        for (Agent agent : agents.findByStatus(Agent.Status.RUNNING)) {
            try {
                step(agent);
            } catch (OrderRejected e) {
                note(agent, "WARN", "Ordine non accettato: " + e.getMessage());
            } catch (RuntimeException e) {
                log.error("Agente {} in errore", agent.getId(), e);
            }
        }
    }

    void step(Agent agent) {
        BigDecimal price = engine.lastPrice(agent.getMarket());
        if (price == null || engine.isHalted(agent.getMarket())) return;
        BigDecimal equity = agent.equity(price);
        BigDecimal floor = agent.getBudget().multiply(BigDecimal.valueOf(100 - agent.getMaxLossPct())).movePointLeft(2);
        if (equity.compareTo(floor) <= 0) {
            setRunning(agent.getId(), agent.getUserId(), false);
            note(agent, "WARN", "Perdita massima del " + agent.getMaxLossPct() + "% raggiunta: vendo tutto e mi fermo.");
            if (agent.getPosition().signum() > 0) order(agent, Side.SELL, agent.getPosition());
            return;
        }
        long candle = Candles.minute(Instant.now()) / agent.getIntervalMin();
        Long previous = evaluated.put(agent.getId(), candle);
        if (previous != null && previous == candle) return;

        int needed = agent.getStrategy().warmup(agent.getParams());
        double[] closes = candles.closes(agent.getMarket(), agent.getIntervalMin(), Math.max(needed * 2, 60));
        if (closes.length < needed) {
            note(agent, "WAIT", "Aspetto dati: ho " + closes.length + " candele su " + needed + ".");
            return;
        }
        double value = price.doubleValue(), total = equity.doubleValue();
        double current = agent.getPosition().doubleValue() * value / total;
        double target = agent.getStrategy().exposure(closes, closes.length - 1, current, agent.getParams());
        double difference = (target - current) * total;
        if (Double.isNaN(target) || Math.abs(difference) < Math.max(1, total * 0.02)) {
            note(agent, "HOLD", "Nessun segnale: resto " + (current > 0.02 ? "investito." : "fermo."));
        } else if (difference > 0) {
            // Un margine per la commissione e per un prezzo un po' peggiore
            double spend = Math.min(difference, agent.getCash().doubleValue()) / 1.006;
            order(agent, Side.BUY, agent.getMarket().quantity(spend / value));
        } else {
            BigDecimal quantity = target == 0 ? agent.getPosition()
                    : agent.getMarket().quantity(-difference / value).min(agent.getPosition());
            order(agent, Side.SELL, quantity);
        }
    }

    private void order(Agent agent, Side side, BigDecimal quantity) {
        if (quantity.signum() <= 0) return;
        TradeOrder order = engine.place(NewOrder.market(agent.getUserId(), agent.getMarket(), side, quantity).by(agent.getId()));
        if (order.getFilled().signum() > 0) {
            BigDecimal average = order.getTraded().divide(order.getFilled(), agent.getMarket().priceDecimals, RoundingMode.HALF_UP);
            note(agent, side.name(), String.format(Locale.ITALY, "%s %s %s a %s €.", side == Side.BUY ? "Compro" : "Vendo",
                    order.getFilled().stripTrailingZeros().toPlainString().replace('.', ','), agent.getMarket().base,
                    String.format(Locale.ITALY, "%,." + agent.getMarket().priceDecimals + "f", average)));
        }
    }

    private void note(Agent agent, String kind, String message) {
        boolean repeated = message.equals(lastNote.put(agent.getId(), message));
        if (repeated && (kind.equals("HOLD") || kind.equals("WARN"))) return;
        jdbc.sql("insert into agent_log (agent_id, at, kind, message) values (:id, :at, :kind, :message)")
                .param("id", agent.getId()).param("at", OffsetDateTime.now(ZoneOffset.UTC)).param("kind", kind)
                .param("message", message.length() > 300 ? message.substring(0, 300) : message).update();
    }

    public List<LogLine> log(long id, long userId) {
        find(id, userId);
        return jdbc.sql("select at, kind, message from agent_log where agent_id = :id order by id desc limit 50").param("id", id)
                .query((rs, n) -> new LogLine(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getString(2), rs.getString(3)))
                .list();
    }
}
