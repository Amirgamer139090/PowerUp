package dev.powerup.hardware;

import dev.powerup.hardware.peripheral.PeripheralCategory;
import dev.powerup.hardware.peripheral.PeripheralSpecification;

public non-sealed abstract class PeripheralPerformanceBase implements HardwarePerformanceSpec {
    protected PeripheralPerformanceBase() {
    }

    public abstract PeripheralSpecification specification();

    public abstract PeripheralCategory category();

    @Override
    public final HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.PERIPHERAL_TYPED;
    }
}
