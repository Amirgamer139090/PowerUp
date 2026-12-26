package dev.powerup.runtime.computer;

import java.util.Objects;

public record SourceFileInfo(String path, String programId, long size, long revision, long compiledRevision) {
    public SourceFileInfo {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(programId, "programId");
        if (size < 0 || revision < 0 || compiledRevision < -1) {
            throw new IllegalArgumentException("Invalid source file metadata");
        }
    }
}
