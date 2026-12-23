package it.trinacria.price;

import static org.assertj.core.api.Assertions.assertThat;

import it.trinacria.TestBase;
import it.trinacria.market.Market;
import it.trinacria.market.TradeRepository;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;

/** CoinGecko gratuito a volte rifiuta: il sito deve partire lo stesso e rimettersi a posto da solo. */
class PastTest extends TestBase {

    /** Un CoinGecko finto che si può rendere occupato. */
    private static class Fake implements PriceSource {
        boolean busy = true;
        final List<String> asked = new ArrayList<>();

        @Override
        public Map<Market, Quote> quotes() {
            check();
            Map<Market, Quote> quotes = new EnumMap<>(Market.class);
            for (Market market : Market.values()) quotes.put(market, new Quote(50_000, 1));
            return quotes;
        }

        @Override
        public List<Point> history(Market market, int days) {
            asked.add(market + "/" + days);
            check();
            long now = Instant.now().getEpochSecond();
            List<Point> points = new ArrayList<>();
            for (int i = 288; i >= 0; i--) points.add(new Point(now - i * 300L, 50_000));
            return points;
        }

        private void check() {
            if (busy) throw new Unavailable("occupato", true);
        }
    }

    @Autowired TransactionTemplate tx;
    @Autowired TradeRepository trades;
    private final Fake source = new Fake();
    private Candles candles;
    private ReferencePrices reference;
    private Past past;

    @BeforeEach
    void setUp() {
        clean();
        candles = new Candles(jdbc, tx, trades);
        candles.load();
        reference = new ReferencePrices(source);
        reference.refresh();
        past = new Past(source, reference, candles, new PriceHistory(source, jdbc, tx));
    }

    @AfterEach
    void clean() {
        jdbc.sql("delete from candle").update();
        jdbc.sql("delete from price_history").update();
    }

    private int saved(String source) {
        return jdbc.sql("select count(*) from candle where source = :s").param("s", source).query(Integer.class).single();
    }

    @Test
    void ilPassatoSimulatoSparisceQuandoArrivanoIPrezziVeri() throws InterruptedException {
        past.open();
        candles.save();
        assertThat(candles.simulatedLastDay(Market.ETH)).isTrue();
        assertThat(saved("SIM")).isPositive();

        source.busy = false;
        for (int i = 0; i < Market.values().length; i++) past.completeOne();
        candles.save();
        for (Market market : Market.values()) {
            assertThat(candles.simulatedLastDay(market)).isFalse();
            assertThat(candles.list(market, 5, 300)).hasSizeGreaterThan(280)
                    .allSatisfy(c -> assertThat(c.close()).isEqualTo(50_000));
        }
        // Dopo un riavvio non devono tornare
        assertThat(saved("SIM")).isZero();
        assertThat(saved("REAL")).isPositive();
    }

    @Test
    void chiedeUnaCosaAllaVoltaEPoiPreparaIlLaboratorio() throws InterruptedException {
        past.open();
        source.asked.clear();
        past.completeOne();
        assertThat(source.asked).containsExactly("BTC/1");

        source.busy = false;
        for (int i = 0; i < 40; i++) past.completeOne();
        // Quattro grafici e dodici storici, ognuno chiesto una volta sola dopo il primo rifiuto
        assertThat(source.asked).hasSize(1 + 4 + 12).startsWith("BTC/1", "BTC/1", "ETH/1", "DOT/1", "ADA/1", "BTC/90");
    }

    @Test
    void ilTempoScadutoNonEUnaReteAssente() {
        assertThat(CoinGecko.slow(new ResourceAccessException("", new HttpConnectTimeoutException("scaduto")))).isTrue();
        assertThat(CoinGecko.slow(new ResourceAccessException("", new ConnectException("rete assente")))).isFalse();
    }

    @Test
    void siAspettaSoloSeIlPrezzoVeroPuoArrivare() {
        assertThat(reference.worthWaiting()).isTrue();
        source.busy = false;
        reference.refresh();
        assertThat(reference.worthWaiting()).isFalse();
        // Un rifiuto dopo il primo prezzo vero non ferma niente
        source.busy = true;
        reference.refresh();
        assertThat(reference.worthWaiting()).isFalse();
        assertThat(reference.get(Market.BTC).live()).isTrue();
    }
}
