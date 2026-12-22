package it.trinacria.market;

/** Ordine non valido: il messaggio è scritto per chi usa il sito. */
public class OrderRejected extends RuntimeException {
    public OrderRejected(String message) {
        super(message, null, false, false);
    }
}
