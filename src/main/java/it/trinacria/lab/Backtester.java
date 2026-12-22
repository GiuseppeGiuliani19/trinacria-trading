package it.trinacria.lab;

import java.util.Map;

/** Prova una strategia sui prezzi passati. La decisione presa alla chiusura di una candela si esegue a quella dopo. */
public final class Backtester {

    /** Oltre alla commissione: quanto peggiora in media il prezzo tra decisione ed esecuzione. */
    public static final double SLIPPAGE = 0.0005;

    /** Rendimenti e perdita massima sono in percentuale; {@code equity} parte da 100. */
    public record Result(double totalReturn, double holdReturn, double maxDrawdown, double holdDrawdown, int trades,
                         double winRate, double exposure, double fees, double[] equity, double[] hold) {}

    private Backtester() {}

    /** Prova da {@code from} (incluso) a {@code to} (escluso); le candele prima di {@code from} servono da rodaggio. */
    public static Result run(double[] closes, int from, int to, Strategy strategy, Map<String, Integer> params, double fee) {
        double cash = 100, units = 0, averageCost = 0, fees = 0, invested = 0;
        double peak = 100, drawdown = 0, holdPeak = 0, holdDrawdown = 0, pending = Double.NaN;
        int trades = 0, sells = 0, wins = 0, size = to - from;
        double[] equity = new double[size], hold = new double[size];
        double holdUnits = 100 / (closes[from] * (1 + SLIPPAGE) * (1 + fee));

        for (int i = from; i < to; i++) {
            double price = closes[i], total = cash + units * price;
            if (!Double.isNaN(pending)) {
                double difference = pending * total - units * price;
                // Sotto l'1% del capitale non vale la commissione
                if (Math.abs(difference) > total * 0.01 || (pending == 0 && units > 0)) {
                    if (difference > 0) {
                        double paid = price * (1 + SLIPPAGE);
                        double spend = Math.min(difference, cash / (1 + fee)), bought = spend / paid;
                        averageCost = (averageCost * units + spend * (1 + fee)) / (units + bought);
                        units += bought;
                        cash -= spend * (1 + fee);
                        fees += spend * fee;
                    } else {
                        double sold = pending == 0 ? units : Math.min(units, -difference / price);
                        double income = sold * price * (1 - SLIPPAGE);
                        cash += income * (1 - fee);
                        fees += income * fee;
                        units -= sold;
                        sells++;
                        if (income * (1 - fee) > averageCost * sold) wins++;
                    }
                    trades++;
                }
            }
            total = cash + units * price;
            double exposure = total > 0 ? units * price / total : 0;
            invested += exposure;
            pending = strategy.exposure(closes, i, exposure, params);
            equity[i - from] = total;
            hold[i - from] = holdUnits * price;
            peak = Math.max(peak, total);
            drawdown = Math.max(drawdown, 1 - total / peak);
            holdPeak = Math.max(holdPeak, holdUnits * price);
            holdDrawdown = Math.max(holdDrawdown, 1 - holdUnits * price / holdPeak);
        }
        return new Result(equity[size - 1] - 100, hold[size - 1] - 100, drawdown * 100, holdDrawdown * 100, trades,
                sells == 0 ? 0 : 100.0 * wins / sells, 100 * invested / size, fees, equity, hold);
    }
}
