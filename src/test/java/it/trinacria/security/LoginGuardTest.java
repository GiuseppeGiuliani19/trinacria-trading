package it.trinacria.security;

import static org.assertj.core.api.Assertions.assertThat;

import it.trinacria.TestBase;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

class LoginGuardTest extends TestBase {

    @Autowired LoginProvider provider;
    @Autowired UserService users;
    private Instant now = Instant.parse("2026-01-01T10:00:00Z");
    private LoginGuard guard;

    @BeforeEach
    void create() {
        guard = new LoginGuard(jdbc, new Clock() {
            @Override public Instant instant() { return now; }
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        });
    }

    private boolean wrong(String address, String user) {
        if (guard.begin(address, user) > 0) return false;
        guard.failed(address, user, user);
        return true;
    }

    @Test
    void dopoCinqueErroriSiAspettaUnQuartoDOra() {
        String user = newName();
        for (int i = 0; i < 5; i++) assertThat(wrong("10.0.0.1", user)).isTrue();
        assertThat(guard.begin("10.0.0.1", user)).isEqualTo(900);
        assertThat(guard.begin("10.0.0.1", "un-altro-nome")).isPositive();
        assertThat(guard.begin("10.0.0.2", user)).as("il proprietario, da casa sua, entra").isZero();
        assertThat(guard.alerts(user)).singleElement().satisfies(a -> assertThat(a.ip()).isEqualTo("10.0.0.1"));
        now = now.plus(Duration.ofMinutes(15)).plusSeconds(1);
        assertThat(guard.begin("10.0.0.1", user)).isZero();
    }

    @Test
    void entrareColProprioAccountNonAzzeraIlConteggio() {
        String victim = newName(), attacker = newName();
        for (int i = 0; i < 4; i++) wrong("10.0.0.3", victim);
        assertThat(guard.begin("10.0.0.3", attacker)).isZero();
        guard.succeeded("10.0.0.3", attacker);
        assertThat(wrong("10.0.0.3", victim)).isTrue();
        assertThat(wrong("10.0.0.3", victim)).isFalse();
    }

    @Test
    void cambiareIndirizzoNonBastaPerProvarePerSempre() {
        String victim = newName();
        int tried = 0;
        for (int ip = 0; ip < 100; ip++) if (wrong("10.1.0." + ip, victim)) tried++;
        assertThat(tried).isEqualTo(LoginGuard.PER_USER);
    }

    @Test
    void chiAttaccaDaTanteRetiNonChiudeFuoriIlProprietario() {
        String owner = newName();
        assertThat(guard.begin("10.2.0.1", owner)).isZero();
        guard.succeeded("10.2.0.1", owner);
        for (int ip = 10; ip < 20; ip++) for (int i = 0; i < 5; i++) wrong("10.2.0." + ip, owner);
        assertThat(guard.begin("10.2.0.9", owner)).as("da una rete mai vista si aspetta").isPositive();
        for (int i = 0; i < 5; i++) assertThat(wrong("10.2.0.1", owner)).as("da casa sua si entra").isTrue();
        assertThat(wrong("10.2.0.1", owner)).as("ma anche lì solo cinque errori").isFalse();
    }

    @Test
    void centoPasswordNelloStessoIstanteENeControllaCinque() throws Exception {
        String name = users.register(newName(), "Una-password-lunga-3").getUsername();
        AtomicInteger checked = new AtomicInteger(), blocked = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(50)) {
            for (int i = 0; i < 100; i++) {
                var attempt = new UsernamePasswordAuthenticationToken(name, "sbagliata-numero-" + i);
                attempt.setDetails(new WebAuthenticationDetails("10.66.6.6", null));
                pool.submit(() -> {
                    try {
                        provider.authenticate(attempt);
                    } catch (BadCredentialsException e) {
                        checked.incrementAndGet();
                    } catch (LockedException e) {
                        blocked.incrementAndGet();
                    }
                });
            }
        }
        assertThat(checked.get()).isEqualTo(LoginGuard.PER_ADDRESS);
        assertThat(blocked.get()).isEqualTo(95);
        assertThat(guard.alerts(name)).hasSize(1);
    }

    @Test
    void inIpv6ContaTuttaLaRete() {
        assertThat(LoginGuard.network("2001:db8:1:2:aaaa::1")).isEqualTo(LoginGuard.network("2001:db8:1:2:bbbb::9"))
                .isNotEqualTo(LoginGuard.network("2001:db8:1:3::1"));
    }
}
