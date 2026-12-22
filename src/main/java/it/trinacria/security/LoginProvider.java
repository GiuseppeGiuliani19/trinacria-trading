package it.trinacria.security;

import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;

@Component
class LoginProvider implements AuthenticationProvider {

    private final UserService users;
    private final LoginGuard guard;
    private final RateLimiter limiter;

    LoginProvider(UserService users, LoginGuard guard, RateLimiter limiter) {
        this.users = users;
        this.guard = guard;
        this.limiter = limiter;
    }

    @Override
    public Authentication authenticate(Authentication request) {
        String username = request.getName();
        String key = username.length() > 30 ? "" : AppUser.key(username);
        String address = ((WebAuthenticationDetails) request.getDetails()).getRemoteAddress();
        // Controllare una password costa caro di proposito: anche gli accessi riusciti hanno un limite
        if (!limiter.allow("login:" + LoginGuard.network(address), 30, 60)) {
            throw new LockedException("Troppi accessi in poco tempo: aspetta un minuto.");
        }
        long wait = guard.begin(address, key);
        if (wait > 0) {
            throw new LockedException("Troppi tentativi sbagliati: riprova tra " + Math.ceilDiv(wait, 60) + " minuti.");
        }
        var user = users.verify(username, String.valueOf(request.getCredentials()));
        if (user.isEmpty()) {
            guard.failed(address, key, users.existingName(username).orElse(null));
            throw new BadCredentialsException("Nome utente o password sbagliati.");
        }
        guard.succeeded(address, key);
        if (!user.get().isEnabled()) throw new DisabledException("Questo account è stato disattivato.");
        Trader trader = new Trader(user.get().getId(), user.get().getUsername(), user.get().getRole());
        var result = UsernamePasswordAuthenticationToken.authenticated(trader, null, trader.getAuthorities());
        result.setDetails(request.getDetails());
        return result;
    }

    @Override
    public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}
