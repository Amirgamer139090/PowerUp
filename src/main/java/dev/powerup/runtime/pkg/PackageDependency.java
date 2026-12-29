package dev.powerup.runtime.pkg;

import java.util.Objects;

public record PackageDependency(PackageId id, VersionConstraint constraint) {
    public PackageDependency {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(constraint, "constraint");
    }

    public static PackageDependency of(String id, String constraint) {
        return new PackageDependency(PackageId.of(id), VersionConstraint.parse(constraint));
    }
}
