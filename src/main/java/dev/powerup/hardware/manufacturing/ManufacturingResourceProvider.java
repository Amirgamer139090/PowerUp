package dev.powerup.hardware.manufacturing;

import java.util.UUID;

@FunctionalInterface
public interface ManufacturingResourceProvider {
    ManufacturingResourceTransaction resources(UUID ownerId, String stationId);
}
