package it.trinacria.web;

import it.trinacria.agent.Messages;
import it.trinacria.market.EngineUpdate;
import it.trinacria.market.Market;
import it.trinacria.market.Trade;
import it.trinacria.market.TradingEngine;
import it.trinacria.security.UserService;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Raccoglie i cambiamenti e li manda ai browser a gruppi, al massimo quattro volte al secondo per mercato. */
@Component
class Broadcaster {

    record MarketNews(Views.Book book, List<Views.Trade> trades, Views.Ticker ticker) {}

    /** Avvisa solo che qualcosa è cambiato: i dati privati si rileggono con le richieste normali. */
    record MyNews(String type, List<Views.Order> orders) {}

    private final SimpMessagingTemplate messaging;
    private final TradingEngine engine;
    private final UserService users;
    private final Views views;
    private final Set<Market> dirty = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<Trade> trades = new ConcurrentLinkedQueue<>();

    Broadcaster(SimpMessagingTemplate messaging, TradingEngine engine, UserService users, Views views) {
        this.messaging = messaging;
        this.engine = engine;
        this.users = users;
        this.views = views;
    }

    @EventListener
    void onUpdate(EngineUpdate update) {
        dirty.addAll(update.books());
        trades.addAll(update.trades());
        Set<Long> owners = new HashSet<>();
        update.orders().forEach(order -> owners.add(order.getUserId()));
        update.balances().forEach(balance -> owners.add(balance.getUserId()));
        for (long owner : owners) {
            String name = users.nameOf(owner);
            if (name.isEmpty()) continue;
            var mine = update.orders().stream().filter(o -> o.getUserId() == owner).map(Views::order).toList();
            messaging.convertAndSendToUser(name, LiveConfig.MINE, new MyNews("orders", mine));
        }
    }

    @EventListener
    void onMessage(Messages.Message message) {
        messaging.convertAndSend(LiveConfig.AGENTS, message);
    }

    @Scheduled(fixedDelay = 250)
    void sendMarkets() {
        if (dirty.isEmpty()) return;
        Set<Market> changed = EnumSet.noneOf(Market.class);
        for (Market market : Market.values()) if (dirty.remove(market)) changed.add(market);
        Map<Market, List<Views.Trade>> recent = new java.util.EnumMap<>(Market.class);
        for (Trade trade = trades.poll(); trade != null; trade = trades.poll()) {
            recent.computeIfAbsent(trade.getMarket(), m -> new ArrayList<>()).add(Views.trade(trade));
        }
        for (Market market : changed) {
            messaging.convertAndSend(LiveConfig.MARKET + market.symbol(), new MarketNews(
                    Views.book(engine.book(market)), recent.getOrDefault(market, List.of()), views.ticker(market)));
        }
    }

    @Scheduled(fixedDelay = 1500)
    void sendTickers() {
        messaging.convertAndSend(LiveConfig.MARKETS, (Object) views.tickers());
    }
}
