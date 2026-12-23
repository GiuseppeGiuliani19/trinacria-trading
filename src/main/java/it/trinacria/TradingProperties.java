package it.trinacria;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param fee            commissione sul controvalore, pagata da chi esegue subito (taker)
 * @param welcomeEuro    euro finti regalati a chi si registra
 * @param maxOpenOrders  ordini aperti per utente
 * @param crew           agenti di sistema accesi (spenti nei test)
 * @param pricesUrl      servizio dei prezzi reali; vuoto per non usarlo
 * @param adminUsername  amministratore creato al primo avvio
 * @param adminPassword  se manca ne viene generata una e scritta nella console una volta sola
 * @param demo           sito dimostrativo: lo dice in ogni pagina e resta fuori dai motori di ricerca
 */
@ConfigurationProperties("trinacria")
public record TradingProperties(
        @DefaultValue("0.001") BigDecimal fee,
        @DefaultValue("10000") BigDecimal welcomeEuro,
        @DefaultValue("100") int maxOpenOrders,
        @DefaultValue("true") boolean crew,
        @DefaultValue("https://api.coingecko.com/api/v3") String pricesUrl,
        @DefaultValue("admin") String adminUsername,
        @DefaultValue("") String adminPassword,
        @DefaultValue("false") boolean demo) {}
