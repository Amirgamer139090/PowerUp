package dev.powerup.runtime.storage;

public final class StorageErrorCodes {
    public static final String INVALID_ID = "STORAGE_INVALID_ID";
    public static final String NOT_FOUND = "STORAGE_NOT_FOUND";
    public static final String ALREADY_EXISTS = "STORAGE_ALREADY_EXISTS";
    public static final String QUOTA_EXCEEDED = "STORAGE_QUOTA_EXCEEDED";
    public static final String CORRUPT_RECORD = "STORAGE_CORRUPT_RECORD";
    public static final String INTERRUPTED_WRITE = "STORAGE_INTERRUPTED_WRITE";
    public static final String LIMIT_EXCEEDED = "STORAGE_LIMIT_EXCEEDED";
    public static final String VALUE_UNSUPPORTED = "STORAGE_VALUE_UNSUPPORTED";
    public static final String DATA_INVALID = "STORAGE_DATA_INVALID";
    public static final String UTF8_INVALID = "STORAGE_UTF8_INVALID";
    public static final String CRC_MISMATCH = "STORAGE_CRC_MISMATCH";
    public static final String VALUE_ERROR = "STORAGE_VALUE_ERROR";
    public static final String MEMORY_LIMIT = "STORAGE_MEMORY_LIMIT";
    public static final String CONFLICT = "STORAGE_CONFLICT";
    public static final String IO_ERROR = "STORAGE_IO_ERROR";

    private StorageErrorCodes() {
    }
}
