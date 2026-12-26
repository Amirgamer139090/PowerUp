package dev.powerup.hardware.firmware;

import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.Objects;
import java.util.regex.Pattern;

public record FirmwareImageMetadata(FirmwareImageId id, FirmwareFamily family, SemanticVersion version,
                                    int formatVersion, FirmwareImageRole role,
                                    FirmwareCompatibilityRequirements compatibility, String contentHash,
                                    long contentSize, FirmwareIntegrityStatus integrityStatus) {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    public FirmwareImageMetadata {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(compatibility, "compatibility");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(integrityStatus, "integrityStatus");
        if (formatVersion < 1 || formatVersion > 1_000_000 || !HASH.matcher(contentHash).matches()
                || contentSize < 0) {
            throw new IllegalArgumentException("Invalid firmware image metadata");
        }
    }
}
