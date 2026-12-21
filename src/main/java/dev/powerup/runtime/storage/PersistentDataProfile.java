package dev.powerup.runtime.storage;

public record PersistentDataProfile(long maxBytes, long maxObjects, long maxCollectionItems, long maxStringBytes,
                                    long maxMemoryBytes, long maxCollectionElements, long maxGraphWork) {
    public PersistentDataProfile {
        if (maxBytes <= 0 || maxBytes > 16_777_216 || maxObjects <= 0 || maxObjects > 1_000_000
                || maxCollectionItems <= 0 || maxCollectionItems > 1_000_000 || maxStringBytes <= 0
                || maxStringBytes > 16_777_216 || maxMemoryBytes < 0 || maxCollectionElements < 0
                || maxGraphWork <= 0 || maxGraphWork > 100_000_000) {
            throw new IllegalArgumentException("Invalid persistent-data limits");
        }
    }

    public static PersistentDataProfile defaults() {
        return new PersistentDataProfile(1_048_576, 4_096, 1_024, 16_384, 1_048_576, 1_024, 1_000_000);
    }
}
