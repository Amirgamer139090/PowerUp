package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.PeripheralPerformanceBase;
import java.util.Objects;

public final class PeripheralPerformance extends PeripheralPerformanceBase {
    private final PeripheralSpecification specification;

    public PeripheralPerformance(PeripheralSpecification specification) {
        this.specification = Objects.requireNonNull(specification, "specification");
    }

    @Override
    public PeripheralSpecification specification() {
        return specification;
    }

    @Override
    public PeripheralCategory category() {
        return specification.category();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PeripheralPerformance that && specification.equals(that.specification);
    }

    @Override
    public int hashCode() {
        return specification.hashCode();
    }

    @Override
    public String toString() {
        return "PeripheralPerformance[specification=" + specification + "]";
    }
}
