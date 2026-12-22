package it.trinacria.web;

import it.trinacria.market.Market;
import it.trinacria.market.OrderRejected;
import it.trinacria.market.TradeRepository;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.Candles;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MarketController {

    record Bar(long time, double open, double high, double low, double close, double volume, Candles.Source source) {}

    private final TradingEngine engine;
    private final TradeRepository trades;
    private final Candles candles;
    private final Views views;

    MarketController(TradingEngine engine, TradeRepository trades, Candles candles, Views views) {
        this.engine = engine;
        this.trades = trades;
        this.candles = candles;
        this.views = views;
    }

    @GetMapping("/api/public/markets")
    List<Views.Ticker> markets() {
        return views.tickers();
    }

    @GetMapping("/api/markets/{market}/book")
    Views.Book book(@PathVariable Market market) {
        return Views.book(engine.book(market));
    }

    @GetMapping("/api/markets/{market}/trades")
    List<Views.Trade> trades(@PathVariable Market market) {
        return trades.findTop50ByMarketOrderByIdDesc(market).stream().map(Views::trade).toList();
    }

    @GetMapping("/api/markets/{market}/candles")
    List<Bar> candles(@PathVariable Market market, @RequestParam(defaultValue = "5") int interval) {
        if (!Candles.INTERVALS.contains(interval)) throw new OrderRejected("Scegli un intervallo tra 1, 5, 15 e 60 minuti.");
        return candles.list(market, interval, 300).stream().map(c -> new Bar(c.minute() * 60, c.open(), c.high(), c.low(),
                c.close(), c.volume(), c.source())).toList();
    }
}
