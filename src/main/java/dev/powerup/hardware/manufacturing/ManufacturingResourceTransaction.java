package dev.powerup.hardware.manufacturing;

import java.util.Set;

public interface ManufacturingResourceTransaction {
    ManufacturingResourceReservation reserve(ManufacturingResourceRequest request);

    long balance(String resourceId);

    long balance(ManufacturingEnergyUnit unit);

    Set<ManufacturingEnergyUnit> supportedEnergyUnits();

    void refund(ManufacturingResourceRequest request);
}
