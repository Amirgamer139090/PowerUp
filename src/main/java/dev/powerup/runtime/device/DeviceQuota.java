package dev.powerup.runtime.device;

public record DeviceQuota(long maxOperations, long maxWork, long maxPayloadBytes, long maxMessages,
                          long maxStorageBytes) {
    public DeviceQuota {
        if (maxOperations < 0 || maxWork < 0 || maxPayloadBytes < 0 || maxMessages < 0 || maxStorageBytes < 0) {
            throw new IllegalArgumentException("Device quotas must be non-negative");
        }
    }

    public static DeviceQuota defaults() {
        return new DeviceQuota(1_024, 100_000, 1_048_576, 1_024, 16_777_216);
    }
}
