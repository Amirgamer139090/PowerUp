package dev.powerup.runtime.storage;

import java.util.Objects;

public record ProgramMetadata(StorageIdentifier id, int formatVersion, int languageVersion, int compilerVersion,
                              long encodedSize, long crc32, long generation) {
    public ProgramMetadata {
        id = Objects.requireNonNull(id, "id");
        if (encodedSize < 0 || crc32 < 0 || crc32 > 0xFFFFFFFFL || generation < 0) {
            throw new IllegalArgumentException("Invalid program metadata");
        }
    }
}
