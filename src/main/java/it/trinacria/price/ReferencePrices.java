package it.trinacria.price;

import it.trinacria.market.Market;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** L'ultimo prezzo reale conosciuto, aggiornato ogni minuto. */
@Service
public class ReferencePrices {

    /** {@code live}: letto da CoinGecko; altrimenti è un valore di riserva scritto nel codice. */
    public record Reference(double price, double change24h, Instant at, boolean live) {}

    private static final Logger log = LoggerFactory.getLogger(ReferencePrices.class);
    private final PriceSource source;
    private final Map<Market, Reference> prices = new ConcurrentHashMap<>();
    private volatile String problem;
    private volatile boolean busy;

    ReferencePrices(PriceSource source) {
        this.source = source;
    }

    @Scheduled(fixedDelayString = "PT1M")
    public synchronized void refresh() {
        try {
            Instant now = Instant.now();
            source.quotes().forEach((market, q) -> prices.put(market, new Reference(q.price(), q.change24h(), now, true)));
            problem = null;
            busy = false;
        } catch (PriceSource.Unavailable e) {
            if (!e.getMessage().equals(problem)) log.warn("Prezzi reali non aggiornati: {}", e.getMessage());
            problem = e.getMessage();
            busy = e.busy;
        }
        for (Market market : Market.values()) {
            prices.putIfAbsent(market, new Reference(market.fallbackPrice.doubleValue(), 0, Instant.now(), false));
        }
    }

    /** Null finché non è finito il primo tentativo. */
    public Reference get(Market market) {
        return prices.get(market);
    }

    /** Il prezzo vero non è mai arrivato, ma solo perché il servizio è occupato. */
    public boolean worthWaiting() {
        return busy && prices.values().stream().noneMatch(Reference::live);
    }

    /** Perché l'ultimo aggiornamento è fallito, o null se è andato bene. */
    public String problem() {
        return problem;
    }
}
