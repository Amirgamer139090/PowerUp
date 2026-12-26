package dev.powerup.runtime.storage;

public record StorageQuota(long usedBytes, long quotaBytes, int recordCount, int maxRecords) {
    public StorageQuota {
        if (usedBytes < 0 || quotaBytes < 0 || usedBytes > quotaBytes || recordCount < 0 || recordCount > maxRecords) {
            throw new IllegalArgumentException("Invalid storage quota");
        }
    }
}
