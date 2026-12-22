package it.trinacria.account;

import it.trinacria.market.Asset;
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
public class LedgerEntry {

    public enum Kind { DEPOSIT, TRADE, FEE }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "ledger_entry_seq")
    @SequenceGenerator(name = "ledger_entry_seq", allocationSize = 50)
    private Long id;
    private long txn;
    @Enumerated(EnumType.STRING)
    private Kind kind;
    private long userId;
    @Enumerated(EnumType.STRING)
    private Asset asset;
    private BigDecimal amount;
    private Long tradeId;
    private Instant createdAt = Instant.now();

    protected LedgerEntry() {}

    public LedgerEntry(long txn, Kind kind, long userId, Asset asset, BigDecimal amount, Long tradeId) {
        this.txn = txn;
        this.kind = kind;
        this.userId = userId;
        this.asset = asset;
        this.amount = amount;
        this.tradeId = tradeId;
    }

    public Long getId() { return id; }
    public long getTxn() { return txn; }
    public Kind getKind() { return kind; }
    public Asset getAsset() { return asset; }
    public BigDecimal getAmount() { return amount; }
    public Long getTradeId() { return tradeId; }
    public Instant getCreatedAt() { return createdAt; }
}
