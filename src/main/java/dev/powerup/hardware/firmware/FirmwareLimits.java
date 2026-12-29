package dev.powerup.hardware.firmware;

import dev.powerup.runtime.storage.StorageProfile;

public final class FirmwareLimits {
    public static final int FORMAT_VERSION = 1;
    public static final int STORAGE_RECORD_OVERHEAD = 32;
    public static final int IMAGE_METADATA_ALLOWANCE = 32 * 1024;
    public static final int MAX_DIAGNOSTICS = 64;

    private final long totalCapacityBytes;
    private final long primaryImageBytes;
    private final long customImageBytes;
    private final long recoveryImageBytes;
    private final long metadataBytes;
    private final int maxCustomImages;
    private final int maxPrimaryImages;
    private final int maxImages;
    private final int maxRecords;

    public FirmwareLimits(long totalCapacityBytes, long primaryImageBytes, long customImageBytes,
                          long recoveryImageBytes, long metadataBytes, int maxCustomImages) {
        this(totalCapacityBytes, primaryImageBytes, customImageBytes, recoveryImageBytes, metadataBytes,
                maxCustomImages, 2, 8, 64);
    }

    public FirmwareLimits(long totalCapacityBytes, long primaryImageBytes, long customImageBytes,
                          long recoveryImageBytes, long metadataBytes, int maxCustomImages,
                          int maxPrimaryImages, int maxImages, int maxRecords) {
        if (totalCapacityBytes <= 0 || primaryImageBytes <= 0 || customImageBytes <= 0
                || recoveryImageBytes <= 0 || metadataBytes <= 0 || maxCustomImages < 0
                || maxPrimaryImages < 1 || maxImages < 1 || maxRecords < 1
                || primaryImageBytes > totalCapacityBytes || customImageBytes > totalCapacityBytes
                || recoveryImageBytes > totalCapacityBytes || metadataBytes > totalCapacityBytes
                || maxImages > maxRecords) {
            throw new IllegalArgumentException("Invalid firmware storage limits");
        }
        this.totalCapacityBytes = totalCapacityBytes;
        this.primaryImageBytes = primaryImageBytes;
        this.customImageBytes = customImageBytes;
        this.recoveryImageBytes = recoveryImageBytes;
        this.metadataBytes = metadataBytes;
        this.maxCustomImages = maxCustomImages;
        this.maxPrimaryImages = maxPrimaryImages;
        this.maxImages = maxImages;
        this.maxRecords = maxRecords;
    }

    public static FirmwareLimits defaults() {
        return new FirmwareLimits(8 * 1024 * 1024, 1_048_576, 1_048_576, 1_048_576,
                65_536, 4);
    }

    public long totalCapacityBytes() {
        return totalCapacityBytes;
    }

    public long primaryImageBytes() {
        return primaryImageBytes;
    }

    public long customImageBytes() {
        return customImageBytes;
    }

    public long recoveryImageBytes() {
        return recoveryImageBytes;
    }

    public long metadataBytes() {
        return metadataBytes;
    }

    public int maxCustomImages() {
        return maxCustomImages;
    }

    public int maxPrimaryImages() {
        return maxPrimaryImages;
    }

    public int maxImages() {
        return maxImages;
    }

    public int maxRecords() {
        return maxRecords;
    }

    public long maxImageBytes(FirmwareImageRole role) {
        return switch (role) {
            case PRIMARY -> primaryImageBytes;
            case CUSTOM -> customImageBytes;
            case RECOVERY -> recoveryImageBytes;
        };
    }

    public long maxImageRecordBytes(FirmwareImageRole role) {
        return maxImageBytes(role) + IMAGE_METADATA_ALLOWANCE;
    }

    public long maxImageRecordBytes() {
        return Math.max(maxImageRecordBytes(FirmwareImageRole.PRIMARY),
                Math.max(maxImageRecordBytes(FirmwareImageRole.CUSTOM),
                        maxImageRecordBytes(FirmwareImageRole.RECOVERY)));
    }

    public StorageProfile storageProfile() {
        long maxRecord = Math.max(metadataBytes, maxImageRecordBytes());
        long quota = totalCapacityBytes + (long) maxRecords * 2_048L + 4_096L;
        return new StorageProfile(maxRecord, maxRecord, metadataBytes, maxRecord,
                maxRecord + STORAGE_RECORD_OVERHEAD, quota, 256, maxRecords);
    }
}
