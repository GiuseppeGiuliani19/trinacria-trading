package it.trinacria.security;

import it.trinacria.TradingProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.session.DisableEncodeUrlFilter;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class SecurityConfig {

    /** Solo file nostri: niente script esterni, niente codice scritto dentro la pagina, niente cornici. */
    private static final String POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "font-src 'self'; connect-src 'self'; form-action 'self'; base-uri 'self'; frame-ancestors 'none'";
    private static final String CONTROL = "/api/control";
    private static final long MAX_BODY = 32 * 1024;

    private final JsonMapper json;
    private final RateLimiter limiter;
    private final boolean demo;

    SecurityConfig(JsonMapper json, RateLimiter limiter, TradingProperties settings) {
        this.json = json;
        this.limiter = limiter;
        this.demo = settings.demo();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, LoginProvider provider, SessionRegistry sessions, LiveSessions live) throws Exception {
        return http
                // Un solo gestore: aggiungendolo a quello predefinito ogni password verrebbe controllata due volte
                .authenticationManager(new ProviderManager(provider))
                .authorizeHttpRequests(paths -> paths
                        .requestMatchers(CONTROL, CONTROL + "/**").hasRole("ADMIN")
                        .requestMatchers("/api/public/**", "/api/auth/**").permitAll()
                        .requestMatchers("/api", "/api/**", "/ws", "/ws/**").authenticated()
                        .anyRequest().permitAll())
                .csrf(csrf -> csrf.spa())
                .formLogin(form -> form.loginPage("/accedi").loginProcessingUrl("/api/auth/login")
                        .successHandler((request, response, auth) -> {
                            // Oltre i cinque accessi il più vecchio scade: si chiude anche il suo collegamento in tempo reale
                            sessions.getAllSessions(auth.getPrincipal(), true).stream().filter(SessionInformation::isExpired)
                                    .forEach(expired -> live.closeSession(expired.getSessionId()));
                            response.setStatus(204);
                        })
                        .failureHandler((request, response, error) ->
                                write(response, error instanceof LockedException ? 429 : 401, message(error))))
                .logout(logout -> logout.logoutUrl("/api/auth/logout").deleteCookies("SESSIONE")
                        .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) -> deny(request, response, 401, "Devi accedere."))
                        .accessDeniedHandler((request, response, error) -> deny(request, response, 403, "Operazione non permessa.")))
                .sessionManagement(session -> session.maximumSessions(5).sessionRegistry(sessions)
                        .expiredSessionStrategy(event -> write(event.getResponse(), 401, "Sessione chiusa: accedi di nuovo.")))
                .requestCache(cache -> cache.disable())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(POLICY))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN))
                        .permissionsPolicyHeader(p -> p.policy("camera=(), microphone=(), geolocation=(), payment=()")))
                .addFilterBefore(new RequestLimits(), DisableEncodeUrlFilter.class)
                .build();
    }

    private static String message(AuthenticationException error) {
        return error.getMessage();
    }

    /** L'area di controllo per chi non è amministratore semplicemente non esiste. */
    private void deny(HttpServletRequest request, HttpServletResponse response, int status, String text) throws IOException {
        // Il percorso già decodificato: scrivere /%61pi al posto di /api non deve cambiare niente
        String path = request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
        if (path.startsWith(CONTROL)) write(response, 404, "Non trovato");
        else write(response, status, text);
    }

    private void write(HttpServletResponse response, int status, String text) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json.writeValueAsString(Map.of("message", text)));
    }

    /** Prima di tutto il resto: richieste troppo grandi o troppo fitte non arrivano nemmeno al controllo accessi. */
    private final class RequestLimits extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            // La pagina degli errori serve solo al server: aperta a mano non esiste
            if (request.getServletPath().equals("/error")) {
                write(response, 404, "Non trovato");
                return;
            }
            if (request.getContentLengthLong() > MAX_BODY || request.getHeader("Transfer-Encoding") != null) {
                write(response, 413, "Richiesta troppo grande.");
                return;
            }
            if (!limiter.allow("all:" + LoginGuard.network(request.getRemoteAddr()), 600, 10)) {
                write(response, 429, "Troppe richieste: rallenta un momento.");
                return;
            }
            if (demo) response.setHeader("X-Robots-Tag", "noindex");
            chain.doFilter(request, response);
        }
    }

    @Bean
    SessionRegistry sessionRegistry() {
        return new SessionRegistryImpl();
    }

    /** Avvisa il registro (e i collegamenti in tempo reale) quando una sessione finisce. */
    @Bean
    HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }
}
