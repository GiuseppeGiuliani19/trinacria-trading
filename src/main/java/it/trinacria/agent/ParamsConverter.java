package it.trinacria.agent;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Parametri di una strategia nel database: {@code fast=8;slow=21}. */
@Converter
class ParamsConverter implements AttributeConverter<Map<String, Integer>, String> {
    @Override
    public String convertToDatabaseColumn(Map<String, Integer> params) {
        return new TreeMap<>(params).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(";"));
    }

    @Override
    public Map<String, Integer> convertToEntityAttribute(String text) {
        Map<String, Integer> params = new TreeMap<>();
        for (String pair : text.split(";")) {
            int at = pair.indexOf('=');
            if (at > 0) params.put(pair.substring(0, at), Integer.valueOf(pair.substring(at + 1)));
        }
        return params;
    }
}
