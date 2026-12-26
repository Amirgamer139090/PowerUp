package dev.powerup.runtime.computer.os;

import java.util.Objects;

public record OsPackage(OsManifest manifest, byte[] entrypointPbc) {
    public static final int MAX_ENTRYPOINT_BYTES = 131_072;

    public OsPackage {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(entrypointPbc, "entrypointPbc");
        if (entrypointPbc.length == 0 || entrypointPbc.length > MAX_ENTRYPOINT_BYTES) {
            throw new IllegalArgumentException("Invalid OS entry point size");
        }
        entrypointPbc = entrypointPbc.clone();
    }

    @Override
    public byte[] entrypointPbc() {
        return entrypointPbc.clone();
    }

    public byte[] content() {
        return OsPackageCodec.encode(this);
    }

    public String hash() {
        return OsPackageCodec.hash(content());
    }

    public static OsPackage decode(byte[] content) {
        return OsPackageCodec.decode(content);
    }
}
