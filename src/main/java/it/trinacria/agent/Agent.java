package it.trinacria.agent;

import it.trinacria.lab.Strategy;
import it.trinacria.market.Market;
import it.trinacria.market.Side;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/** Agente di un utente: opera sul suo conto, ma solo entro il budget. Lo modifica solo il thread del motore. */
@Entity
public class Agent {

    public enum Status { RUNNING, PAUSED, CLOSED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long userId;
    private String name;
    @Enumerated(EnumType.STRING)
    private Market market;
    @Enumerated(EnumType.STRING)
    private Strategy strategy;
    @Convert(converter = ParamsConverter.class)
    private Map<String, Integer> params;
    private int intervalMin;
    @Enumerated(EnumType.STRING)
    private Status status = Status.RUNNING;
    private BigDecimal budget;
    /** Euro del budget non investiti; insieme a {@code position} dice quanto vale l'agente. */
    private BigDecimal cash;
    private BigDecimal position = BigDecimal.ZERO;
    private long trades;
    private int maxLossPct;
    private Instant createdAt = Instant.now();

    protected Agent() {}

    public Agent(long userId, String name, Market market, Strategy strategy, Map<String, Integer> params,
                 int intervalMin, BigDecimal budget, int maxLossPct) {
        this.userId = userId;
        this.name = name;
        this.market = market;
        this.strategy = strategy;
        this.params = params;
        this.intervalMin = intervalMin;
        this.budget = budget;
        this.cash = budget;
        this.maxLossPct = maxLossPct;
    }

    /** {@code euro}: speso con la commissione per un acquisto, incassato al netto per una vendita. */
    public void applyFill(Side side, BigDecimal quantity, BigDecimal euro) {
        if (side == Side.BUY) {
            position = position.add(quantity);
            cash = cash.subtract(euro);
        } else {
            position = position.subtract(quantity);
            cash = cash.add(euro);
        }
        trades++;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public BigDecimal equity(BigDecimal price) {
        return cash.add(position.multiply(price));
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public String getName() { return name; }
    public Market getMarket() { return market; }
    public Strategy getStrategy() { return strategy; }
    public Map<String, Integer> getParams() { return params; }
    public int getIntervalMin() { return intervalMin; }
    public Status getStatus() { return status; }
    public BigDecimal getBudget() { return budget; }
    public BigDecimal getCash() { return cash; }
    public BigDecimal getPosition() { return position; }
    public long getTrades() { return trades; }
    public int getMaxLossPct() { return maxLossPct; }
    public Instant getCreatedAt() { return createdAt; }
}
