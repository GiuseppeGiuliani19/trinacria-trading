package it.trinacria.market;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Libro degli ordini di un mercato: prima il prezzo migliore, a parità di prezzo l'ordine più vecchio.
 * Non è thread-safe di proposito: lo tocca solo il thread del motore ({@link TradingEngine}).
 */
public final class OrderBook {

    public record Resting(long id, long userId, Side side, BigDecimal price, BigDecimal remaining) {}

    public record Level(BigDecimal price, BigDecimal quantity) {}

    private final NavigableMap<BigDecimal, NavigableMap<Long, Resting>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<BigDecimal, NavigableMap<Long, Resting>> asks = new TreeMap<>();
    private final Map<Long, Resting> byId = new HashMap<>();

    private NavigableMap<BigDecimal, NavigableMap<Long, Resting>> side(Side side) {
        return side == Side.BUY ? bids : asks;
    }

    public void add(Resting order) {
        if (order.remaining().signum() <= 0) throw new IllegalArgumentException("Ordine senza quantità");
        if (byId.putIfAbsent(order.id(), order) != null) throw new IllegalStateException("Ordine già nel libro");
        // L'id cresce nel tempo: ordinare per id equivale a ordinare per arrivo
        side(order.side()).computeIfAbsent(order.price(), p -> new TreeMap<>()).put(order.id(), order);
    }

    public Resting remove(long id) {
        Resting order = byId.remove(id);
        if (order != null) {
            var levels = side(order.side());
            var level = levels.get(order.price());
            level.remove(id);
            if (level.isEmpty()) levels.remove(order.price());
        }
        return order;
    }

    /** Toglie la quantità scambiata; l'ordine esaurito esce dal libro, gli altri tengono il loro posto in fila. */
    public void reduce(long id, BigDecimal quantity) {
        Resting order = byId.get(id);
        BigDecimal left = order.remaining().subtract(quantity);
        if (left.signum() < 0) throw new IllegalArgumentException("Scambiato più del disponibile");
        if (left.signum() == 0) {
            remove(id);
            return;
        }
        Resting updated = new Resting(id, order.userId(), order.side(), order.price(), left);
        byId.put(id, updated);
        side(order.side()).get(order.price()).put(id, updated);
    }

    /** Il primo della fila dal lato indicato, o null. */
    public Resting best(Side side) {
        var first = side(side).firstEntry();
        return first == null ? null : first.getValue().firstEntry().getValue();
    }

    /** Vero se un nuovo ordine a questo prezzo limite troverebbe subito una controparte. */
    public boolean crosses(Side taker, BigDecimal limit) {
        return crosses(taker, limit, best(taker.opposite()));
    }

    public static boolean crosses(Side taker, BigDecimal limit, Resting maker) {
        if (maker == null) return false;
        int compared = limit.compareTo(maker.price());
        return taker == Side.BUY ? compared >= 0 : compared <= 0;
    }

    /**
     * Il prezzo peggiore da accettare per scambiare tutta la quantità con gli ordini degli altri.
     * Se non basta, il prezzo dell'ultimo ordine utile; null se non c'è nessuna controparte.
     */
    public BigDecimal sweepPrice(Side taker, BigDecimal quantity, long userId) {
        BigDecimal missing = quantity, worst = null;
        for (var level : side(taker.opposite()).entrySet()) {
            for (Resting order : level.getValue().values()) {
                if (order.userId() == userId) continue;
                worst = level.getKey();
                missing = missing.subtract(order.remaining());
                if (missing.signum() <= 0) return worst;
            }
        }
        return worst;
    }

    public List<Level> levels(Side side, int depth) {
        List<Level> result = new ArrayList<>();
        for (var level : side(side).entrySet()) {
            if (result.size() == depth) break;
            result.add(new Level(level.getKey(), level.getValue().values().stream()
                    .map(Resting::remaining).reduce(BigDecimal.ZERO, BigDecimal::add)));
        }
        return result;
    }

    public Map<Long, Resting> orders() {
        return Map.copyOf(byId);
    }

    public int size() {
        return byId.size();
    }
}
