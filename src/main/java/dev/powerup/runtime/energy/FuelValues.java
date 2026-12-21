package dev.powerup.runtime.energy;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Platform-independent fuel value table. Maps fuel identifiers to the total
 * energy they can produce and the burn duration in ticks.
 */
public final class FuelValues {
    public record FuelValue(long totalEnergy, int burnTicks) {
        public FuelValue {
            if (totalEnergy <= 0 || totalEnergy > 1_000_000_000L) {
                throw new IllegalArgumentException("Total energy must be positive and bounded");
            }
            if (burnTicks <= 0 || burnTicks > 72_000) {
                throw new IllegalArgumentException("Burn ticks must be positive and bounded");
            }
        }
    }

    private static final Map<String, FuelValue> VALUES = Map.of(
            "minecraft:coal", new FuelValue(8_000, 800),
            "minecraft:charcoal", new FuelValue(8_000, 800),
            "minecraft:coal_block", new FuelValue(72_000, 7_200),
            "minecraft:planks", new FuelValue(1_500, 300),
            "minecraft:stick", new FuelValue(500, 100),
            "minecraft:lava_bucket", new FuelValue(80_000, 8_000));

    private FuelValues() {
    }

    public static FuelValue get(String fuelId) {
        Objects.requireNonNull(fuelId, "fuelId");
        return VALUES.get(fuelId);
    }

    public static boolean isFuel(String fuelId) {
        return fuelId != null && VALUES.containsKey(fuelId);
    }

    public static Set<String> supportedFuels() {
        return Set.copyOf(VALUES.keySet());
    }
}
