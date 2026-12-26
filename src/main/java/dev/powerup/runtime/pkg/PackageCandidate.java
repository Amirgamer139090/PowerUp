package dev.powerup.runtime.pkg;

import java.util.Objects;

public record PackageCandidate(PackageArchive archive, String source) {
    public PackageCandidate {
        Objects.requireNonNull(archive, "archive");
        Objects.requireNonNull(source, "source");
        if (source.isBlank() || source.length() > 256) {
            throw new IllegalArgumentException("Invalid package source identity");
        }
    }
}
