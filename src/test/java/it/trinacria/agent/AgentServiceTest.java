package it.trinacria.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.trinacria.TestBase;
import it.trinacria.lab.Strategy;
import it.trinacria.market.Asset;
import it.trinacria.market.Market;
import it.trinacria.market.NewOrder;
import it.trinacria.market.OrderRejected;
import it.trinacria.market.Side;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.Candles;
import it.trinacria.price.PriceSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AgentServiceTest extends TestBase {

    @Autowired AgentService service;
    @Autowired AgentRepository agents;
    @Autowired Candles candles;

    @BeforeEach
    void history() {
        List<PriceSource.Point> points = new ArrayList<>();
        long now = Instant.now().getEpochSecond();
        for (int i = 120; i > 0; i--) points.add(new PriceSource.Point(now - i * 60L, 40000));
        candles.backfill(Market.BTC, points, Candles.Source.SIM);
    }

    private Agent half(long user, int maxLoss) {
        return service.create(user, "Metà e metà", Market.BTC, Strategy.REBALANCE, Map.of("share", 50, "band", 5), 1, dec("1000"), maxLoss);
    }

    private Agent reload(Agent agent) {
        return agents.findById(agent.getId()).orElseThrow();
    }

    /** Offerte di vendita e di acquisto attorno a un prezzo, e uno scambio per portarci il mercato. */
    private void marketAt(String price) {
        long maker = trader("100000", "3");
        engine.requote(maker, Market.BTC, dec(price), List.of());
        engine.place(NewOrder.limit(maker, Market.BTC, Side.SELL, dec(price), dec("1")));
        long buyer = trader("100000", "0");
        engine.place(NewOrder.limit(buyer, Market.BTC, Side.BUY, dec(price), dec("0.001")));
        engine.place(NewOrder.limit(maker, Market.BTC, Side.BUY, dec(price).subtract(dec("10")), dec("1")));
    }

    @Test
    void compraLaSuaQuotaEPoiVendeQuandoSiChiude() {
        long user = trader("5000", "0");
        Agent agent = half(user, 50);
        marketAt("40000");
        service.step(reload(agent));
        Agent after = reload(agent);
        assertThat(after.getPosition()).isBetween(dec("0.0120"), dec("0.0126"));
        assertThat(balance(user, Asset.BTC).getAmount()).isEqualByComparingTo(after.getPosition());
        assertThat(after.getCash().add(dec("4000"))).isEqualByComparingTo(balance(user, Asset.EUR).getAmount());

        service.close(agent.getId(), user, true);
        assertThat(balance(user, Asset.BTC).getAmount()).isEqualByComparingTo("0");
        assertThat(service.of(user)).isEmpty();
        assertThatThrownBy(() -> service.log(agent.getId(), user)).isInstanceOf(TradingEngine.NotFound.class);
    }

    @Test
    void sullaPerditaMassimaVendeESiFerma() {
        long user = trader("5000", "0");
        Agent agent = half(user, 5);
        marketAt("40000");
        service.step(reload(agent));
        jdbc.sql("select distinct user_id from trade_order where status = 'OPEN'").query(Long.class).list().forEach(u -> engine.cancelAll(u, null));
        marketAt("33000");
        service.step(reload(agent));
        Agent after = reload(agent);
        assertThat(after.getStatus()).isEqualTo(Agent.Status.PAUSED);
        assertThat(after.getPosition()).isEqualByComparingTo("0");
        assertThat(service.log(agent.getId(), user)).anySatisfy(line -> assertThat(line.message()).contains("Perdita massima"));
    }

    @Test
    void unAgenteFermatoNonToccaPiuISoldi() {
        long user = trader("5000", "1");
        Agent agent = half(user, 50);
        marketAt("40000");
        assertThatThrownBy(() -> engine.place(NewOrder.market(user, Market.BTC, Side.SELL, dec("0.5")).by(agent.getId())))
                .as("non può vendere ciò che non ha comprato lui").isInstanceOf(OrderRejected.class);
        service.setRunning(agent.getId(), user, false);
        assertThatThrownBy(() -> engine.place(NewOrder.market(user, Market.BTC, Side.BUY, dec("0.01")).by(agent.getId())))
                .isInstanceOf(OrderRejected.class).hasMessageContaining("fermato");
        assertAmount(user, Asset.BTC, "1", "0");
    }

    @Test
    void iLimitiValgonoAncheConTanteRichieste() {
        long user = trader("3000", "0");
        half(user, 10);
        half(user, 10);
        assertThatThrownBy(() -> service.create(user, "Troppo", Market.BTC, Strategy.RSI, Map.of(), 1, dec("1000.01"), 10))
                .isInstanceOf(OrderRejected.class).hasMessageContaining("1.000,00");
        for (int i = 0; i < 3; i++) service.create(user, "Piccolo", Market.BTC, Strategy.RSI, Map.of(), 1, dec("50"), 10);
        assertThatThrownBy(() -> service.create(user, "Sesto", Market.BTC, Strategy.RSI, Map.of(), 1, dec("50"), 10))
                .isInstanceOf(OrderRejected.class).hasMessageContaining("al massimo 5");
        assertThatThrownBy(() -> service.create(user, "Strano", Market.BTC, Strategy.RSI, Map.of(), 7, dec("50"), 10))
                .isInstanceOf(OrderRejected.class);
    }
}
