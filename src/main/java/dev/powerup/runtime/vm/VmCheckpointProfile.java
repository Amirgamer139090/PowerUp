package dev.powerup.runtime.vm;

public record VmCheckpointProfile(long maxBytes, long maxObjects, long maxGraphWork) {
    public VmCheckpointProfile {
        if (maxBytes <= 0 || maxObjects <= 0 || maxGraphWork <= 0 || maxObjects > Integer.MAX_VALUE - 1L) {
            throw new IllegalArgumentException("Invalid checkpoint limits");
        }
    }

    public static VmCheckpointProfile defaults() {
        return new VmCheckpointProfile(1_048_576, 100_000, 1_000_000);
    }
}
