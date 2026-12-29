package dev.powerup.runtime.storage;

import java.util.Objects;

public record VirtualEntry(VirtualPath path, boolean directory, long size, long generation) {
    public VirtualEntry {
        Objects.requireNonNull(path, "path");
        if (size < 0 || generation < 0) {
            throw new IllegalArgumentException("Invalid virtual entry metadata");
        }
    }

    public String name() {
        return path.name();
    }
}
