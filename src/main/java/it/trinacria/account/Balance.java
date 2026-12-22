package it.trinacria.account;

import it.trinacria.market.Asset;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Saldo di un utente in una valuta. {@code reserved} è la parte impegnata negli ordini aperti. */
@Entity
public class Balance {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long userId;
    @Enumerated(EnumType.STRING)
    private Asset asset;
    private BigDecimal amount = BigDecimal.ZERO;
    private BigDecimal reserved = BigDecimal.ZERO;
    /** Quanto è costato, in euro, ciò che è ancora sul conto. */
    private BigDecimal cost = BigDecimal.ZERO;
    @Version
    private long version;

    protected Balance() {}

    public Balance(long userId, Asset asset) {
        this.userId = userId;
        this.asset = asset;
    }

    public BigDecimal available() {
        return amount.subtract(reserved);
    }

    public void reserve(BigDecimal value) {
        reserved = reserved.add(value);
    }

    public void release(BigDecimal value) {
        reserved = reserved.subtract(value);
    }

    public void move(BigDecimal value) {
        amount = amount.add(value);
    }

    /** Da chiamare prima di {@link #move}: aggiorna il costo di carico. */
    public void bought(BigDecimal euro) {
        cost = cost.add(euro);
    }

    public void sold(BigDecimal quantity) {
        if (amount.signum() > 0) {
            cost = cost.subtract(cost.multiply(quantity).divide(amount, 8, RoundingMode.HALF_UP)).max(BigDecimal.ZERO);
        }
    }

    public long getUserId() { return userId; }
    public Asset getAsset() { return asset; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getReserved() { return reserved; }
    public BigDecimal getCost() { return cost; }
}
