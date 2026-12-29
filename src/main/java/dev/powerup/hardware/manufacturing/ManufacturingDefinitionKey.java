package dev.powerup.hardware.manufacturing;

import java.util.Objects;

public record ManufacturingDefinitionKey(String definitionId, int revision) {
    public ManufacturingDefinitionKey {
        definitionId = ManufacturingSupport.identifier("definitionId", definitionId);
        if (revision < 1 || revision > 1_000_000) {
            throw new IllegalArgumentException("Manufacturing definition revision is invalid");
        }
    }

    public static ManufacturingDefinitionKey of(String definitionId, int revision) {
        return new ManufacturingDefinitionKey(definitionId, revision);
    }
}
