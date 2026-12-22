package it.trinacria.market;

import java.util.List;

/** Fotografia immutabile del libro: la leggono gli altri thread senza toccare quello vero. */
public record BookSnapshot(List<OrderBook.Level> bids, List<OrderBook.Level> asks) {
    public static final BookSnapshot EMPTY = new BookSnapshot(List.of(), List.of());

    static BookSnapshot of(OrderBook book) {
        return new BookSnapshot(book.levels(Side.BUY, 20), book.levels(Side.SELL, 20));
    }
}
