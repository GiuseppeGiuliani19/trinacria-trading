package it.trinacria.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Ferma chi prova tante password. Ogni tentativo viene contato <em>prima</em> di controllare la password:
 * anche con cento richieste nello stesso istante se ne controllano solo cinque.
 */
@Service
public class LoginGuard {

    public static final int PER_ADDRESS = 5, PER_USER = 30;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MEMORY = 20_000;
    private static final Duration REMEMBER = Duration.ofDays(30);

    private record Attempt(String address, String userKey, Instant at) {}

    private record Place(String address, String userKey) {}

    public record Alert(long id, Instant at, String ip, String username, boolean seen) {}

    private final Deque<Attempt> failures = new ArrayDeque<>();
    private final Map<String, Instant> alerted = new HashMap<>();
    /** Da dove ogni utente è già entrato: lì gli errori commessi da altre reti non lo bloccano. */
    private final Map<Place, Instant> known = new HashMap<>();
    private final JdbcClient jdbc;
    private final Clock clock;

    @Autowired
    LoginGuard(JdbcClient jdbc) {
        this(jdbc, Clock.systemUTC());
    }

    LoginGuard(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Prenota un tentativo. Restituisce 0 se si può procedere, altrimenti i secondi da aspettare. */
    synchronized long begin(String address, String userKey) {
        Instant now = clock.instant(), limit = now.minus(WINDOW);
        while (!failures.isEmpty() && (failures.peekFirst().at().isBefore(limit) || failures.size() > MEMORY)) {
            failures.removeFirst();
        }
        long wait = wait(now, PER_ADDRESS, a -> a.address().equals(network(address)));
        if (!known.containsKey(new Place(network(address), userKey))) {
            wait = Math.max(wait, wait(now, PER_USER, a -> a.userKey().equals(userKey)));
        }
        if (wait == 0) failures.addLast(new Attempt(network(address), userKey, now));
        return wait;
    }

    private long wait(Instant now, int max, Predicate<Attempt> same) {
        List<Attempt> matching = failures.stream().filter(same).toList();
        if (matching.size() < max) return 0;
        Instant free = matching.get(matching.size() - max).at().plus(WINDOW);
        return Math.max(1, Duration.between(now, free).toSeconds());
    }

    /**
     * Accesso riuscito: si dimenticano solo gli errori fatti su questo utente da questo indirizzo.
     * Così chi attacca non può azzerare il conteggio entrando ogni tanto con un account suo.
     */
    synchronized void succeeded(String address, String userKey) {
        Instant now = clock.instant();
        known.values().removeIf(at -> at.isBefore(now.minus(REMEMBER)));
        known.put(new Place(network(address), userKey), now);
        failures.removeIf(a -> a.address().equals(network(address)) && a.userKey().equals(userKey));
    }

    /** Password sbagliata: al quinto errore parte l'avviso. {@code username} è nullo se l'utente non esiste. */
    void failed(String address, String userKey, String username) {
        boolean alert;
        synchronized (this) {
            Instant now = clock.instant();
            alerted.values().removeIf(at -> at.isBefore(now.minus(WINDOW)));
            long byAddress = failures.stream().filter(a -> a.address().equals(network(address))).count();
            long byUser = failures.stream().filter(a -> a.userKey().equals(userKey)).count();
            // Un avviso solo per ogni attacco, anche quando gli errori arrivano tutti insieme
            boolean newAddress = byAddress >= PER_ADDRESS && alerted.putIfAbsent("da " + network(address), now) == null;
            boolean newTarget = username != null && byUser >= PER_ADDRESS && alerted.putIfAbsent("su " + userKey, now) == null;
            alert = newAddress || newTarget;
        }
        if (alert) {
            // Il nome digitato non si salva se non esiste: a volte la gente ci scrive la password per sbaglio
            jdbc.sql("insert into security_alert (at, ip, username, seen) values (:at, :ip, :username, false)")
                    .param("at", OffsetDateTime.now(ZoneOffset.UTC)).param("ip", address)
                    .param("username", username == null ? "(inesistente)" : username).update();
        }
    }

    public List<Alert> alerts(String username) {
        String where = username == null ? "" : " where username = :username";
        var query = jdbc.sql("select id, at, ip, username, seen from security_alert" + where + " order by id desc limit 50");
        if (username != null) query = query.param("username", username);
        return query.query((rs, n) -> new Alert(rs.getLong(1), rs.getObject(2, OffsetDateTime.class).toInstant(),
                rs.getString(3), rs.getString(4), rs.getBoolean(5))).list();
    }

    public long unseen(String username) {
        return jdbc.sql("select count(*) from security_alert where username = :username and not seen")
                .param("username", username).query(Long.class).single();
    }

    public void markSeen(String username) {
        jdbc.sql("update security_alert set seen = true where username = :username").param("username", username).update();
    }

    /**
     * In IPv6 una sola connessione dispone di miliardi di indirizzi: si conta la rete /64.
     * L'indirizzo arriva dal collegamento ed è sempre numerico: qui non parte nessuna richiesta DNS.
     */
    public static String network(String address) {
        if (address.indexOf(':') < 0) return address;
        try {
            byte[] bytes = InetAddress.getByName(address).getAddress();
            if (bytes.length != 16) return InetAddress.getByAddress(bytes).getHostAddress();
            Arrays.fill(bytes, 8, 16, (byte) 0);
            return InetAddress.getByAddress(bytes).getHostAddress();
        } catch (UnknownHostException | IllegalArgumentException e) {
            return address;
        }
    }
}
