package it.trinacria.agent;

import it.trinacria.TradingProperties;
import it.trinacria.account.BalanceRepository;
import it.trinacria.market.Asset;
import it.trinacria.market.Market;
import it.trinacria.market.NewOrder;
import it.trinacria.market.OrderRejected;
import it.trinacria.market.Side;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.Candles;
import it.trinacria.price.PriceSource;
import it.trinacria.price.ReferencePrices;
import it.trinacria.security.AppUser;
import it.trinacria.security.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gli agenti di sistema, che tengono vivo il mercato: c'è sempre qualcuno con cui scambiare.
 *
 * <p>Bob esplora i prezzi reali e li comunica ad Alice; Alice conosce il mondo solo attraverso Bob e tiene in vendita
 * e in acquisto offerte attorno a quel prezzo. Rosalia, Turi e Agata comprano e vendono, ognuno a modo suo.
 */
@Component
public class Crew {

    public enum Member {
        ALICE("Alice", "Fa il mercato", "Tiene sempre offerte di acquisto e di vendita attorno al prezzo che le dice Bob."),
        BOB("Bob", "Esplora i prezzi reali", "Legge i prezzi veri da CoinGecko e avvisa Alice quando il mercato si allontana."),
        ROSALIA("Rosalia", "Compra e vende senza schema", "Piccoli ordini casuali, come tante persone diverse."),
        TURI("Turi", "Segue la tendenza", "Compra quello che sale e vende quello che scende."),
        AGATA("Agata", "Va contro tendenza", "Compra dopo i ribassi e vende dopo i rialzi.");

        public final String label, role, description;

        Member(String label, String role, String description) {
            this.label = label;
            this.role = role;
            this.description = description;
        }
    }

    public record Activity(String lastAction, Instant at, long actions) {}

    private record Belief(double price, Instant at) {}

    private static final Logger log = LoggerFactory.getLogger(Crew.class);
    /** Oltre questo scarto dal prezzo reale Bob dà l'allarme. */
    private static final double ALARM = 0.004;
    private static final BigDecimal MAKER_FUNDS = new BigDecimal("500000"), TRADER_FUNDS = new BigDecimal("50000");

    private final TradingEngine engine;
    private final UserRepository users;
    private final BalanceRepository balances;
    private final ReferencePrices reference;
    private final PriceSource source;
    private final Candles candles;
    private final Messages messages;
    private final boolean enabled;
    // Quello predefinito di Java manca nelle versioni ridotte, come quella usata da Docker
    private final RandomGenerator random = new Random();

    private final Map<Member, Long> ids = new EnumMap<>(Member.class);
    private final Map<Member, Activity> activity = new ConcurrentHashMap<>();
    private volatile boolean ready;

    // Memoria di Bob
    private final Map<Market, Double> told = new ConcurrentHashMap<>();
    private final Map<Market, Boolean> alarmed = new ConcurrentHashMap<>();
    // Memoria di Alice: solo ciò che le ha detto Bob
    private record Tip(Market market, double price, boolean urgent) {}
    private final Queue<Tip> aliceInbox = new ConcurrentLinkedQueue<>();
    private final Map<Market, Belief> aliceBeliefs = new ConcurrentHashMap<>();
    private final Map<Market, Double> aliceDrift = new ConcurrentHashMap<>();

    Crew(TradingEngine engine, UserRepository users, BalanceRepository balances, ReferencePrices reference,
         PriceSource source, Candles candles, Messages messages, TradingProperties settings) {
        this.engine = engine;
        this.users = users;
        this.balances = balances;
        this.reference = reference;
        this.source = source;
        this.candles = candles;
        this.messages = messages;
        this.enabled = settings.crew();
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void start() throws InterruptedException {
        if (!enabled) return;
        for (Member member : Member.values()) {
            ids.put(member, users.findByUsernameKey(AppUser.key(member.label))
                    .orElseGet(() -> users.save(new AppUser(member.label, null, AppUser.Role.SYSTEM))).getId());
        }
        if (reference.get(Market.BTC) == null) reference.refresh();
        for (Market market : Market.values()) {
            engine.initialPrice(market, market.price(reference.get(market).price()));
        }
        ready = true;
        log.info("Mercato aperto con {} agenti", Member.values().length);
        for (Market market : Market.values()) fillPast(market);
    }

    /** Il grafico parte con i prezzi veri delle ultime 24 ore, se mancano. */
    private void fillPast(Market market) throws InterruptedException {
        if (candles.countLastDay(market) > 200) return;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                candles.backfill(market, source.history(market, 1), Candles.Source.REAL);
                Thread.sleep(1500);
                return;
            } catch (PriceSource.Unavailable e) {
                log.info("Storico di {} non disponibile: {}", market, e.getMessage());
                if (reference.problem() != null) break;
                Thread.sleep(25_000);
            }
        }
        candles.backfill(market, invented(reference.get(market).price()), Candles.Source.SIM);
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

    // ---- Bob ----

    @Scheduled(initialDelay = 1000, fixedDelay = 12_000)
    void bobExplores() {
        if (!ready) return;
        for (Market market : Market.values()) {
            var real = reference.get(market);
            BigDecimal last = engine.lastPrice(market);
            if (real == null || last == null) continue;
            double gap = last.doubleValue() / real.price() - 1;
            boolean far = Math.abs(gap) > ALARM;
            Double before = told.get(market);
            if (before == null || Math.abs(real.price() / before - 1) > 0.0003) {
                tell(market, real.price(), far, "prezzo_reale(" + number(market, real.price()) + ")");
            } else if (far && !alarmed.getOrDefault(market, false)) {
                tell(market, real.price(), true, "mercato_lontano(" + String.format(Locale.ITALY, "%+.2f%%", gap * 100) + ")");
            } else if (!far && alarmed.getOrDefault(market, false)) {
                messages.send(Member.BOB.label, Member.ALICE.label, market, "tell", "mercato_rientrato");
                did(Member.BOB, market.symbol() + " è tornato vicino al prezzo reale");
            }
            alarmed.put(market, far);
        }
    }

