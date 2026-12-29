package dev.powerup.hardware;

import java.util.Objects;
import java.util.regex.Pattern;

public record HardwareModelKey(String modelId, int revision) {
    private static final Pattern MODEL_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}");

    public HardwareModelKey {
        Objects.requireNonNull(modelId, "modelId");
        if (!MODEL_ID.matcher(modelId).matches() || revision < 1 || revision > 1_000_000) {
            throw new IllegalArgumentException("Invalid hardware model identifier or revision");
        }
    }

    public static HardwareModelKey of(String modelId, int revision) {
        return new HardwareModelKey(modelId, revision);
    }
}
