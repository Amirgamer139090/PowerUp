package dev.powerup.runtime.storage;

import java.util.Objects;

public record StorageMetadata(StorageIdentifier id, long payloadSize, long recordSize, long crc32, long generation) {
    public StorageMetadata {
        id = Objects.requireNonNull(id, "id");
        if (payloadSize < 0 || recordSize < payloadSize || crc32 < 0 || crc32 > 0xFFFFFFFFL || generation < 0) {
            throw new IllegalArgumentException("Invalid storage metadata");
        }
    }
}
