package it.trinacria.price;

import it.trinacria.market.Market;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * I prezzi passati, per il grafico e per il laboratorio. CoinGecko gratuito accetta poche richieste: quel che
 * non arriva all'apertura si chiede con calma, una cosa alla volta.
 */
@Service
public class Past {

    private static final Logger log = LoggerFactory.getLogger(Past.class);
    private final PriceSource source;
    private final ReferencePrices reference;
    private final Candles candles;
    private final PriceHistory history;
    private final Random random = new Random();
    private volatile boolean open;

    Past(PriceSource source, ReferencePrices reference, Candles candles, PriceHistory history) {
        this.source = source;
        this.reference = reference;
        this.candles = candles;
        this.history = history;
    }

    /** Il grafico parte con le ultime 24 ore: vere, o simulate finché quelle vere non arrivano. */
    public void open() throws InterruptedException {
        for (Market market : Market.values()) {
            if (candles.countLastDay(market) > 200) continue;
            try {
                candles.backfill(market, source.history(market, 1), Candles.Source.REAL);
                Thread.sleep(1500);
            } catch (PriceSource.Unavailable e) {
                log.info("Storico di {} non disponibile, per ora è simulato: {}", market, e.getMessage());
                candles.backfill(market, invented(reference.get(market).price()), Candles.Source.SIM);
            }
        }
        open = true;
    }

    @Scheduled(fixedDelayString = "PT20S")
    void next() {
        if (open) completeOne();
    }

    /** Prima il grafico, poi gli storici del laboratorio che nessuno ha ancora chiesto. */
    void completeOne() {
        try {
            for (Market market : Market.values()) {
                if (!candles.simulatedLastDay(market)) continue;
                candles.replaceSimulated(market, source.history(market, 1));
                log.info("Arrivati i prezzi veri delle ultime 24 ore di {}", market);
                return;
            }
            for (int days : new int[] {90, 30, 365}) {
                for (Market market : Market.values()) {
                    if (history.saved(market, days)) continue;
                    history.load(market, days);
                    return;
                }
            }
        } catch (PriceSource.Unavailable e) {
            log.debug("Storico non ancora disponibile: {}", e.getMessage());
        }
    }

    private List<PriceSource.Point> invented(double end) {
        List<PriceSource.Point> points = new ArrayList<>();
        double price = end;
        long now = Instant.now().getEpochSecond();
        for (int i = 1; i <= 288; i++) {
            points.addFirst(new PriceSource.Point(now - i * 300L, price));
            price *= 1 + random.nextGaussian() * 0.0012;
        }
        return points;
    }
}
