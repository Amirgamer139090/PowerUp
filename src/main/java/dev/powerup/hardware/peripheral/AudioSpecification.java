package dev.powerup.hardware.peripheral;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record AudioSpecification(PeripheralCategory category, AudioDirection direction, int channels,
                                 Set<Integer> sampleRatesHertz, Set<AudioFormat> formats,
                                 Optional<Boolean> microphoneCapable) implements PeripheralSpecification {
    public AudioSpecification {
        Objects.requireNonNull(category, "category");
        if (category != PeripheralCategory.HEADSET && category != PeripheralCategory.HEADPHONES
                && category != PeripheralCategory.MICROPHONE && category != PeripheralCategory.SPEAKERS) {
            throw new IllegalArgumentException("Audio specification requires an audio peripheral category");
        }
        Objects.requireNonNull(direction, "direction");
        if (channels < 1 || channels > 1_024) {
            throw new IllegalArgumentException("Invalid audio channel count");
        }
        sampleRatesHertz = PeripheralSupport.set(sampleRatesHertz, 32);
        for (int sampleRate : sampleRatesHertz) {
            if (sampleRate < 1 || sampleRate > 10_000_000) {
                throw new IllegalArgumentException("Invalid audio sample rate");
            }
        }
        formats = PeripheralSupport.enumSet(formats);
        if (formats.size() > 16) {
            throw new IllegalArgumentException("Too many audio formats");
        }
        Objects.requireNonNull(microphoneCapable, "microphoneCapable");
    }
}
