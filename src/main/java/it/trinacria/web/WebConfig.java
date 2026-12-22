package it.trinacria.web;

import it.trinacria.market.Market;
import it.trinacria.market.TradingEngine;
import java.io.IOException;
import java.time.Duration;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.io.Resource;
import org.springframework.format.FormatterRegistry;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

@Configuration
class WebConfig implements WebMvcConfigurer {

    /** Nelle API i mercati si chiamano BTC-EUR; un nome sconosciuto è una pagina che non esiste. */
    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(new Converter<String, Market>() {
            @Override
            public Market convert(String symbol) {
                return Market.of(symbol).orElseThrow(TradingEngine.NotFound::new);
            }
        });
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // I file di Angular hanno un codice nel nome che cambia a ogni versione: si possono tenere per sempre
        registry.addResourceHandler("/*.js", "/*.css", "/media/**").addResourceLocations("classpath:/static/", "classpath:/static/media/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).immutable());
        registry.addResourceHandler("/**").addResourceLocations("classpath:/static/").setCacheControl(CacheControl.noCache())
                .resourceChain(true).addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource file = super.getResource(path, location);
                        // Gli indirizzi delle pagine li conosce Angular: si risponde sempre con la pagina principale
                        boolean page = !path.startsWith("api") && !path.startsWith("ws") && path.indexOf('.') < 0;
                        return file != null || !page ? file : super.getResource("index.html", location);
                    }
                });
    }

    @Override
    public void addViewControllers(org.springframework.web.servlet.config.annotation.ViewControllerRegistry registry) {
        registry.addViewController("/").setViewName("forward:/index.html");
    }
}
