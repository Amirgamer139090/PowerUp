package dev.powerup.runtime.pkg;

import java.util.Objects;

public record PackageModule(String moduleName, PackageId packageId, SemanticVersion version, String archiveHash,
                            byte[] content, boolean bytecode) {
    public PackageModule {
        Objects.requireNonNull(moduleName, "moduleName");
        Objects.requireNonNull(packageId, "packageId");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(archiveHash, "archiveHash");
        Objects.requireNonNull(content, "content");
        content = content.clone();
    }

    @Override
    public byte[] content() {
        return content.clone();
    }
}
