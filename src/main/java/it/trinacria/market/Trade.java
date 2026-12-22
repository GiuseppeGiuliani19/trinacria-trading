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
public class Trade {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "trade_seq")
    @SequenceGenerator(name = "trade_seq", allocationSize = 50)
    private Long id;
    @Enumerated(EnumType.STRING)
    private Market market;
    private BigDecimal price;
    private BigDecimal quantity;
    private BigDecimal fee;
    @Enumerated(EnumType.STRING)
    private Side takerSide;
    private long buyOrderId;
    private long sellOrderId;
    private long buyerId;
    private long sellerId;
    private Instant executedAt = Instant.now();

    protected Trade() {}

    Trade(TradeOrder buy, TradeOrder sell, Side takerSide, BigDecimal price, BigDecimal quantity, BigDecimal fee) {
        this.market = buy.getMarket();
        this.price = price;
        this.quantity = quantity;
        this.fee = fee;
        this.takerSide = takerSide;
        this.buyOrderId = buy.getId();
        this.sellOrderId = sell.getId();
        this.buyerId = buy.getUserId();
        this.sellerId = sell.getUserId();
    }

    public Long getId() { return id; }
    public Market getMarket() { return market; }
    public BigDecimal getPrice() { return price; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getFee() { return fee; }
    public Side getTakerSide() { return takerSide; }
    public long getBuyerId() { return buyerId; }
    public long getSellerId() { return sellerId; }
    public Instant getExecutedAt() { return executedAt; }
}
