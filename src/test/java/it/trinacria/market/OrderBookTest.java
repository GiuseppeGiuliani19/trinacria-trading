package it.trinacria.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private final OrderBook book = new OrderBook();

    private void add(long id, long user, Side side, String price, String quantity) {
        book.add(new OrderBook.Resting(id, user, side, new BigDecimal(price), new BigDecimal(quantity)));
    }

    @Test
    void primaIlPrezzoMigliorePoiChiEArrivatoPrima() {
        add(1, 10, Side.SELL, "101", "1");
        add(2, 11, Side.SELL, "100", "1");
        add(3, 12, Side.SELL, "100", "1");
        add(4, 13, Side.BUY, "98", "1");
        add(5, 14, Side.BUY, "99", "1");
        assertThat(book.best(Side.SELL).id()).isEqualTo(2);
        assertThat(book.best(Side.BUY).id()).isEqualTo(5);
        book.remove(2);
        assertThat(book.best(Side.SELL).id()).isEqualTo(3);
        book.remove(3);
        assertThat(book.best(Side.SELL).id()).isEqualTo(1);
    }

    @Test
    void chiVieneEseguitoInParteTieneIlPosto() {
        add(1, 10, Side.SELL, "100", "2");
        add(2, 11, Side.SELL, "100", "2");
        book.reduce(1, new BigDecimal("0.5"));
        assertThat(book.best(Side.SELL)).extracting("id", "remaining").containsExactly(1L, new BigDecimal("1.5"));
        assertThat(book.levels(Side.SELL, 5)).singleElement().satisfies(level ->
                assertThat(level.quantity()).isEqualByComparingTo("3.5"));
        book.reduce(1, new BigDecimal("1.5"));
        assertThat(book.best(Side.SELL).id()).isEqualTo(2);
        assertThatThrownBy(() -> book.reduce(2, new BigDecimal("2.1"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ilPrezzoPerTuttaLaQuantitaSaltaIPropriOrdini() {
        add(1, 10, Side.SELL, "100", "1");
        add(2, 99, Side.SELL, "101", "5");
        add(3, 10, Side.SELL, "102", "1");
        assertThat(book.sweepPrice(Side.BUY, new BigDecimal("1"), 99)).isEqualByComparingTo("100");
        assertThat(book.sweepPrice(Side.BUY, new BigDecimal("2"), 99)).isEqualByComparingTo("102");
        assertThat(book.sweepPrice(Side.BUY, new BigDecimal("50"), 99)).isEqualByComparingTo("102");
        assertThat(book.sweepPrice(Side.SELL, BigDecimal.ONE, 99)).isNull();
    }

    @Test
    void iPrezziSiIncrocianoSoloSeConvieneAEntrambi() {
        add(1, 10, Side.SELL, "100", "1");
        assertThat(book.crosses(Side.BUY, new BigDecimal("99.99"))).isFalse();
        assertThat(book.crosses(Side.BUY, new BigDecimal("100.00"))).isTrue();
        assertThat(book.crosses(Side.SELL, new BigDecimal("1"))).isFalse();
    }
}
