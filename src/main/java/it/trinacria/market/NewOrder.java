package it.trinacria.market;

import java.math.BigDecimal;

/** Richiesta al motore. {@code price} è ignorato per gli ordini a mercato; {@code clientId} rende innocuo un doppio invio. */
public record NewOrder(long userId, Long agentId, Market market, Side side, TradeOrder.Type type,
                       BigDecimal price, BigDecimal quantity, String clientId) {

    public static NewOrder limit(long userId, Market market, Side side, BigDecimal price, BigDecimal quantity) {
        return new NewOrder(userId, null, market, side, TradeOrder.Type.LIMIT, price, quantity, null);
    }

    public static NewOrder market(long userId, Market market, Side side, BigDecimal quantity) {
        return new NewOrder(userId, null, market, side, TradeOrder.Type.MARKET, null, quantity, null);
    }

    public NewOrder by(long agent) {
        return new NewOrder(userId, agent, market, side, type, price, quantity, clientId);
    }
}
