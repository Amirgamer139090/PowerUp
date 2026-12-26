package dev.powerup.runtime.device;

import java.util.Objects;

public record NetworkMessage(DeviceId source, DeviceId destination, String payload, long sequence) {
    public NetworkMessage {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(payload, "payload");
        if (sequence < 0) {
            throw new IllegalArgumentException("Message sequence must be non-negative");
        }
    }
}
