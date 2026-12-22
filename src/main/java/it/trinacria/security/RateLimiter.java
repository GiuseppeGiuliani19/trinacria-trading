package it.trinacria.security;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Quante volte si può fare la stessa cosa in un certo tempo. */
@Component
public class RateLimiter {

    private record Window(long endsAt, int count) {}

    public static class TooMany extends RuntimeException {
        TooMany(String message) {
            super(message, null, false, false);
        }
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public boolean allow(String key, int max, int seconds) {
        long now = System.nanoTime() / 1_000_000;
        return windows.compute(key, (k, w) -> w == null || w.endsAt() <= now
                ? new Window(now + seconds * 1000L, 1) : new Window(w.endsAt(), Math.min(w.count() + 1, max + 1))).count() <= max;
    }

    public void check(String key, int max, int seconds, String message) {
        if (!allow(key, max, seconds)) throw new TooMany(message);
    }

    @Scheduled(fixedDelayString = "PT1M")
    void forget() {
        long now = System.nanoTime() / 1_000_000;
        windows.values().removeIf(w -> w.endsAt() <= now);
    }
}