    private void tell(Market market, double price, boolean urgent, String content) {
        told.put(market, price);
        messages.send(Member.BOB.label, Member.ALICE.label, market, "tell", content);
        aliceInbox.add(new Tip(market, price, urgent));
        did(Member.BOB, "Ha comunicato ad Alice il prezzo reale di " + market.symbol());
    }

    // ---- Alice ----

    @Scheduled(initialDelay = 2000, fixedDelay = 8_000)
    void aliceQuotes() {
        if (!ready) return;
        for (Tip tip = aliceInbox.poll(); tip != null; tip = aliceInbox.poll()) {
            aliceBeliefs.put(tip.market(), new Belief(tip.price(), Instant.now()));
            if (tip.urgent()) aliceDrift.put(tip.market(), 0.0);
            messages.send(Member.ALICE.label, Member.BOB.label, tip.market(), "tell", "ricevuto");
        }
        for (Market market : Market.values()) {
            Belief belief = aliceBeliefs.get(market);
            if (belief == null) {
                messages.send(Member.ALICE.label, Member.BOB.label, market, "ask", "prezzo_reale(?)");
                continue;
            }
            if (engine.isHalted(market)) continue;
            // Un'oscillazione piccola che torna sempre verso il prezzo reale
            double drift = aliceDrift.merge(market, random.nextGaussian() * 0.0004, (old, step) -> old * 0.95 + step);
            safely(Member.ALICE, () -> {
                fund(Member.ALICE, market, MAKER_FUNDS);
                double center = belief.price() * (1 + drift);
                engine.requote(ids.get(Member.ALICE), market, market.price(center), quotes(market, center));
            });
            did(Member.ALICE, "Ha aggiornato le offerte su " + market.symbol());
        }
    }

    private List<NewOrder> quotes(Market market, double center) {
        List<NewOrder> quotes = new ArrayList<>();
        for (int level = 0; level < 7; level++) {
            double distance = 0.0003 + 0.0005 * Math.pow(level, 1.4);
            for (Side side : Side.values()) {
                double price = center * (side == Side.BUY ? 1 - distance : 1 + distance);
                double euro = (1500 + 1800 * level) * random.nextDouble(0.7, 1.3);
                quotes.add(NewOrder.limit(ids.get(Member.ALICE), market, side, market.price(price),
                        market.quantity(euro / price)));
            }
        }
        return quotes;
    }

    // ---- Rosalia, Turi e Agata ----

    @Scheduled(initialDelay = 4000, fixedDelay = 2_500)
    void tradersAct() {
        if (!ready) return;
        Member member = List.of(Member.ROSALIA, Member.TURI, Member.AGATA).get(random.nextInt(3));
        Market market = Market.values()[random.nextInt(Market.values().length)];
        BigDecimal last = engine.lastPrice(market);
        if (last == null || engine.isHalted(market)) return;
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        if (member != Member.ROSALIA) {
            double[] closes = candles.closes(market, 1, 15);
            if (closes.length < 3) return;
            double trend = closes[closes.length - 1] / closes[0] - 1;
            if (Math.abs(trend) < 0.0002) return;
            side = (trend > 0) == (member == Member.TURI) ? Side.BUY : Side.SELL;
        }
        // Tanti ordini piccoli e pochi grandi
        double euro = 40 * Math.exp(random.nextDouble() * 3.5);
        BigDecimal quantity = market.quantity(euro / last.doubleValue());
        Side chosen = side;
        safely(member, () -> {
            fund(member, market, TRADER_FUNDS);
            engine.place(NewOrder.market(ids.get(member), market, chosen, quantity));
            did(member, (chosen == Side.BUY ? "Ha comprato " : "Ha venduto ") + market.base);
        });
    }

    // ---- Comune ----

    /** Gli agenti di sistema non devono restare a secco: sotto un quinto dei fondi arriva un nuovo deposito finto. */
    private void fund(Member member, Market market, BigDecimal euroTarget) {
        BigDecimal price = engine.lastPrice(market);
        for (Asset asset : List.of(Asset.EUR, market.base)) {
            BigDecimal target = asset == Asset.EUR ? euroTarget : euroTarget.divide(price, market.quantityDecimals, RoundingMode.UP);
            BigDecimal have = balances.findByUserIdAndAsset(ids.get(member), asset).map(b -> b.getAmount()).orElse(BigDecimal.ZERO);
            if (have.compareTo(target.multiply(new BigDecimal("0.2"))) < 0) {
                engine.deposit(ids.get(member), asset, target.subtract(have));
            }
        }
    }

    private void safely(Member member, Runnable action) {
        try {
            action.run();
        } catch (OrderRejected e) {
            log.debug("{}: {}", member.label, e.getMessage());
        }
    }

    private void did(Member member, String action) {
        activity.merge(member, new Activity(action, Instant.now(), 1), (old, now) -> new Activity(action, now.at(), old.actions() + 1));
    }

    private static String number(Market market, double price) {
        return String.format(Locale.ITALY, "%,." + market.priceDecimals + "f", price);
    }

    public Map<Member, Activity> activity() {
        return activity;
    }

    public static boolean isReserved(String username) {
        String key = AppUser.key(username);
        return Arrays.stream(Member.values()).anyMatch(member -> AppUser.key(member.label).equals(key));
    }
}
