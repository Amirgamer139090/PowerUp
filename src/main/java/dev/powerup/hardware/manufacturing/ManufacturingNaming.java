package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModel;
import java.text.Normalizer;
import java.util.Objects;

public final class ManufacturingNaming {
    private ManufacturingNaming() {
    }

    public static String normalize(String value) {
        Objects.requireNonNull(value, "name");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw new IllegalArgumentException("Custom name contains malformed Unicode");
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                throw new IllegalArgumentException("Custom name contains malformed Unicode");
            }
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFC);
        return HardwareComponentInstance.requireCustomName(normalized);
    }

    public static String validate(String value) {
        return normalize(value);
    }

    public static String defaultName(HardwareModel model) {
        Objects.requireNonNull(model, "model");
        return normalize(model.modelName());
    }
}
