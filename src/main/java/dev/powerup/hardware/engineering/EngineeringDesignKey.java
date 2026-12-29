package dev.powerup.hardware.engineering;

import java.util.Objects;
import java.util.regex.Pattern;

public record EngineeringDesignKey(String designId, int revision) {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,119}");

    public EngineeringDesignKey {
        Objects.requireNonNull(designId, "designId");
        if (!IDENTIFIER.matcher(designId).matches() || revision < 1 || revision > EngineeringLimits.MAX_REVISIONS_PER_DESIGN) {
            throw new IllegalArgumentException("Invalid engineering design identifier or revision");
        }
    }

    public static EngineeringDesignKey of(String designId, int revision) {
        return new EngineeringDesignKey(designId, revision);
    }
}
