package it.trinacria.web;

import it.trinacria.account.BalanceRepository;
import it.trinacria.account.LedgerEntry;
import it.trinacria.account.LedgerRepository;
import it.trinacria.market.Asset;
import it.trinacria.market.Market;
import it.trinacria.market.NewOrder;
import it.trinacria.market.OrderRepository;
import it.trinacria.market.Side;
import it.trinacria.market.TradeOrder;
import it.trinacria.market.TradeRepository;
import it.trinacria.market.TradingEngine;
import it.trinacria.security.RateLimiter;
import it.trinacria.security.Trader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Ordini e portafoglio. L'utente viene sempre dalla sessione, mai dalla richiesta: ognuno vede e tocca solo le sue cose. */
@RestController
@RequestMapping("/api")
class TradingController {

    record OrderForm(@NotNull(message = "Scegli un mercato.") String market,
                     @NotNull(message = "Scegli se comprare o vendere.") Side side,
                     @NotNull(message = "Scegli il tipo di ordine.") TradeOrder.Type type,
                     @Digits(integer = 12, fraction = 8, message = "Prezzo non valido.") BigDecimal price,
                     @NotNull(message = "Scrivi una quantità.")
                     @Digits(integer = 12, fraction = 8, message = "Quantità non valida.") BigDecimal quantity,
                     @Pattern(regexp = "[A-Za-z0-9-]{1,36}", message = "Codice dell'ordine non valido.") String clientId) {}

    record Holding(Asset asset, String label, BigDecimal amount, BigDecimal reserved, BigDecimal available, BigDecimal price,
                   BigDecimal value, BigDecimal averagePrice, BigDecimal result) {}

    record Portfolio(BigDecimal equity, BigDecimal deposited, BigDecimal result, BigDecimal fee, List<Holding> holdings) {}

    record Movement(long id, Instant at, LedgerEntry.Kind kind, Asset asset, BigDecimal amount, Long tradeId) {}

    private final TradingEngine engine;
    private final OrderRepository orders;
    private final TradeRepository trades;
    private final BalanceRepository balances;
    private final LedgerRepository ledger;
    private final RateLimiter limiter;
    private final BigDecimal fee;

    TradingController(TradingEngine engine, OrderRepository orders, TradeRepository trades, BalanceRepository balances,
                      LedgerRepository ledger, RateLimiter limiter, it.trinacria.TradingProperties settings) {
        this.engine = engine;
        this.orders = orders;
        this.trades = trades;
        this.balances = balances;
        this.ledger = ledger;
        this.limiter = limiter;
        this.fee = settings.fee();
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    Views.Order place(@Valid @RequestBody OrderForm form, @AuthenticationPrincipal Trader trader) {
        limiter.check("orders:" + trader.id(), 60, 10, "Troppi ordini in pochi secondi: rallenta.");
        Market market = Market.of(form.market()).orElseThrow(TradingEngine.NotFound::new);
        return Views.order(engine.place(new NewOrder(trader.id(), null, market, form.side(), form.type(), form.price(),
                form.quantity(), form.clientId())));
    }

    @GetMapping("/orders/open")
    List<Views.Order> open(@AuthenticationPrincipal Trader trader) {
        return orders.findByUserIdAndStatusOrderByIdDesc(trader.id(), TradeOrder.Status.OPEN).stream().map(Views::order).toList();
    }

    @GetMapping("/orders")
    Views.Page<Views.Order> all(@RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page, @AuthenticationPrincipal Trader trader) {
        return Views.Page.of(orders.findByUserIdOrderByIdDesc(trader.id(), PageRequest.of(page, 20)), Views::order);
    }

    @DeleteMapping("/orders/{id}")
    Views.Order cancel(@PathVariable long id, @AuthenticationPrincipal Trader trader) {
        return Views.order(engine.cancel(id, trader.id()));
    }

    @DeleteMapping("/orders")
    Map<String, Integer> cancelAll(@AuthenticationPrincipal Trader trader) {
        return Map.of("cancelled", engine.cancelAll(trader.id(), null));
    }

    @GetMapping("/trades")
    Views.Page<Views.MyTrade> myTrades(@RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page, @AuthenticationPrincipal Trader trader) {
        return Views.Page.of(trades.ofUser(trader.id(), PageRequest.of(page, 20)), t -> Views.myTrade(t, trader.id()));
    }

    @GetMapping("/movements")
    Views.Page<Movement> movements(@RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int page, @AuthenticationPrincipal Trader trader) {
        return Views.Page.of(ledger.findByUserIdOrderByIdDesc(trader.id(), PageRequest.of(page, 20)), e ->
                new Movement(e.getId(), e.getCreatedAt(), e.getKind(), e.getAsset(), e.getAmount(), e.getTradeId()));
    }

    @GetMapping("/portfolio")
    Portfolio portfolio(@AuthenticationPrincipal Trader trader) {
        var mine = balances.findByUserId(trader.id()).stream().collect(Collectors.toMap(b -> b.getAsset(), b -> b));
        List<Holding> holdings = new ArrayList<>();
        BigDecimal equity = BigDecimal.ZERO;
        for (Asset asset : Asset.values()) {
            var balance = mine.get(asset);
            boolean euro = asset == Asset.EUR;
            BigDecimal price = euro ? BigDecimal.ONE : engine.lastPrice(Market.valueOf(asset.name()));
            BigDecimal amount = balance == null ? BigDecimal.ZERO : balance.getAmount();
            BigDecimal reserved = balance == null ? BigDecimal.ZERO : balance.getReserved();
            BigDecimal value = price == null ? BigDecimal.ZERO : amount.multiply(price).setScale(8, RoundingMode.HALF_UP);
            boolean holding = !euro && amount.signum() > 0;
            holdings.add(new Holding(asset, euro ? "Euro" : Market.valueOf(asset.name()).label, amount, reserved,
                    amount.subtract(reserved), price, value,
                    holding ? balance.getCost().divide(amount, 8, RoundingMode.HALF_UP) : null,
                    holding ? value.subtract(balance.getCost()) : null));
            equity = equity.add(value);
        }
        BigDecimal deposited = ledger.depositedEuro(trader.id());
        return new Portfolio(equity, deposited, equity.subtract(deposited), fee, holdings);
    }
}
