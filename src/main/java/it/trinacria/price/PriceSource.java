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
        /** Il servizio c'è ma è occupato: tra poco conviene riprovare. */
        public final boolean busy;

        public Unavailable(String message) {
            this(message, false);
        }

        public Unavailable(String message, boolean busy) {
            super(message, null, false, false);
            this.busy = busy;
        }
    }
}
