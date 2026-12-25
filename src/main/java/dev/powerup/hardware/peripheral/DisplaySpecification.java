package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareInterfaceSpec;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record DisplaySpecification(Optional<DisplayMode> nativeMode, Set<DisplayMode> supportedModes,
                                   DisplayTechnology technology, Set<HardwareInterfaceSpec.Protocol> inputProtocols,
                                   Optional<Boolean> audioOutput) implements PeripheralSpecification {
    public DisplaySpecification {
        Objects.requireNonNull(nativeMode, "nativeMode");
        supportedModes = PeripheralSupport.set(supportedModes, 64);
        Objects.requireNonNull(technology, "technology");
        inputProtocols = PeripheralSupport.enumSet(inputProtocols);
        Objects.requireNonNull(audioOutput, "audioOutput");
        if (inputProtocols.size() > 16 || nativeMode.isPresent() && !supportedModes.isEmpty()
                && !supportedModes.contains(nativeMode.orElseThrow())) {
            throw new IllegalArgumentException("Display mode metadata is inconsistent");
        }
    }

    @Override
    public PeripheralCategory category() {
        return PeripheralCategory.DISPLAY;
    }
}
