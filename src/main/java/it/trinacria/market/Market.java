package it.trinacria.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Optional;

/** I mercati, tutti contro euro. Decimali del prezzo + decimali della quantità ≤ 8: così ogni importo è esatto. */
public enum Market {
    BTC(Asset.BTC, "Bitcoin", "bitcoin", 2, 5, "42000"),
    ETH(Asset.ETH, "Ethereum", "ethereum", 2, 4, "1400"),
    DOT(Asset.DOT, "Polkadot", "polkadot", 5, 2, "0.5"),
    ADA(Asset.ADA, "Cardano", "cardano", 5, 2, "0.11");

    public final Asset base;
    public final String label;
    public final String coinGeckoId;
    public final int priceDecimals;
    public final int quantityDecimals;
    /** Usato solo se al primo avvio CoinGecko non risponde. */
    public final BigDecimal fallbackPrice;

    Market(Asset base, String label, String coinGeckoId, int priceDecimals, int quantityDecimals, String fallbackPrice) {
        this.base = base;
        this.label = label;
        this.coinGeckoId = coinGeckoId;
        this.priceDecimals = priceDecimals;
        this.quantityDecimals = quantityDecimals;
        this.fallbackPrice = new BigDecimal(fallbackPrice);
    }

    public String symbol() {
        return name() + "-EUR";
    }

    public static Optional<Market> of(String symbol) {
        return Arrays.stream(values()).filter(m -> m.symbol().equals(symbol)).findFirst();
    }

    /** Il prezzo valido più vicino. */
    public BigDecimal price(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(priceDecimals, RoundingMode.HALF_UP);
        return rounded.max(BigDecimal.ONE.movePointLeft(priceDecimals));
    }

    public BigDecimal quantity(double value) {
        return BigDecimal.valueOf(Math.max(0, value)).setScale(quantityDecimals, RoundingMode.DOWN);
    }
}
