package it.trinacria.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.trinacria.TestBase;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class TradingEngineTest extends TestBase {

    @Autowired OrderRepository orders;
    @Autowired TradeRepository trades;

    private TradeOrder limit(long user, Side side, String price, String quantity) {
        return engine.place(NewOrder.limit(user, Market.BTC, side, dec(price), dec(quantity)));
    }

    private TradeOrder reload(TradeOrder order) {
        return orders.findById(order.getId()).orElseThrow();
    }

    private void rejected(String part, org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(OrderRejected.class).hasMessageContaining(part);
    }

    @Test
    void loScambioAvvienePrezzoDiChiAspettavaEPagaChiArriva() {
        long seller = trader("0", "1"), buyer = trader("10000", "0");
        TradeOrder sell = limit(seller, Side.SELL, "40000", "0.1");
        assertAmount(seller, Asset.BTC, "1", "0.1");

        TradeOrder buy = limit(buyer, Side.BUY, "41000", "0.1");

        assertThat(buy.getStatus()).isEqualTo(TradeOrder.Status.FILLED);
        assertThat(reload(sell).getStatus()).isEqualTo(TradeOrder.Status.FILLED);
        // 0,1 BTC a 40.000 = 4.000 €, più 4 € di commissione per chi compra subito
        assertAmount(buyer, Asset.EUR, "5996", "0");
        assertAmount(buyer, Asset.BTC, "0.1", "0");
        assertAmount(seller, Asset.EUR, "4000", "0");
        assertAmount(seller, Asset.BTC, "0.9", "0");
        assertThat(balance(buyer, Asset.BTC).getCost()).isEqualByComparingTo("4004");
    }

    @Test
    void unEsecuzioneParzialeLasciaIlRestoNelLibro() {
        long seller = trader("0", "1"), buyer = trader("10000", "0");
        limit(seller, Side.SELL, "40000", "0.04");
        TradeOrder buy = limit(buyer, Side.BUY, "40000", "0.1");
        assertThat(buy.getStatus()).isEqualTo(TradeOrder.Status.OPEN);
        assertThat(buy.getFilled()).isEqualByComparingTo("0.04");
        // Restano impegnati solo 0,06 BTC a 40.000: chi aspetta non paga commissioni
        assertAmount(buyer, Asset.EUR, "8398.4", "2400");
        assertThat(engine.book(Market.BTC).bids().getFirst().quantity()).isEqualByComparingTo("0.06");
        engine.cancel(buy.getId(), buyer);
        assertAmount(buyer, Asset.EUR, "8398.4", "0");
    }

    @Test
    void unOrdineAMercatoNonAccettaPrezziAssurdi() {
        long seller = trader("0", "2"), buyer = trader("100000", "0");
        limit(seller, Side.SELL, "40000", "0.1");
        limit(seller, Side.SELL, "41000", "0.1");
        limit(seller, Side.SELL, "55000", "1");
        TradeOrder order = engine.place(NewOrder.market(buyer, Market.BTC, Side.BUY, dec("1")));
        assertThat(order.getFilled()).isEqualByComparingTo("0.2");
        assertThat(order.getStatus()).isEqualTo(TradeOrder.Status.CANCELLED);
        assertThat(order.getNote()).contains("solo in parte");
        assertAmount(buyer, Asset.EUR, "91891.9", "0");
        rejected("nessuna controparte", () -> engine.place(NewOrder.market(buyer, Market.BTC, Side.SELL, dec("0.1"))));
    }

    @Test
    void nessunoScambiaConSeStesso() {
        long user = trader("10000", "1"), other = trader("0", "1");
        TradeOrder mine = limit(user, Side.SELL, "40000", "0.1");
        limit(other, Side.SELL, "40000", "0.1");
        TradeOrder buy = limit(user, Side.BUY, "40000", "0.1");
        assertThat(reload(mine).getStatus()).isEqualTo(TradeOrder.Status.CANCELLED);
        assertThat(buy.getStatus()).isEqualTo(TradeOrder.Status.FILLED);
        assertThat(trades.findTop50ByMarketOrderByIdDesc(Market.BTC).getFirst().getSellerId()).isEqualTo(other);
        assertAmount(user, Asset.BTC, "1.1", "0");
    }

    @Test
    void gliOrdiniSbagliatiVengonoRifiutatiSenzaToccareISoldi() {
        long user = trader("1000", "0.5");
        rejected("maggiore di zero", () -> limit(user, Side.BUY, "40000", "0"));
        rejected("maggiore di zero", () -> limit(user, Side.BUY, "40000", "-1"));
        rejected("maggiore di zero", () -> limit(user, Side.BUY, "-40000", "0.01"));
        rejected("5 decimali", () -> limit(user, Side.BUY, "40000", "0.000001"));
        rejected("2 decimali", () -> limit(user, Side.BUY, "40000.001", "0.01"));
        rejected("minimo vale 1", () -> limit(user, Side.BUY, "40000", "0.00001"));
        rejected("troppo grande", () -> limit(user, Side.BUY, "40000", "1E+30"));
        rejected("Numero non valido", () -> limit(user, Side.BUY, "40000", "1E+1000000000"));
        rejected("Numero non valido", () -> limit(user, Side.BUY, "40000", "1E-1000000000"));
        rejected("troppo lontano", () -> limit(user, Side.BUY, "1000", "0.01"));
        rejected("troppo lontano", () -> limit(user, Side.SELL, "900000", "0.01"));
        rejected("abbastanza euro", () -> limit(user, Side.BUY, "40000", "0.025"));
        rejected("abbastanza BTC", () -> limit(user, Side.SELL, "40000", "0.6"));
        assertAmount(user, Asset.EUR, "1000", "0");
        assertAmount(user, Asset.BTC, "0.5", "0");
    }

    @Test
    void lOrdineDiUnAltroPerMeNonEsiste() {
        long owner = trader("10000", "0"), thief = trader("10000", "0");
        TradeOrder order = limit(owner, Side.BUY, "39000", "0.1");
        assertThatThrownBy(() -> engine.cancel(order.getId(), thief)).isInstanceOf(TradingEngine.NotFound.class);
        assertThat(engine.cancelAll(thief, null)).isZero();
        assertThat(reload(order).getStatus()).isEqualTo(TradeOrder.Status.OPEN);
    }

    @Test
    void unMercatoSospesoNonAccettaOrdiniMaLasciaAnnullare() {
        long user = trader("10000", "0");
        TradeOrder order = limit(user, Side.BUY, "39000", "0.1");
        engine.setHalted(Market.BTC, true);
        try {
            rejected("sospeso", () -> limit(user, Side.BUY, "39000", "0.1"));
            assertThat(engine.cancel(order.getId(), user).getStatus()).isEqualTo(TradeOrder.Status.CANCELLED);
        } finally {
            engine.setHalted(Market.BTC, false);
        }
    }

    @Test
    void loStessoInvioRipetutoCreaUnSoloOrdine() throws Exception {
        long user = trader("10000", "0");
        NewOrder request = new NewOrder(user, null, Market.BTC, Side.BUY, TradeOrder.Type.LIMIT, dec("39000"), dec("0.01"), "stesso-codice");
        List<TradeOrder> results = together(20, () -> engine.place(request));
        assertThat(results).extracting(TradeOrder::getId).containsOnly(results.getFirst().getId());
        assertAmount(user, Asset.EUR, "10000", "390");
    }

    @Test
    void centoOrdiniInsiemeNonSpendonoPiuDiQuelloCheCE() throws Exception {
        long user = trader("1000", "0");
        List<TradeOrder> results = together(100, () -> {
            try {
                return limit(user, Side.BUY, "39000", "0.01");
            } catch (OrderRejected e) {
                return null;
            }
        });
        // Ogni ordine impegna 390 €: con 1.000 € ce ne stanno due
        assertThat(results.stream().filter(java.util.Objects::nonNull)).hasSize(2);
        assertAmount(user, Asset.EUR, "1000", "780");
    }

    @Test
    void migliaiaDiOrdiniInsiemeEIContiTornanoSempre() throws Exception {
        long[] users = new long[8];
        for (int i = 0; i < users.length; i++) users[i] = trader("20000", "1");
        BigDecimal euroBefore = total(users, Asset.EUR), btcBefore = total(users, Asset.BTC);
        long tradesBefore = trades.count();
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                int seed = t;
                all.add(pool.submit(() -> {
                    Random random = new Random(seed);
                    for (int i = 0; i < 250; i++) {
                        long user = users[random.nextInt(users.length)];
                        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
                        BigDecimal quantity = BigDecimal.valueOf(1 + random.nextInt(4000), 5);
                        try {
                            switch (random.nextInt(10)) {
                                case 0 -> engine.cancelAll(user, null);
                                case 1, 2 -> engine.place(NewOrder.market(user, Market.BTC, side, quantity));
                                default -> engine.place(NewOrder.limit(user, Market.BTC, side,
                                        BigDecimal.valueOf(3_990_000 + random.nextInt(20_000), 2), quantity));
                            }
                        } catch (OrderRejected expected) {
                            // Fondi finiti o nessuna controparte: fa parte del gioco
                        }
                    }
                }));
            }
            for (Future<?> future : all) future.get();
        }
        assertThat(trades.count() - tradesBefore).isGreaterThan(300);
        assertThat(auditor.run().ok()).isTrue();
        assertThat(total(users, Asset.BTC)).isEqualByComparingTo(btcBefore);
        assertThat(total(users, Asset.EUR)).isLessThan(euroBefore);

        // Il libro in memoria è identico a quello nel database, e nessun prezzo è rimasto incrociato
        Map<Long, BigDecimal> memory = new HashMap<>();
        engine.exclusively(() -> {
            engine.bookOrders(Market.BTC).forEach(o -> memory.put(o.id(), o.remaining().stripTrailingZeros()));
            return null;
        });
        Map<Long, BigDecimal> stored = new HashMap<>();
        orders.findByMarketAndStatus(Market.BTC, TradeOrder.Status.OPEN).forEach(o -> stored.put(o.getId(), o.remaining().stripTrailingZeros()));
        assertThat(memory).isEqualTo(stored).isNotEmpty();
        var book = engine.book(Market.BTC);
        if (!book.asks().isEmpty() && !book.bids().isEmpty()) {
            assertThat(book.asks().getFirst().price()).isGreaterThan(book.bids().getFirst().price());
        }
    }

    @Test
    void seIlDatabaseSiFermaAMetaNonRestaNiente() {
        long seller = trader("0", "1"), buyer = trader("10000", "0");
        TradeOrder sell = limit(seller, Side.SELL, "40000", "0.1");
        jdbc.sql("alter table ledger_entry add constraint guasto check (user_id <> " + buyer + " or asset <> 'BTC')").update();
        try {
            assertThatThrownBy(() -> limit(buyer, Side.BUY, "40000", "0.05")).isNotInstanceOf(OrderRejected.class);
        } finally {
            jdbc.sql("alter table ledger_entry drop constraint guasto").update();
        }
        assertAmount(buyer, Asset.EUR, "10000", "0");
        assertThat(reload(sell).getFilled()).isEqualByComparingTo("0");
        // Il libro si è riallineato da solo: lo stesso acquisto ora funziona
        assertThat(limit(buyer, Side.BUY, "40000", "0.1").getStatus()).isEqualTo(TradeOrder.Status.FILLED);
    }

    private BigDecimal total(long[] users, Asset asset) {
        BigDecimal sum = BigDecimal.ZERO;
        for (long user : users) sum = sum.add(balance(user, asset).getAmount());
        return sum;
    }

    private static <T> List<T> together(int times, Callable<T> action) throws Exception {
        try (var pool = Executors.newFixedThreadPool(20)) {
            List<T> results = new ArrayList<>();
            for (Future<T> future : pool.invokeAll(java.util.Collections.nCopies(times, action))) results.add(future.get());
            return results;
        }
    }
}
