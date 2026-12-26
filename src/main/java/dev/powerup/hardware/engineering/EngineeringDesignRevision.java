package dev.powerup.hardware.engineering;

import java.util.Objects;

public record EngineeringDesignRevision(EngineeringDesign design, String profileId) {
    public EngineeringDesignRevision {
        Objects.requireNonNull(design, "design");
        profileId = EngineeringSupport.text("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH, false);
        EngineeringSupport.utf8Bound("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH);
    }

    public EngineeringDesignKey key() {
        return design.key();
    }

    public String designId() {
        return design.key().designId();
    }

    public int revision() {
        return design.key().revision();
    }
}
