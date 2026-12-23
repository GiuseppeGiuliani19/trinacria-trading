package it.trinacria.price;

import it.trinacria.TradingProperties;
import it.trinacria.market.Market;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/** Prezzi pubblici di CoinGecko: non serve nessuna chiave. */
@Component
class CoinGecko implements PriceSource {

    private final RestClient client;
    private final boolean enabled;

    CoinGecko(TradingProperties settings) {
        enabled = !settings.pricesUrl().isBlank();
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        client = RestClient.builder().requestFactory(factory).baseUrl(enabled ? settings.pricesUrl() : "http://localhost")
                .defaultHeader("Accept", "application/json").build();
    }

    @Override
    public Map<Market, Quote> quotes() {
        String ids = Arrays.stream(Market.values()).map(m -> m.coinGeckoId).collect(Collectors.joining(","));
        JsonNode body = get("/simple/price?ids={ids}&vs_currencies=eur&include_24hr_change=true", ids);
        Map<Market, Quote> quotes = new EnumMap<>(Market.class);
        for (Market market : Market.values()) {
            JsonNode node = body.path(market.coinGeckoId);
            double price = node.path("eur").asDouble(0);
            if (price > 0) quotes.put(market, new Quote(price, node.path("eur_24h_change").asDouble(0)));
        }
        if (quotes.isEmpty()) throw new Unavailable("CoinGecko ha risposto senza prezzi.");
        return quotes;
    }

    @Override
    public List<Point> history(Market market, int days) {
        JsonNode body = get("/coins/{id}/market_chart?vs_currency=eur&days={days}", market.coinGeckoId, days);
        List<Point> points = new ArrayList<>();
        long previous = 0;
        for (JsonNode pair : body.path("prices")) {
            long at = pair.path(0).asLong(0) / 1000;
            double price = pair.path(1).asDouble(0);
            if (price > 0 && at > previous) {
                points.add(new Point(at, price));
                previous = at;
            }
        }
        if (points.size() < 2) throw new Unavailable("CoinGecko ha risposto senza storico.");
        return points;
    }

    private JsonNode get(String path, Object... variables) {
        if (!enabled) throw new Unavailable("I prezzi reali sono disattivati.");
        try {
            JsonNode body = client.get().uri(path, variables).retrieve().body(JsonNode.class);
            if (body == null) throw new Unavailable("CoinGecko ha dato una risposta vuota.");
            return body;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new Unavailable(status == 429 ? "CoinGecko ha ricevuto troppe richieste: riprova tra un minuto."
                    : "CoinGecko ha risposto con l'errore " + status + ".", status == 429 || status >= 500);
        } catch (RestClientException e) {
            throw new Unavailable("CoinGecko non risponde: controlla la connessione.", slow(e));
        }
    }

    /** Tempo scaduto, non rete assente: succede quando il computer è lento ad avviarsi, e poco dopo funziona. */
    static boolean slow(RestClientException e) {
        return e.getMostSpecificCause() instanceof HttpTimeoutException;
    }
}
