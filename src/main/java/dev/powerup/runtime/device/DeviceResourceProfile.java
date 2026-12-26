package dev.powerup.runtime.device;

public record DeviceResourceProfile(long maxPayloadBytes, long maxMessages, long maxStorageBytes) {
    public DeviceResourceProfile {
        if (maxPayloadBytes < 0 || maxMessages < 0 || maxStorageBytes < 0) {
            throw new IllegalArgumentException("Device resource limits must be non-negative");
        }
    }

    public static DeviceResourceProfile defaults() {
        return new DeviceResourceProfile(1_048_576, 1_024, 16_777_216);
    }
}
