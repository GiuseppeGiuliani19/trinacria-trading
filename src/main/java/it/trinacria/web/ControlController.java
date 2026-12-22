package it.trinacria.web;

import it.trinacria.account.Auditor;
import it.trinacria.market.Market;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.ReferencePrices;
import it.trinacria.security.AppUser;
import it.trinacria.security.LiveSessions;
import it.trinacria.security.LoginGuard;
import it.trinacria.security.Trader;
import it.trinacria.security.UserRepository;
import it.trinacria.security.UserService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Area di controllo, solo per l'amministratore. Di proposito non mostra ordini né saldi degli utenti. */
@RestController
@RequestMapping("/api/control")
class ControlController {

    record Overview(Auditor.Report audit, List<Views.Ticker> markets, String priceProblem, long users, long agents,
                    long openOrders, long trades, int liveSessions) {}

    record UserRow(long id, String username, AppUser.Role role, boolean enabled, Instant createdAt) {}

    record Event(Instant at, String actor, String action, String detail) {}

    private final Auditor auditor;
    private final Views views;
    private final ReferencePrices reference;
    private final UserRepository users;
    private final UserService service;
    private final LoginGuard guard;
    private final TradingEngine engine;
    private final LiveSessions live;
    private final JdbcClient jdbc;

    ControlController(Auditor auditor, Views views, ReferencePrices reference, UserRepository users, UserService service,
                      LoginGuard guard, TradingEngine engine, LiveSessions live, JdbcClient jdbc) {
        this.auditor = auditor;
        this.views = views;
        this.reference = reference;
        this.users = users;
        this.service = service;
        this.guard = guard;
        this.engine = engine;
        this.live = live;
        this.jdbc = jdbc;
    }

    @GetMapping
    Overview overview() {
        var report = auditor.last();
        return new Overview(report == null ? auditor.run() : report, views.tickers(), reference.problem(),
                users.countByRole(AppUser.Role.TRADER), count("agent where status = 'RUNNING'"),
                count("trade_order where status = 'OPEN'"), count("trade"), live.size());
    }

    private long count(String what) {
        return jdbc.sql("select count(*) from " + what).query(Long.class).single();
    }

    @PostMapping("/audit")
    Auditor.Report audit() {
        return auditor.run();
    }

    @PostMapping("/markets/{market}/{action:halt|resume}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void halt(@PathVariable Market market, @PathVariable String action, @AuthenticationPrincipal Trader admin) {
        boolean halt = action.equals("halt");
        engine.setHalted(market, halt);
        service.audit(admin.username(), halt ? "Mercato sospeso" : "Mercato riaperto", market.symbol());
    }

    @GetMapping("/users")
    List<UserRow> users() {
        return users.findTop200ByRoleNotOrderByIdDesc(AppUser.Role.SYSTEM).stream()
                .map(u -> new UserRow(u.getId(), u.getUsername(), u.getRole(), u.isEnabled(), u.getCreatedAt())).toList();
    }

    @PostMapping("/users/{id}/{action:enable|disable}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enable(@PathVariable long id, @PathVariable String action, @AuthenticationPrincipal Trader admin) {
        service.setEnabled(admin, id, action.equals("enable"));
    }

    @GetMapping("/security")
    Map<String, Object> security() {
        return Map.of("alerts", guard.alerts(null), "events",
                jdbc.sql("select at, actor, action, detail from audit_event order by id desc limit 50")
                        .query((rs, n) -> new Event(rs.getObject(1, OffsetDateTime.class).toInstant(), rs.getString(2),
                                rs.getString(3), rs.getString(4))).list());
    }
}
