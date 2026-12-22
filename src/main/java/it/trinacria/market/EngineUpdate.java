package it.trinacria.market;

import it.trinacria.account.Balance;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** Ciò che è cambiato con un'operazione, pubblicato solo dopo il commit. */
public record EngineUpdate(Set<Market> books, List<Trade> trades, Collection<TradeOrder> orders,
                           Collection<Balance> balances) {}
