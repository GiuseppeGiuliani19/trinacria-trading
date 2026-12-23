package it.trinacria.web;

import it.trinacria.TradingProperties;
import it.trinacria.security.AppUser;
import it.trinacria.security.LoginGuard;
import it.trinacria.security.RateLimiter;
import it.trinacria.security.Trader;
import it.trinacria.security.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Registrazione e account. L'accesso e l'uscita li gestisce Spring Security. */
@RestController
@RequestMapping("/api")
class AuthController {

    record Registration(@NotNull(message = "Scrivi un nome utente.") @Size(max = 50, message = "Nome utente troppo lungo.") String username,
                        @NotNull(message = "Scrivi una password.") @Size(max = 200, message = "Password troppo lunga.") String password) {}

    record PasswordChange(@NotNull(message = "Scrivi la password attuale.") @Size(max = 200) String current,
                          @NotNull(message = "Scrivi la nuova password.") @Size(max = 200, message = "Password troppo lunga.") String next) {}

    record Me(String username, boolean admin, long alerts) {}

    private final UserService users;
    private final LoginGuard guard;
    private final RateLimiter limiter;
    private final TradingProperties settings;

    AuthController(UserService users, LoginGuard guard, RateLimiter limiter, TradingProperties settings) {
        this.users = users;
        this.guard = guard;
        this.limiter = limiter;
        this.settings = settings;
    }

    /** Chi sono? Risponde anche a chi non ha fatto l'accesso, con un utente vuoto. */
    @GetMapping("/auth/me")
    Map<String, Object> me(@AuthenticationPrincipal Trader trader) {
        Map<String, Object> answer = new java.util.HashMap<>();
        answer.put("user", trader == null ? null : new Me(trader.username(), trader.isAdmin(), guard.unseen(trader.username())));
        answer.put("demo", settings.demo());
        return answer;
    }

    @PostMapping("/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, String> register(@Valid @RequestBody Registration form, HttpServletRequest request) {
        limiter.check("register:" + LoginGuard.network(request.getRemoteAddr()), 20, 3600, "Troppe registrazioni da questa connessione: riprova più tardi.");
        AppUser user = users.register(form.username(), form.password());
        return Map.of("username", user.getUsername());
    }

    @GetMapping("/account/alerts")
    List<LoginGuard.Alert> alerts(@AuthenticationPrincipal Trader trader) {
        return guard.alerts(trader.username());
    }

    @PostMapping("/account/alerts/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void seen(@AuthenticationPrincipal Trader trader) {
        guard.markSeen(trader.username());
    }

    @PostMapping("/account/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(@Valid @RequestBody PasswordChange form, @AuthenticationPrincipal Trader trader, HttpServletRequest request) {
        limiter.check("password:" + trader.id(), 5, 900, "Troppi tentativi: riprova tra 15 minuti.");
        users.changePassword(trader, form.current(), form.next(), request.getSession().getId());
    }
}
