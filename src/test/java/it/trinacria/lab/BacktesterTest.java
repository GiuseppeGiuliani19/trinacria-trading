package it.trinacria.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import it.trinacria.market.OrderRejected;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class BacktesterTest {

    private static double[] prices(int count, long seed) {
        Random random = new Random(seed);
        double[] result = new double[count];
        double price = 100;
        for (int i = 0; i < count; i++) result[i] = price *= Math.exp(random.nextGaussian() * 0.02);
        return result;
    }

    @Test
    void inSalitaCostanteLIncrocioDiMedieGuadagnaMaMenoDiChiAspetta() {
        double[] up = new double[200];
        for (int i = 0; i < up.length; i++) up[i] = 100 + i;
        var result = Backtester.run(up, 0, up.length, Strategy.MA_CROSS, Map.of("fast", 5, "slow", 20), 0.001);
        assertThat(result.trades()).isEqualTo(1);
        // Decide alla candela 19 (prezzo 119), compra alla 20 (prezzo 120) e arriva a 299
        assertThat(result.totalReturn()).isCloseTo(100 * 299 / (120 * 1.0005 * 1.001) - 100, within(1e-9));
        assertThat(result.holdReturn()).isGreaterThan(result.totalReturn());
        assertThat(result.maxDrawdown()).isLessThan(0.2);
    }

    @Test
    void inDiscesaRestaFuoriENonPerde() {
        double[] down = new double[100];
        for (int i = 0; i < down.length; i++) down[i] = 200 - i;
        var result = Backtester.run(down, 0, down.length, Strategy.MA_CROSS, Map.of("fast", 5, "slow", 20), 0.001);
        assertThat(result.trades()).isZero();
        assertThat(result.totalReturn()).isZero();
        assertThat(result.holdReturn()).isLessThan(-40);
    }

    @ParameterizedTest
    @EnumSource(Strategy.class)
    void nessunaStrategiaGuardaIlFuturo(Strategy strategy) {
        double[] prices = prices(400, 7), changed = prices.clone();
        for (int i = 300; i < changed.length; i++) changed[i] *= 3;
        var params = strategy.validate(Map.of());
        double[] original = Backtester.run(prices, 0, 400, strategy, params, 0.001).equity();
        double[] withFuture = Backtester.run(changed, 0, 400, strategy, params, 0.001).equity();
        assertThat(Arrays.copyOf(withFuture, 300)).containsExactly(Arrays.copyOf(original, 300));
    }

    @ParameterizedTest
    @EnumSource(Strategy.class)
    void leCommissioniPeggioranoSempreIlRisultato(Strategy strategy) {
        double[] prices = prices(600, 11);
        var params = strategy.validate(Map.of());
        var cheap = Backtester.run(prices, 0, 600, strategy, params, 0.0);
        var costly = Backtester.run(prices, 0, 600, strategy, params, 0.01);
        assertThat(cheap.trades()).isPositive();
        assertThat(costly.totalReturn()).isLessThan(cheap.totalReturn());
        assertThat(Arrays.stream(costly.equity()).allMatch(value -> value > 0)).isTrue();
        assertThat(cheap.fees()).isZero();
        assertThat(costly.exposure()).isBetween(0.0, 100.0);
    }

    @Test
    void iParametriAssurdiVengonoRifiutati() {
        assertThatThrownBy(() -> Strategy.MA_CROSS.validate(Map.of("fast", 30, "slow", 10)))
                .isInstanceOf(OrderRejected.class).hasMessageContaining("più corta");
        assertThatThrownBy(() -> Strategy.RSI.validate(Map.of("period", -1))).isInstanceOf(OrderRejected.class);
        assertThatThrownBy(() -> Strategy.BREAKOUT.validate(Map.of("enter", Integer.MAX_VALUE))).isInstanceOf(OrderRejected.class);
        assertThat(Strategy.RSI.validate(Map.of("inventato", 5))).containsOnlyKeys("period", "low", "high");
    }
}
