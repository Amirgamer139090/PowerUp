package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.Objects;

/** Integrity-checked kernel image: compiled PBC bytes with content identity. */
public record KernelImage(String id, String version, String contentHash, byte[] pbcBytes,
                          PbcModule module) {
    public static final int MAX_IMAGE_BYTES = 262_144;

    public KernelImage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(pbcBytes, "pbcBytes");
        Objects.requireNonNull(module, "module");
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
