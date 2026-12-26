package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareModelKey;
import java.util.Objects;

public record ManufacturingDefinition(ManufacturingDefinitionKey key, HardwareModelKey targetModel,
                                       ManufacturingResourceRequest resources,
                                       ManufacturingCapability requiredCapability, int technologyLevel,
                                       long durationTicks, ManufacturingOutputMetadataPolicy outputMetadataPolicy,
                                       ManufacturingDefinitionOrigin origin,
                                       ManufacturingDefinitionValidationState validationState) {
    public ManufacturingDefinition {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(targetModel, "targetModel");
        Objects.requireNonNull(resources, "resources");
        Objects.requireNonNull(requiredCapability, "requiredCapability");
        if (technologyLevel < 0 || technologyLevel > ManufacturingLimits.MAX_TECHNOLOGY_LEVEL
                || durationTicks < 1 || durationTicks > ManufacturingLimits.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Invalid manufacturing technology or duration");
        }
        Objects.requireNonNull(outputMetadataPolicy, "outputMetadataPolicy");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(validationState, "validationState");
    }

    public String definitionId() {
        return key.definitionId();
    }

    public int revision() {
        return key.revision();
    }
}
