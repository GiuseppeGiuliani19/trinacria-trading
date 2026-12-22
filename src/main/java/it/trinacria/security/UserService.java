package it.trinacria.security;

import it.trinacria.TradingProperties;
import it.trinacria.agent.Crew;
import it.trinacria.market.Asset;
import it.trinacria.market.OrderRejected;
import it.trinacria.market.TradingEngine;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class UserService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);
    private static final Set<String> RESERVED = Set.of("admin", "root", "sistema", "system", "supporto", "trinacria",
            "mondo_esterno", "cassa_commissioni", "inesistente");
    private static final Set<String> COMMON = Set.of("password123", "password1234", "1234567890", "0123456789",
            "qwertyuiop", "qwerty12345", "1q2w3e4r5t", "abcdefghij", "iloveyou12", "ciaociaociao", "forzapalermo");

    private final UserRepository users;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private final TradingEngine engine;
    private final TradingProperties settings;
    private final SessionRegistry sessions;
    private final LiveSessions sockets;
    private final JdbcClient jdbc;
    /** Impronta di una password che nessuno conosce: chi prova un utente inesistente aspetta lo stesso tempo. */
    private final String decoy = encoder.encode(randomPassword());
    private final Map<Long, String> names = new ConcurrentHashMap<>();

    UserService(UserRepository users, TradingEngine engine, TradingProperties settings, SessionRegistry sessions,
                LiveSessions sockets, JdbcClient jdbc) {
        this.users = users;
        this.engine = engine;
        this.settings = settings;
        this.sessions = sessions;
        this.sockets = sockets;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.existsByRole(AppUser.Role.ADMIN)) return;
        boolean generated = settings.adminPassword().isBlank();
        String password = generated ? randomPassword() : settings.adminPassword();
        if (!generated) {
            try {
                checkPassword(settings.adminUsername(), password);
            } catch (OrderRejected e) {
                throw new OrderRejected("ADMIN_PASSWORD non va bene. " + e.getMessage());
            }
        }
        users.save(new AppUser(settings.adminUsername(), encoder.encode(password), AppUser.Role.ADMIN));
        if (generated) {
            // Sulla console e non nel log: si vede una volta sola. Senza accenti, che su Windows si leggerebbero male
            System.out.printf("%n  Amministratore creato. Utente: %s   Password: %s%n  Annotala adesso: la vedi solo questa volta.%n%n",
                    settings.adminUsername(), password);
        }
    }

    public AppUser register(String username, String password) {
        if (!username.matches("[A-Za-z0-9_]{3,20}")) {
            throw new OrderRejected("Il nome utente deve avere da 3 a 20 caratteri: lettere non accentate, numeri e _.");
        }
        String key = AppUser.key(username);
        if (RESERVED.contains(key) || Crew.isReserved(username) || key.equals(AppUser.key(settings.adminUsername()))
                || users.findByUsernameKey(key).isPresent()) {
            throw new OrderRejected("Questo nome utente non è disponibile.");
        }
        checkPassword(username, password);
        AppUser user;
        try {
            user = users.saveAndFlush(new AppUser(username, encoder.encode(password), AppUser.Role.TRADER));
        } catch (DataIntegrityViolationException e) {
            throw new OrderRejected("Questo nome utente non è disponibile.");
        }
        engine.deposit(user.getId(), Asset.EUR, settings.welcomeEuro());
        return user;
    }

    static void checkPassword(String username, String password) {
        if (password.length() < 10) throw new OrderRejected("La password deve avere almeno 10 caratteri.");
        // Oltre questa misura BCrypt ignorerebbe il resto
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) throw new OrderRejected("La password è troppo lunga: massimo 72 caratteri.");
        String lower = password.toLowerCase(java.util.Locale.ROOT);
        if (COMMON.contains(lower) || lower.contains(AppUser.key(username)) || lower.chars().distinct().count() < 5) {
            throw new OrderRejected("Password troppo facile da indovinare: scegline un'altra.");
        }
    }

    /** L'utente se la password è giusta. Impiega lo stesso tempo anche quando l'utente non esiste. */
    Optional<AppUser> verify(String username, String password) {
        Optional<AppUser> user = users.findByUsernameKey(AppUser.key(username)).filter(u -> u.getPasswordHash() != null);
        boolean tooLong = password.getBytes(StandardCharsets.UTF_8).length > 72;
        boolean matches = encoder.matches(tooLong ? "" : password, user.map(AppUser::getPasswordHash).orElse(decoy));
        return user.filter(u -> matches && !tooLong);
    }

    Optional<String> existingName(String username) {
        return users.findByUsernameKey(AppUser.key(username)).map(AppUser::getUsername);
    }

    /** Cambia la password e chiude tutte le altre sessioni aperte. */
    public void changePassword(Trader trader, String current, String next, String keepSession) {
        AppUser user = verify(trader.username(), current).orElseThrow(() -> new OrderRejected("La password attuale non è corretta."));
        checkPassword(trader.username(), next);
        if (current.equals(next)) throw new OrderRejected("La nuova password è uguale a quella attuale.");
        user.setPasswordHash(encoder.encode(next));
        users.save(user);
        closeSessions(trader.username(), keepSession);
    }

    public void setEnabled(Trader admin, long id, boolean enabled) {
        AppUser user = users.findById(id).filter(u -> u.getRole() != AppUser.Role.SYSTEM).orElseThrow(TradingEngine.NotFound::new);
        if (user.getId() == admin.id()) throw new OrderRejected("Non puoi disattivare te stesso.");
        user.setEnabled(enabled);
        users.save(user);
        if (!enabled) {
            closeSessions(user.getUsername(), null);
            engine.exclusively(() -> jdbc.sql("update agent set status = 'PAUSED' where user_id = :id and status = 'RUNNING'")
                    .param("id", id).update());
            engine.cancelAll(id, null);
        }
        audit(admin.username(), enabled ? "Utente riattivato" : "Utente disattivato", user.getUsername());
    }

    private void closeSessions(String username, String keepSession) {
        for (Object principal : sessions.getAllPrincipals()) {
            if (principal instanceof Trader t && t.username().equals(username)) {
                for (SessionInformation session : sessions.getAllSessions(principal, false)) {
                    if (!session.getSessionId().equals(keepSession)) session.expireNow();
                }
            }
        }
        sockets.closeUser(username, keepSession);
    }

    /** Il nome di un utente vero, o null per gli agenti di sistema. */
    public String nameOf(long userId) {
        return names.computeIfAbsent(userId, id -> users.findById(id)
                .map(u -> u.getRole() == AppUser.Role.SYSTEM ? "" : u.getUsername()).orElse(""));
    }

    public void audit(String actor, String action, String detail) {
        jdbc.sql("insert into audit_event (at, actor, action, detail) values (:at, :actor, :action, :detail)")
                .param("at", OffsetDateTime.now(ZoneOffset.UTC)).param("actor", actor).param("action", action)
                .param("detail", detail).update();
        log.info("Amministrazione: {} ({})", action, detail);
    }

    private static String randomPassword() {
        byte[] bytes = new byte[15];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
