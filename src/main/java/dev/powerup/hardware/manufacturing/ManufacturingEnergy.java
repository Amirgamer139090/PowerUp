package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public record ManufacturingEnergy(long amount, ManufacturingEnergyUnit unit) {
    public ManufacturingEnergy {
        ManufacturingSupport.quantity("amount", amount, false);
        Objects.requireNonNull(unit, "unit");
    }

    public static ManufacturingEnergy of(long amount, ManufacturingEnergyUnit unit) {
        return new ManufacturingEnergy(amount, unit);
    }
}
