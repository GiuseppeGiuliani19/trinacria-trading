package it.trinacria.market;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
public class TradeOrder {

    public enum Type { LIMIT, MARKET }

    public enum Status { OPEN, FILLED, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "trade_order_seq")
    @SequenceGenerator(name = "trade_order_seq", allocationSize = 50)
    private Long id;
    private long userId;
    private Long agentId;
    @Enumerated(EnumType.STRING)
    private Market market;
    @Enumerated(EnumType.STRING)
    private Side side;
    @Enumerated(EnumType.STRING)
    private Type type;
    private BigDecimal price;
    private BigDecimal quantity;
    private BigDecimal filled = BigDecimal.ZERO;
    /** Euro scambiati finora: diviso per {@code filled} dà il prezzo medio. */
    private BigDecimal traded = BigDecimal.ZERO;
    /** Quanto resta impegnato sul conto: euro per un acquisto, crypto per una vendita. */
    private BigDecimal reserved;
    @Enumerated(EnumType.STRING)
    private Status status = Status.OPEN;
    private String clientId;
    private String note;
    private Instant createdAt = Instant.now();
    private Instant closedAt;

    protected TradeOrder() {}

    TradeOrder(NewOrder request, BigDecimal limit, BigDecimal reserved) {
        this.userId = request.userId();
        this.agentId = request.agentId();
        this.market = request.market();
        this.side = request.side();
        this.type = request.type();
        this.price = limit;
        this.quantity = request.quantity();
        this.reserved = reserved;
        this.clientId = request.clientId();
    }

    void fill(BigDecimal amount, BigDecimal value) {
        filled = filled.add(amount);
        traded = traded.add(value);
        if (remaining().signum() == 0) close(Status.FILLED, null);
    }

    void close(Status result, String why) {
        status = result;
        note = why;
        closedAt = Instant.now();
    }

    void setReserved(BigDecimal reserved) {
        this.reserved = reserved;
    }

    public BigDecimal remaining() {
        return quantity.subtract(filled);
    }

    public Long getId() { return id; }
    public long getUserId() { return userId; }
    public Long getAgentId() { return agentId; }
    public Market getMarket() { return market; }
    public Side getSide() { return side; }
    public Type getType() { return type; }
    public BigDecimal getPrice() { return price; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getFilled() { return filled; }
    public BigDecimal getTraded() { return traded; }
    public BigDecimal getReserved() { return reserved; }
    public Status getStatus() { return status; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getClosedAt() { return closedAt; }
}
