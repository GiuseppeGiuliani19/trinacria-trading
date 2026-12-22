package it.trinacria;

import static org.assertj.core.api.Assertions.assertThat;

import it.trinacria.account.Auditor;
import it.trinacria.account.Balance;
import it.trinacria.account.BalanceRepository;
import it.trinacria.market.Asset;
import it.trinacria.market.Market;
import it.trinacria.market.TradingEngine;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/** L'applicazione vera su un database in memoria. Dopo ogni test i conti devono tornare al centesimo. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class TestBase {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Autowired protected TradingEngine engine;
    @Autowired protected Auditor auditor;
    @Autowired protected BalanceRepository balances;
    @Autowired protected JdbcClient jdbc;

    @BeforeEach
    void open() {
        engine.initialPrice(Market.BTC, new BigDecimal("40000"));
        // Il conto 2 non ha offerte: serve solo a riportare il mercato attorno a 40.000
        engine.requote(TradingEngine.FEES, Market.BTC, new BigDecimal("40000"), List.of());
    }

    @AfterEach
    void booksMustBalance() {
        engine.exclusively(() -> jdbc.sql("update agent set status = 'CLOSED'").update());
        jdbc.sql("select distinct user_id from trade_order where status = 'OPEN'").query(Long.class).list()
                .forEach(user -> engine.cancelAll(user, null));
        assertThat(auditor.run().checks()).allSatisfy(check -> assertThat(check.problems()).as(check.name()).isZero());
        assertThat(jdbc.sql("select count(*) from balance where reserved <> 0").query(Long.class).single()).isZero();
    }

    protected static String newName() {
        return "prova_" + COUNTER.incrementAndGet();
    }

    protected long trader(String euro, String btc) {
        String name = newName();
        jdbc.sql("insert into app_user (username, username_key, role, enabled, created_at) values (:n, :n, 'TRADER', true, :at)")
                .param("n", name).param("at", OffsetDateTime.now()).update();
        long id = jdbc.sql("select id from app_user where username = :n").param("n", name).query(Long.class).single();
        if (dec(euro).signum() > 0) engine.deposit(id, Asset.EUR, dec(euro));
        if (dec(btc).signum() > 0) engine.deposit(id, Asset.BTC, dec(btc));
        return id;
    }

    protected Balance balance(long user, Asset asset) {
        return balances.findByUserIdAndAsset(user, asset).orElseThrow();
    }

    protected void assertAmount(long user, Asset asset, String amount, String reserved) {
        assertThat(balance(user, asset).getAmount()).as("saldo " + asset).isEqualByComparingTo(amount);
        assertThat(balance(user, asset).getReserved()).as("impegnato " + asset).isEqualByComparingTo(reserved);
    }

    protected static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }
}
