package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public record PrinterSpecification(Set<PrintMode> modes, OptionalInt horizontalDpi, OptionalInt verticalDpi,
                                   Optional<Boolean> color) implements PeripheralSpecification {
    public PrinterSpecification {
        modes = PeripheralSupport.enumSet(modes);
        if (modes.size() > 16) {
            throw new IllegalArgumentException("Too many print modes");
        }
        Objects.requireNonNull(horizontalDpi, "horizontalDpi");
        Objects.requireNonNull(verticalDpi, "verticalDpi");
        Objects.requireNonNull(color, "color");
        if (horizontalDpi.isPresent() && (horizontalDpi.getAsInt() < 1 || horizontalDpi.getAsInt() > 100_000)
                || verticalDpi.isPresent() && (verticalDpi.getAsInt() < 1 || verticalDpi.getAsInt() > 100_000)) {
            throw new IllegalArgumentException("Invalid printer resolution");
        }
    }

    @Override
    public PeripheralCategory category() {
        return PeripheralCategory.PRINTER;
    }
}
