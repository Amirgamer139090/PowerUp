package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record WebcamSpecification(Optional<DisplayMode> nativeMode, Set<Integer> frameRatesHertz,
                                  Set<WebcamFormat> formats, Optional<Boolean> audioCapability)
        implements PeripheralSpecification {
    public WebcamSpecification {
        Objects.requireNonNull(nativeMode, "nativeMode");
        frameRatesHertz = PeripheralSupport.set(frameRatesHertz, 64);
        for (int frameRate : frameRatesHertz) {
            if (frameRate < 1 || frameRate > 1_000) {
                throw new IllegalArgumentException("Invalid webcam frame rate");
            }
        }
        formats = PeripheralSupport.enumSet(formats);
        if (formats.size() > 16) {
            throw new IllegalArgumentException("Too many webcam formats");
        }
        Objects.requireNonNull(audioCapability, "audioCapability");
    }

    @Override
    public PeripheralCategory category() {
        return PeripheralCategory.WEBCAM;
    }
}
