package it.trinacria.web;

import static org.assertj.core.api.Assertions.assertThat;

import it.trinacria.TestBase;
import it.trinacria.security.UserService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** Le impostazioni per Render: dietro due proxy, in HTTPS, con l'avviso di sito dimostrativo. */
@ActiveProfiles("render")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:online;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH")
class OnlineTest extends TestBase {

    private static final String PASSWORD = "Una-password-lunga-3";
    @LocalServerPort int port;
    @Autowired UserService users;
    private final HttpClient http = HttpClient.newHttpClient();

    /** Come arriva da Render: l'indirizzo vero sta solo nell'intestazione di Cloudflare. */
    private HttpRequest.Builder from(String ip, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("CF-Connecting-IP", ip)
                .header("X-Forwarded-For", "192.0.2.77, 10.0.0.1").header("X-Forwarded-Proto", "https");
    }

    private HttpResponse<String> me(String ip) throws Exception {
        return http.send(from(ip, "/api/auth/me").build(), HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> cookies(HttpResponse<?> response) {
        return response.headers().allValues("Set-Cookie");
    }

    private HttpResponse<String> login(String ip, String name, String password) throws Exception {
        String token = cookies(me(ip)).stream().filter(c -> c.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow().split("[=;]")[1];
        return http.send(from(ip, "/api/auth/login").header("Cookie", "XSRF-TOKEN=" + token).header("X-XSRF-TOKEN", token)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + name + "&password=" + password)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void siPresentaComeDimostrativoEViaggiaSoloInHttps() throws Exception {
        String name = users.register(newName(), PASSWORD).getUsername();
        HttpResponse<String> page = me("203.0.113.1");
        assertThat(page.body()).contains("\"demo\":true");
        assertThat(page.headers().firstValue("X-Robots-Tag")).hasValue("noindex");
        assertThat(page.headers().firstValue("Strict-Transport-Security")).isPresent();
        HttpResponse<String> entered = login("203.0.113.1", name, PASSWORD);
        assertThat(entered.statusCode()).isEqualTo(204);
        assertThat(cookies(entered)).anyMatch(c -> c.startsWith("SESSIONE=")).allMatch(c -> c.contains("Secure"));
    }

    @Test
    void ogniVisitatoreHaIlSuoIndirizzo() throws Exception {
        String name = users.register(newName(), PASSWORD).getUsername();
        for (int i = 0; i < 5; i++) assertThat(login("203.0.113.5", name, "sbagliata").statusCode()).isEqualTo(401);
        assertThat(login("203.0.113.5", name, PASSWORD).statusCode()).isEqualTo(429);
        assertThat(login("203.0.113.6", name, PASSWORD).statusCode()).isEqualTo(204);
    }

    @Test
    void ilCollegamentoInTempoRealeAccettaSoloIlSitoStesso() throws Exception {
        String name = users.register(newName(), PASSWORD).getUsername();
        String cookie = cookies(login("203.0.113.8", name, PASSWORD)).stream().map(c -> c.split(";")[0]).collect(Collectors.joining("; "));
        assertThat(connects(cookie, "https://127.0.0.1")).isTrue();
        assertThat(connects(cookie, "https://sito-cattivo.example")).isFalse();
    }

    private boolean connects(String cookie, String origin) throws InterruptedException {
        try {
            http.newWebSocketBuilder().header("Cookie", cookie).header("Origin", origin).header("CF-Connecting-IP", "203.0.113.8")
                    .header("X-Forwarded-Proto", "https").buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws"), new WebSocket.Listener() {}).get().abort();
            return true;
        } catch (ExecutionException e) {
            return false;
        }
    }
}
