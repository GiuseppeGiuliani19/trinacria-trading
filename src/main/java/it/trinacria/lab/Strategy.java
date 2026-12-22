package it.trinacria.lab;

import it.trinacria.market.OrderRejected;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Le strategie. La stessa funzione decide per gli agenti dal vivo e nelle prove sui prezzi passati,
 * quindi ciò che si vede nel laboratorio è davvero ciò che farebbe l'agente.
 */
public enum Strategy {

    MA_CROSS("Incrocio di medie",
            "Compra quando la media veloce supera quella lenta, vende quando torna sotto. Segue la tendenza.",
            List.of(new Param("fast", "Media veloce (candele)", 2, 50, 8, new int[] {4, 6, 8, 12, 16, 24}),
                    new Param("slow", "Media lenta (candele)", 5, 200, 21, new int[] {21, 30, 50, 80, 120, 160}))) {
        @Override
        public double exposure(double[] closes, int i, double current, Map<String, Integer> p) {
            int slow = p.get("slow");
            if (i + 1 < slow) return Double.NaN;
            return average(closes, i, p.get("fast")) > average(closes, i, slow) ? 1 : 0;
        }

        @Override
        public int warmup(Map<String, Integer> p) {
            return p.get("slow");
        }

        @Override
        String problem(Map<String, Integer> p) {
            return p.get("fast") >= p.get("slow") ? "La media veloce deve essere più corta di quella lenta." : null;
        }
    },

    RSI("Contro tendenza (RSI)",
            "Compra quando il prezzo è sceso troppo in fretta, vende quando è salito troppo in fretta.",
            List.of(new Param("period", "Periodo (candele)", 2, 50, 14, new int[] {7, 10, 14, 21, 28}),
                    new Param("low", "Compra sotto", 5, 50, 30, new int[] {20, 25, 30, 35, 40}),
                    new Param("high", "Vendi sopra", 50, 95, 65, new int[] {55, 60, 65, 70, 80}))) {
        @Override
        public double exposure(double[] closes, int i, double current, Map<String, Integer> p) {
            int period = p.get("period");
            if (i < period) return Double.NaN;
            double up = 0, down = 0;
            for (int k = i - period + 1; k <= i; k++) {
                double change = closes[k] - closes[k - 1];
                if (change > 0) up += change;
                else down -= change;
            }
            if (up + down == 0) return Double.NaN;
            double rsi = 100 * up / (up + down);
            return rsi < p.get("low") ? 1 : rsi > p.get("high") ? 0 : Double.NaN;
        }

        @Override
        public int warmup(Map<String, Integer> p) {
            return p.get("period") + 1;
        }

        @Override
        String problem(Map<String, Integer> p) {
            return p.get("low") >= p.get("high") ? "La soglia di acquisto deve essere più bassa di quella di vendita." : null;
        }
    },

    BREAKOUT("Rottura dei massimi",
            "Compra quando il prezzo supera il massimo recente, vende quando scende sotto il minimo recente.",
            List.of(new Param("enter", "Massimo delle ultime (candele)", 3, 200, 20, new int[] {10, 20, 30, 50, 80, 120}),
                    new Param("exit", "Minimo delle ultime (candele)", 2, 200, 10, new int[] {5, 10, 20, 30, 50, 80}))) {
        @Override
        public double exposure(double[] closes, int i, double current, Map<String, Integer> p) {
            if (i < warmup(p) - 1) return Double.NaN;
            double highest = Double.NEGATIVE_INFINITY, lowest = Double.POSITIVE_INFINITY;
            for (int k = i - p.get("enter"); k < i; k++) highest = Math.max(highest, closes[k]);
            for (int k = i - p.get("exit"); k < i; k++) lowest = Math.min(lowest, closes[k]);
            return closes[i] > highest ? 1 : closes[i] < lowest ? 0 : Double.NaN;
        }

        @Override
        public int warmup(Map<String, Integer> p) {
            return Math.max(p.get("enter"), p.get("exit")) + 1;
        }
    },

    REBALANCE("Quota fissa",
            "Tiene sempre investita la stessa parte del capitale: compra se scende, vende se sale.",
            List.of(new Param("share", "Quota investita (%)", 5, 95, 50, new int[] {20, 35, 50, 65, 80}),
                    new Param("band", "Ribilancia oltre (punti %)", 1, 30, 5, new int[] {2, 4, 6, 10, 15}))) {
        @Override
        public double exposure(double[] closes, int i, double current, Map<String, Integer> p) {
            double share = p.get("share") / 100.0;
            return Math.abs(current - share) * 100 > p.get("band") ? share : Double.NaN;
        }

        @Override
        public int warmup(Map<String, Integer> p) {
            return 1;
        }
    };

    /** {@code grid}: i valori provati quando si cercano i parametri migliori. */
    public record Param(String key, String label, int min, int max, int initial, int[] grid) {}

    public final String label;
    public final String description;
    public final List<Param> params;

    Strategy(String label, String description, List<Param> params) {
        this.label = label;
        this.description = description;
        this.params = params;
    }

    /**
     * Quota del capitale da tenere investita (da 0 a 1) dopo la chiusura della candela {@code i}.
     * Guarda solo le candele fino a {@code i}, mai quelle dopo. NaN: resta come sei.
     */
    public abstract double exposure(double[] closes, int i, double current, Map<String, Integer> params);

    /** Quante candele servono prima di poter decidere. */
    public abstract int warmup(Map<String, Integer> params);

    String problem(Map<String, Integer> params) {
        return null;
    }

    /** Controlla i parametri ricevuti e aggiunge i valori iniziali per quelli che mancano. */
    public Map<String, Integer> validate(Map<String, Integer> given) {
        Map<String, Integer> result = new TreeMap<>();
        Map<String, Integer> input = given == null ? Map.of() : given;
        for (Param param : params) {
            Integer value = input.get(param.key());
            if (value == null) value = param.initial();
            if (value < param.min() || value > param.max()) {
                throw new OrderRejected(param.label() + ": scegli un valore da " + param.min() + " a " + param.max() + ".");
            }
            result.put(param.key(), value);
        }
        String problem = problem(result);
        if (problem != null) throw new OrderRejected(problem);
        return result;
    }

    private static double average(double[] values, int last, int count) {
        double sum = 0;
        for (int k = last - count + 1; k <= last; k++) sum += values[k];
        return sum / count;
    }
}
