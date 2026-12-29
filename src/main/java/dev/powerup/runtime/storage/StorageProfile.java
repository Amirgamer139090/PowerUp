package dev.powerup.runtime.storage;

public record StorageProfile(long maxRecordBytes, long maxCheckpointBytes, long maxMetadataBytes,
                             long maxReadBytes, long maxWriteBytes, long quotaBytes,
                             int maxListRecords, int maxRecords) {
    public StorageProfile {
        if (maxRecordBytes <= 0 || maxCheckpointBytes <= 0 || maxMetadataBytes <= 0 || maxReadBytes <= 0
                || maxWriteBytes <= 0 || quotaBytes < 0 || maxListRecords <= 0 || maxRecords <= 0) {
            throw new IllegalArgumentException("Invalid storage limits");
        }
    }

    public static StorageProfile defaults() {
        return new StorageProfile(1_048_576, 1_048_576, 4_096, 1_048_576, 1_048_576,
                16_777_216, 256, 4_096);
    }
}
