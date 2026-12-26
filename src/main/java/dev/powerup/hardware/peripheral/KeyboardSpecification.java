package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

public record KeyboardSpecification(KeyboardLayout layout, Set<KeyboardCapability> capabilities,
                                    OptionalDouble pollingRateHertz) implements PeripheralSpecification {
    public KeyboardSpecification {
        Objects.requireNonNull(layout, "layout");
        capabilities = PeripheralSupport.enumSet(capabilities);
        Objects.requireNonNull(pollingRateHertz, "pollingRateHertz");
        if (pollingRateHertz.isPresent()) {
            PeripheralSupport.positive(pollingRateHertz.getAsDouble(), "pollingRateHertz");
        }
    }

    @Override
    public PeripheralCategory category() {
        return PeripheralCategory.KEYBOARD;
    }
}
