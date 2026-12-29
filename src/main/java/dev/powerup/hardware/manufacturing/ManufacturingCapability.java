package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public record ManufacturingCapability(String id) {
    public ManufacturingCapability {
        id = ManufacturingSupport.identifier("capabilityId", id);
    }

    public static ManufacturingCapability of(String id) {
        return new ManufacturingCapability(id);
    }
}
