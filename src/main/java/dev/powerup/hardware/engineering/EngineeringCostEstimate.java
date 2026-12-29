package dev.powerup.hardware.engineering;

import dev.powerup.hardware.manufacturing.ManufacturingEnergy;
import dev.powerup.hardware.manufacturing.ManufacturingResourceRequest;
import java.util.Objects;
import java.util.Optional;

public record EngineeringCostEstimate(EngineeringDesignKey designKey, String profileId,
                                      ManufacturingResourceRequest resources) {
    public EngineeringCostEstimate {
        Objects.requireNonNull(designKey, "designKey");
        profileId = EngineeringSupport.text("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH, false);
        EngineeringSupport.utf8Bound("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH);
        Objects.requireNonNull(resources, "resources");
    }

    public Optional<ManufacturingEnergy> energy() {
        return resources.energy();
    }

    public int materialCount() {
        return resources.materials().size();
    }
}
