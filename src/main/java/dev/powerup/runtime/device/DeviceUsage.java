package dev.powerup.runtime.device;

public record DeviceUsage(long operationCount, long work, long payloadBytes, long messages, long storageBytes) {
    public DeviceUsage {
        if (operationCount < 0 || work < 0 || payloadBytes < 0 || messages < 0 || storageBytes < 0) {
            throw new IllegalArgumentException("Device usage must be non-negative");
        }
    }

    public static DeviceUsage zero() {
        return new DeviceUsage(0, 0, 0, 0, 0);
    }
}
