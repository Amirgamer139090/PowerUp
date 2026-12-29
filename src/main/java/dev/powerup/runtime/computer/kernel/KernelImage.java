package dev.powerup.runtime.computer.kernel;

import java.util.Objects;

/**
 * Integrity-checked kernel image: one authoritative PBC artifact with content
 * identity. The image deliberately carries no independently supplied
 * {@code PbcModule}: the module executed by the canonical scheduler is always
 * produced by decoding and verifying these exact PBC bytes at the startup
 * boundary ({@link KernelCoordinator#start}), so the host can never verify one
 * artifact while executing another. The byte array is defensively copied on
 * construction and on every accessor call.
 */
public record KernelImage(String id, String version, String contentHash, byte[] pbcBytes) {
    public static final int MAX_IMAGE_BYTES = 262_144;

    public KernelImage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(pbcBytes, "pbcBytes");
        if (pbcBytes.length == 0 || pbcBytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("Kernel image size out of bounds");
        }
        pbcBytes = pbcBytes.clone();
    }

    @Override
    public byte[] pbcBytes() {
        return pbcBytes.clone();
    }
}
