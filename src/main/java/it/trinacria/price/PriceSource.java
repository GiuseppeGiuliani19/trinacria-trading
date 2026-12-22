package it.trinacria.price;

import it.trinacria.market.Market;
import java.util.List;
import java.util.Map;

/** Da dove arrivano i prezzi veri. */
public interface PriceSource {

    record Quote(double price, double change24h) {}

    record Point(long epochSecond, double price) {}

    /** I prezzi attuali; lancia {@link Unavailable} se il servizio non risponde. */
    Map<Market, Quote> quotes();

    List<Point> history(Market market, int days);

    class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message, null, false, false);
        }
    }
}
