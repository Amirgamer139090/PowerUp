package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public record ManufacturingMaterial(String resourceId, long quantity) {
    public ManufacturingMaterial {
        resourceId = ManufacturingSupport.resourceId(resourceId);
        ManufacturingSupport.quantity("quantity", quantity, true);
    }

    public static ManufacturingMaterial of(String resourceId, long quantity) {
        return new ManufacturingMaterial(resourceId, quantity);
    }
}
