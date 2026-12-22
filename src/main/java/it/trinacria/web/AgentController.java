package it.trinacria.web;

import it.trinacria.agent.AgentService;
import it.trinacria.agent.Crew;
import it.trinacria.agent.Messages;
import it.trinacria.lab.Lab;
import it.trinacria.lab.Strategy;
import it.trinacria.market.Market;
import it.trinacria.market.TradingEngine;
import it.trinacria.security.RateLimiter;
import it.trinacria.security.Trader;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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

@RestController
@RequestMapping("/api")
class AgentController {

    record StrategyInfo(Strategy id, String label, String description, List<Strategy.Param> params) {}

    record Member(String name, String role, String description, String lastAction, Instant at, long actions) {}

    record AgentForm(@NotNull(message = "Dai un nome all'agente.")
                     @Pattern(regexp = "[\\p{L}\\p{N} _.'-]{2,40}", message = "Il nome deve avere da 2 a 40 lettere o numeri.") String name,
                     @NotNull(message = "Scegli un mercato.") String market,
                     @NotNull(message = "Scegli una strategia.") Strategy strategy,
                     @Size(max = 5) Map<String, Integer> params,
                     int interval,
                     @NotNull(message = "Scrivi il budget.") @Digits(integer = 9, fraction = 2, message = "Il budget può avere al massimo 2 decimali.") BigDecimal budget,
                     @Min(value = 1, message = "La perdita massima va da 1 a 90%.") @Max(value = 90, message = "La perdita massima va da 1 a 90%.") int maxLossPct) {}

    record LabForm(@NotNull String market, int days, @NotNull Strategy strategy, @Size(max = 5) Map<String, Integer> params) {}

    private final AgentService agents;
    private final Crew crew;
    private final Messages messages;
    private final Lab lab;
    private final RateLimiter limiter;
    private final Views views;

    AgentController(AgentService agents, Crew crew, Messages messages, Lab lab, RateLimiter limiter, Views views) {
        this.agents = agents;
        this.crew = crew;
        this.messages = messages;
        this.lab = lab;
        this.limiter = limiter;
        this.views = views;
    }

    @GetMapping("/strategies")
    List<StrategyInfo> strategies() {
        return Arrays.stream(Strategy.values()).map(s -> new StrategyInfo(s, s.label, s.description, s.params)).toList();
    }

    @GetMapping("/crew")
    Map<String, Object> crew() {
        var activity = crew.activity();
        return Map.of("messages", messages.latest(), "members", Arrays.stream(Crew.Member.values()).map(m -> {
            var last = activity.get(m);
            return new Member(m.label, m.role, m.description, last == null ? null : last.lastAction(),
                    last == null ? null : last.at(), last == null ? 0 : last.actions());
        }).toList());
    }

    @GetMapping("/agents")
    List<Views.AgentView> mine(@AuthenticationPrincipal Trader trader) {
        return agents.of(trader.id()).stream().map(views::agent).toList();
    }

    @PostMapping("/agents")
    @ResponseStatus(HttpStatus.CREATED)
    Views.AgentView create(@Valid @RequestBody AgentForm form, @AuthenticationPrincipal Trader trader) {
        limiter.check("agents:" + trader.id(), 20, 60, "Troppe operazioni: riprova tra un minuto.");
        return views.agent(agents.create(trader.id(), form.name().strip(), market(form.market()), form.strategy(), form.params(),
                form.interval(), form.budget(), form.maxLossPct()));
    }

    @PostMapping("/agents/{id}/{action:pause|resume}")
    Views.AgentView toggle(@PathVariable long id, @PathVariable String action, @AuthenticationPrincipal Trader trader) {
        limiter.check("agents:" + trader.id(), 20, 60, "Troppe operazioni: riprova tra un minuto.");
        return views.agent(agents.setRunning(id, trader.id(), action.equals("resume")));
    }

    @DeleteMapping("/agents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@PathVariable long id, @RequestParam(defaultValue = "true") boolean sell, @AuthenticationPrincipal Trader trader) {
        agents.close(id, trader.id(), sell);
    }

    @GetMapping("/agents/{id}/log")
    List<AgentService.LogLine> log(@PathVariable long id, @AuthenticationPrincipal Trader trader) {
        return agents.log(id, trader.id());
    }

    @PostMapping("/lab/run")
    Lab.RunReport run(@Valid @RequestBody LabForm form, @AuthenticationPrincipal Trader trader) {
        labLimit(trader);
        return lab.run(market(form.market()), form.days(), form.strategy(), form.params());
    }

    @PostMapping("/lab/search")
    Lab.SearchReport search(@Valid @RequestBody LabForm form, @AuthenticationPrincipal Trader trader) {
        labLimit(trader);
        return lab.search(market(form.market()), form.days(), form.strategy());
    }

    private void labLimit(Trader trader) {
        limiter.check("lab:" + trader.id(), 30, 60, "Troppe prove in un minuto: aspetta un momento.");
    }

    private static Market market(String symbol) {
        return Market.of(symbol).orElseThrow(TradingEngine.NotFound::new);
    }
}
