package dev.powerup.runtime.pkg;

import java.util.List;

public interface PackageSource {
    String id();

    List<PackageArchive> list();

    default List<PackageCandidate> candidates() {
        return list().stream().map(archive -> new PackageCandidate(archive, id())).toList();
    }
}
