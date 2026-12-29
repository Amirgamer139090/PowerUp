package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.HardwareModelProvenance;
import java.util.Objects;

public final class EngineeringModelConverter {
    public static final String MODEL_PREFIX = "CUSTOM-";

    private EngineeringModelConverter() {
    }

    public static HardwareModel toModel(EngineeringDesign design) {
        Objects.requireNonNull(design, "design");
        String modelId = MODEL_PREFIX + design.key().designId();
        HardwareModelKey key = new HardwareModelKey(modelId, design.key().revision());
        String definitionSource = "engineering:" + design.key().designId() + ":" + design.key().revision();
        return new HardwareModel(key, design.category(), design.subtype(), design.displayName(), design.manufacturer(),
                design.physical(), design.electrical(), design.interfaces(), design.performance(),
                design.compatibilityRequirements(), design.requiredTechnologies(),
                new HardwareModelProvenance(definitionSource, design.manufacturer(), "docs/custom-engineering.md"),
                HardwareModelOrigin.CUSTOM, false);
    }
}
