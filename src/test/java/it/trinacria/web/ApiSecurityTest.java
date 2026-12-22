package it.trinacria.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import it.trinacria.TestBase;
import it.trinacria.market.Asset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class ApiSecurityTest extends TestBase {

    private static final String PASSWORD = "Una-password-lunga-3";
    private static final AtomicInteger ADDRESS = new AtomicInteger();

    @Autowired MockMvc mvc;

    /** Ogni persona arriva dal suo indirizzo, come nella realtà. */
    private final class Person {
        final String name;
        final String address = "10.9." + ADDRESS.incrementAndGet() / 250 + "." + ADDRESS.get() % 250;
        MockHttpSession session = new MockHttpSession();

        Person(String name) {
            this.name = name;
        }

        RequestPostProcessor here() {
            return request -> {
                request.setRemoteAddr(address);
                return request;
            };
        }

        MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request) {
            return request.session(session).with(here()).with(csrf());
        }

        Person register() throws Exception {
            mvc.perform(with(post("/api/auth/register")).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(name, PASSWORD))).andExpect(status().isCreated());
            return this;
        }

        int login(String password) throws Exception {
            var result = mvc.perform(with(post("/api/auth/login")).param("username", name).param("password", password)).andReturn();
            if (result.getResponse().getStatus() == 204) session = (MockHttpSession) result.getRequest().getSession();
            return result.getResponse().getStatus();
        }

        Person enter() throws Exception {
            assertThat(login(PASSWORD)).isEqualTo(204);
            return this;
        }

        String order(String fields) throws Exception {
            return mvc.perform(with(post("/api/orders")).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"market\":\"BTC-EUR\",\"side\":\"BUY\",\"type\":\"LIMIT\"," + fields + "}"))
                    .andReturn().getResponse().getContentAsString();
        }
    }

    private Person someone() throws Exception {
        return new Person(newName()).register().enter();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/orders", "/api/orders/open", "/api/portfolio", "/api/trades", "/api/movements", "/api/agents",
            "/api/markets/BTC-EUR/book", "/api/account/alerts", "/api/qualcosa", "/%61pi/portfolio", "/ws"})
    void senzaAccessoNonSiVedeNiente(String path) throws Exception {
        mvc.perform(get(java.net.URI.create(path))).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Devi accedere."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/control", "/api/control/users", "/api/control/security", "/api/control/inventato", "/%61pi/control/users"})
    void lAreaDiControlloPerGliAltriNonEsiste(String path) throws Exception {
        var uri = java.net.URI.create(path);
        mvc.perform(get(uri)).andExpect(status().isNotFound());
        mvc.perform(someone().with(get(uri))).andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Non trovato"));
    }

    @Test
    void ognunoVedeEToccaSoloLeSueCose() throws Exception {
        Person anna = someone(), bruno = someone();
        int order = JsonPath.read(anna.order("\"price\":39000,\"quantity\":0.1"), "$.id");
        String agent = mvc.perform(anna.with(post("/api/agents")).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Mio","market":"BTC-EUR","strategy":"RSI","params":{},"interval":5,"budget":100,"maxLossPct":10}"""))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        int agentId = JsonPath.read(agent, "$.id");

        mvc.perform(bruno.with(delete("/api/orders/" + order))).andExpect(status().isNotFound());
        mvc.perform(bruno.with(delete("/api/orders"))).andExpect(jsonPath("$.cancelled").value(0));
        mvc.perform(bruno.with(get("/api/agents/" + agentId + "/log"))).andExpect(status().isNotFound());
        mvc.perform(bruno.with(post("/api/agents/" + agentId + "/pause"))).andExpect(status().isNotFound());
        mvc.perform(bruno.with(delete("/api/agents/" + agentId).param("sell", "true"))).andExpect(status().isNotFound());
        for (String path : List.of("/api/orders/open", "/api/agents")) {
            mvc.perform(bruno.with(get(path))).andExpect(jsonPath("$", hasSize(0)));
            mvc.perform(anna.with(get(path))).andExpect(jsonPath("$", hasSize(1)));
        }
        mvc.perform(bruno.with(get("/api/orders"))).andExpect(jsonPath("$.items", hasSize(0)));
        mvc.perform(bruno.with(get("/api/movements"))).andExpect(jsonPath("$.items", hasSize(1)));
    }

    @Test
    void iCampiInPiuNonCambianoNulla() throws Exception {
        Person anna = someone(), bruno = someone();
        String result = anna.order("\"price\":39000,\"quantity\":0.1,\"userId\":%d,\"filled\":0.1,\"status\":\"FILLED\",\"reserved\":0,\"agentId\":1".formatted(id(bruno)));
        assertThat((String) JsonPath.read(result, "$.status")).isEqualTo("OPEN");
        assertAmount(id(anna), Asset.EUR, "10000", "3900");
        assertAmount(id(bruno), Asset.EUR, "10000", "0");
        String name = newName();
        mvc.perform(post("/api/auth/register").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\",\"role\":\"ADMIN\",\"admin\":true,\"id\":2}".formatted(name, PASSWORD)))
                .andExpect(status().isCreated());
        assertThat(jdbc.sql("select role from app_user where username = :n").param("n", name).query(String.class).single()).isEqualTo("TRADER");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"price\":39000,\"quantity\":-1", "\"price\":39000,\"quantity\":1e400", "\"price\":\"NaN\",\"quantity\":1",
            "\"price\":39000,\"quantity\":\"1; drop table balance\"", "\"price\":39000,\"quantity\":[1]", "\"price\":39000",
            "\"price\":39000,\"quantity\":1E-999999999", "\"price\":1e999999999,\"quantity\":1", "\"price\":null,\"quantity\":1",
            "\"price\":39000,\"quantity\":0.1,\"clientId\":\"<script>\"", "\"quantity\":0.1,\"price\":39000,\"market\":\"../../etc\""})
    void iDatiAssurdiVengonoRifiutatiConUnMessaggio(String fields) throws Exception {
        Person anna = someone();
        var response = mvc.perform(anna.with(post("/api/orders")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"market\":\"BTC-EUR\",\"side\":\"BUY\",\"type\":\"LIMIT\"," + fields + "}")).andReturn().getResponse();
        assertThat(response.getStatus()).isIn(400, 404, 422);
        assertThat(response.getContentAsString()).contains("message").doesNotContain("Exception", "it.trinacria", "SQL");
        assertAmount(id(anna), Asset.EUR, "10000", "0");
    }

    @Test
    void unAltroSitoNonPuoInviareRichiesteAlPostoMio() throws Exception {
        Person anna = someone();
        mvc.perform(post("/api/orders").session(anna.session).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(delete("/api/orders").session(anna.session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").session(anna.session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/orders").session(anna.session).with(csrf().useInvalidToken()).content("{}")).andExpect(status().isForbidden());
    }

    @Test
    void dopoCinquePasswordSbagliateNonEntraNemmenoQuellaGiustaEIlProprietarioLoSa() throws Exception {
        Person anna = new Person(newName()).register(), thief = new Person(anna.name);
        for (int i = 0; i < 5; i++) assertThat(thief.login("sbagliata-numero-" + i)).isEqualTo(401);
        assertThat(thief.login(PASSWORD)).isEqualTo(429);
        anna.enter();
        mvc.perform(anna.with(get("/api/auth/me"))).andExpect(jsonPath("$.user.alerts").value(1));
        mvc.perform(anna.with(get("/api/account/alerts"))).andExpect(jsonPath("$[0].ip").value(thief.address));
    }

    @Test
    void nonSiPuoRiempireIlDiarioConPausaERiavvio() throws Exception {
        Person anna = someone();
        mvc.perform(anna.with(post("/api/agents")).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Prova","market":"BTC-EUR","strategy":"REBALANCE","params":{},"interval":60,"budget":100,"maxLossPct":20}"""))
                .andExpect(status().isCreated());
        long agent = jdbc.sql("select id from agent where user_id = :id").param("id", id(anna)).query(Long.class).single();
        int accepted = 0;
        for (int i = 0; i < 40; i++) {
            String action = i % 2 == 0 ? "pause" : "resume";
            if (mvc.perform(anna.with(post("/api/agents/" + agent + "/" + action))).andReturn().getResponse().getStatus() == 200) accepted++;
        }
        assertThat(accepted).as("con la creazione fanno 20 operazioni in un minuto").isEqualTo(19);
        mvc.perform(anna.with(delete("/api/agents/" + agent))).andExpect(status().isNoContent());
    }

    @Test
    void nelDatabaseCeSoloLImprontaDellaPassword() throws Exception {
        Person anna = someone();
        String hash = jdbc.sql("select password_hash from app_user where username = :n").param("n", anna.name).query(String.class).single();
        assertThat(hash).startsWith("$2a$12$").doesNotContain(PASSWORD);
    }

    @Test
    void cambiarePasswordChiudeLeAltreSessioni() throws Exception {
        Person here = someone(), elsewhere = new Person(here.name).enter();
        String body = "{\"current\":\"%s\",\"next\":\"%s\"}";
        mvc.perform(here.with(post("/api/account/password")).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted("sbagliata-del-tutto", "Nuova-password-77"))).andExpect(status().isUnprocessableContent());
        mvc.perform(here.with(post("/api/account/password")).contentType(MediaType.APPLICATION_JSON)
                .content(body.formatted(PASSWORD, "Nuova-password-77"))).andExpect(status().isNoContent());
        mvc.perform(here.with(get("/api/portfolio"))).andExpect(status().isOk());
        mvc.perform(elsewhere.with(get("/api/portfolio"))).andExpect(status().isUnauthorized());
        assertThat(new Person(here.name).login(PASSWORD)).isEqualTo(401);
    }

    @Test
    void lAmministratoreDisattivaUnUtenteETuttoSiFerma() throws Exception {
        Person admin = new Person("admin"), anna = someone();
        assertThat(admin.login("Password-di-prova-1")).isEqualTo(204);
        anna.order("\"price\":39000,\"quantity\":0.1");
        mvc.perform(admin.with(get("/api/control/users"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("$2a$"))));
        mvc.perform(admin.with(post("/api/control/users/" + id(anna) + "/disable"))).andExpect(status().is2xxSuccessful());
        mvc.perform(anna.with(get("/api/portfolio"))).andExpect(status().isUnauthorized());
        assertThat(new Person(anna.name).login(PASSWORD)).isEqualTo(401);
        assertAmount(id(anna), Asset.EUR, "10000", "0");
        mvc.perform(admin.with(post("/api/control/users/1/enable"))).andExpect(status().isNotFound());
        mvc.perform(admin.with(get("/api/control"))).andExpect(jsonPath("$.audit.ok").value(true));
    }

    @Test
    void leRisposteHannoLeDifeseDelBrowser() throws Exception {
        mvc.perform(get("/api/auth/me").secure(true)).andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe"))))
                .andExpect(header().string("X-Content-Type-Options", "nosniff")).andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().exists("Strict-Transport-Security"))
                .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    @Test
    void leRichiesteEnormiSiFermanoSubito() throws Exception {
        for (String path : List.of("/api/auth/register", "/%61pi/auth/register")) {
            mvc.perform(post(java.net.URI.create(path)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("x".repeat(40_000)))
                    .andExpect(status().is(413));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Alice", "BOB", "admin", "ADMIN", "root", "a", "nome con spazi", "<b>ciao</b>", "аdmin", "' or 1=1 --"})
    void iNomiRiservatiONonValidiNonSiPossonoPrendere(String name) throws Exception {
        mvc.perform(post("/api/auth/register").with(csrf()).with(new Person(name).here()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(name, PASSWORD))).andExpect(status().isUnprocessableContent());
    }

    private long id(Person person) {
        return jdbc.sql("select id from app_user where username = :n").param("n", person.name).query(Long.class).single();
    }
}
