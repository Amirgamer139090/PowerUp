package dev.powerup.hardware.firmware;

import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.Objects;

public record FirmwareImage(FirmwareImageMetadata metadata, byte[] content) {
    public FirmwareImage {
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(content, "content");
        if (content.length == 0 || content.length != metadata.contentSize()
                || metadata.integrityStatus() != FirmwareIntegrityStatus.VERIFIED
                || !FirmwareCodecIO.sha256(content).equals(metadata.contentHash())) {
            throw new IllegalArgumentException("Firmware image content does not match its verified metadata");
        }
        content = content.clone();
    }

    public static FirmwareImage create(FirmwareImageId id, FirmwareFamily family, SemanticVersion version,
                                       int formatVersion, FirmwareImageRole role,
                                       FirmwareCompatibilityRequirements compatibility, byte[] content) {
        Objects.requireNonNull(content, "content");
        FirmwareImageMetadata metadata = new FirmwareImageMetadata(id, family, version, formatVersion, role,
                compatibility, FirmwareCodecIO.sha256(content), content.length, FirmwareIntegrityStatus.VERIFIED);
        return new FirmwareImage(metadata, content);
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
