package it.trinacria.account;

import it.trinacria.market.TradingEngine;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Controllo di quadratura: rifà i conti da zero e li confronta con i saldi. */
@Service
public class Auditor {

    public record Check(String name, String description, long problems) {}

    public record Report(Instant at, boolean ok, List<Check> checks) {}

    private static final Logger log = LoggerFactory.getLogger(Auditor.class);
    private final TradingEngine engine;
    private final JdbcClient jdbc;
    private volatile Report last;

    public Auditor(TradingEngine engine, JdbcClient jdbc) {
        this.engine = engine;
        this.jdbc = jdbc;
    }

    /** Gira sul thread del motore: mentre controlla, nessun saldo può cambiare. */
    public Report run() {
        List<Check> checks = engine.exclusively(() -> List.of(
                check("Somma zero", "Per ogni valuta la somma di tutti i conti è zero", """
                        select count(*) from (select asset from balance group by asset having sum(amount) <> 0) x"""),
                check("Partita doppia", "In ogni operazione dare e avere si pareggiano", """
                        select count(*) from (select txn, asset from ledger_entry
                                              group by txn, asset having sum(amount) <> 0) x"""),
                check("Saldi e registro", "Ogni saldo è la somma dei suoi movimenti", """
                        select count(*) from balance b left join
                          (select user_id, asset, sum(amount) total from ledger_entry group by user_id, asset) l
                          on l.user_id = b.user_id and l.asset = b.asset
                        where b.amount <> coalesce(l.total, 0)"""),
                check("Fondi impegnati", "Quanto è impegnato corrisponde agli ordini aperti", """
                        select count(*) from balance b left join
                          (select user_id, case when side = 'BUY' then 'EUR' else market end asset, sum(reserved) total
                           from trade_order where status = 'OPEN'
                           group by user_id, case when side = 'BUY' then 'EUR' else market end) o
                          on o.user_id = b.user_id and o.asset = b.asset
                        where b.reserved <> coalesce(o.total, 0)""")));
        Report report = new Report(Instant.now(), checks.stream().allMatch(c -> c.problems() == 0), checks);
        if (!report.ok()) log.error("I conti non tornano: {}", checks);
        last = report;
        return report;
    }

    private Check check(String name, String description, String sql) {
        return new Check(name, description, jdbc.sql(sql).query(Long.class).single());
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT15M")
    void periodically() {
        run();
    }

    public Report last() {
        return last;
    }
}
