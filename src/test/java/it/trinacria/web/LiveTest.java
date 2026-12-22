package it.trinacria.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import it.trinacria.TestBase;
import it.trinacria.market.Market;
import it.trinacria.market.NewOrder;
import it.trinacria.market.Side;
import it.trinacria.security.UserService;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Il collegamento in tempo reale vero, su una porta vera, con un cliente scritto a mano. */
class LiveTest extends TestBase {

    private static final String PASSWORD = "Una-password-lunga-3";
    @LocalServerPort int port;
    @Autowired UserService users;

    private final class Browser implements WebSocket.Listener {
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
        final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        private final StringBuilder partial = new StringBuilder();
        WebSocket socket;

        Browser login(String name) throws Exception {
            http.send(HttpRequest.newBuilder(uri("http", "/api/auth/me")).build(), HttpResponse.BodyHandlers.discarding());
            assertThat(post("/api/auth/login", "username=" + name + "&password=" + PASSWORD)).isEqualTo(204);
            http.send(HttpRequest.newBuilder(uri("http", "/api/auth/me")).build(), HttpResponse.BodyHandlers.discarding());
            return this;
        }

        int post(String path, String form) throws Exception {
            String token = cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue).findFirst().orElseThrow();
            return http.send(HttpRequest.newBuilder(uri("http", path)).header("X-XSRF-TOKEN", token)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        }

        Browser connect(String origin) throws Exception {
            var builder = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5));
            if (origin != null) builder.header("Origin", origin);
            socket = builder.buildAsync(uri("ws", "/ws"), this).get();
            send("CONNECT\naccept-version:1.2\nhost:localhost\n\n");
            assertThat(frames.poll(5, TimeUnit.SECONDS)).startsWith("CONNECTED");
            return this;
        }

        void send(String frame) {
            socket.sendText(frame + "\0", true).join();
        }

        void subscribe(String id, String destination) {
            send("SUBSCRIBE\nid:" + id + "\ndestination:" + destination + "\n\n");
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                if (!partial.toString().isBlank()) frames.add(partial.toString());
                partial.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            closed.countDown();
            return null;
        }
    }

    private URI uri(String scheme, String path) {
        return URI.create(scheme + "://localhost:" + port + path);
    }

    private String person() {
        return users.register(newName(), PASSWORD).getUsername();
    }

    @Test
    void ognunoRiceveSoloINotiziariConsentitiELeProprieCose() throws Exception {
        String anna = person(), bruno = person();
        Browser a = new Browser().login(anna).connect(null), b = new Browser().login(bruno).connect("http://localhost:" + port);
        a.subscribe("mie", "/user/queue/events");
        b.subscribe("sue", "/user/queue/events");
        // Tutti i modi per spiare o fingersi il server: vengono ignorati
        b.subscribe("x1", "/user/" + anna + "/queue/events");
        b.subscribe("x2", "/topic/**");
        b.subscribe("x3", "/queue/**");
        b.subscribe("x4", "/queue/events-user*");
        b.send("SEND\ndestination:/user/" + anna + "/queue/events\n\n{\"type\":\"falso\"}");
        b.send("SEND\ndestination:/topic/markets\n\n[]");
        Thread.sleep(300);

        long annaId = jdbc.sql("select id from app_user where username = :n").param("n", anna).query(Long.class).single();
        engine.place(NewOrder.limit(annaId, Market.BTC, Side.BUY, dec("39000"), dec("0.01")));

        assertThat(a.frames.poll(5, TimeUnit.SECONDS)).contains("subscription:mie", "\"type\":\"orders\"", "39000");
        assertThat(a.frames.poll(500, TimeUnit.MILLISECONDS)).isNull();
        assertThat(b.frames).isEmpty();
        b.subscribe("ok", "/topic/market.BTC-EUR");
        Thread.sleep(200);
        engine.cancelAll(annaId, null);
        assertThat(b.frames.poll(5, TimeUnit.SECONDS)).contains("subscription:ok").doesNotContain(anna);
    }

    @Test
    void senzaAccessoODaUnAltroSitoNonCiSiCollega() throws Exception {
        assertThatThrownBy(() -> new Browser().connect(null)).isInstanceOf(ExecutionException.class);
        Browser anna = new Browser().login(person());
        assertThatThrownBy(() -> anna.connect("https://sito-cattivo.example")).isInstanceOf(ExecutionException.class);
    }

    @Test
    void uscendoSiChiudeAncheIlCollegamento() throws Exception {
        Browser anna = new Browser().login(person()).connect(null);
        assertThat(anna.post("/api/auth/logout", "")).isEqualTo(204);
        assertThat(anna.closed.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void alSestoAccessoSiChiudeAncheIlCollegamentoDelPrimo() throws Exception {
        String anna = person();
        Browser first = new Browser().login(anna).connect(null), second = new Browser().login(anna).connect(null);
        for (int i = 3; i <= 5; i++) new Browser().login(anna);
        assertThat(first.closed.getCount()).as("con cinque accessi resta aperto").isEqualTo(1);
        new Browser().login(anna);
        assertThat(first.closed.await(3, TimeUnit.SECONDS)).as("il collegamento del primo accesso si chiude").isTrue();
        assertThat(second.closed.getCount()).as("gli altri restano aperti").isEqualTo(1);
    }
}
