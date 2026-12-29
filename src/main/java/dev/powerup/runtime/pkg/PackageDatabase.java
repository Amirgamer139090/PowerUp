package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class PackageDatabase {
    private final PackageLockfile lockfile;
    private final List<PackageArchive> archives;

    public PackageDatabase(PackageLockfile lockfile, List<PackageArchive> archives) {
        Objects.requireNonNull(lockfile, "lockfile");
        Objects.requireNonNull(archives, "archives");
        List<PackageArchive> sorted = new ArrayList<>(archives);
        sorted.sort(Comparator.comparing(archive -> archive.manifest().id()));
        if (sorted.size() != lockfile.packages().size()) {
            throw new PackageException("PACKAGE_DATABASE_INVALID", "Package database and lockfile counts differ");
        }
        java.util.Map<String, PackageId> exportOwners = new java.util.HashMap<>();
        for (int index = 0; index < sorted.size(); index++) {
            PackageArchive archive = sorted.get(index);
            PackageLockfile.Entry entry = lockfile.packages().get(index);
            PackageManifest manifest = archive.manifest();
            for (String exported : manifest.exports()) {
                PackageId owner = exportOwners.putIfAbsent(exported, manifest.id());
                if (owner != null && !owner.equals(manifest.id())) {
                    throw new PackageException("PACKAGE_MODULE_COLLISION", "Multiple packages export " + exported);
                }
            }
            if (!manifest.id().equals(entry.id()) || !manifest.version().equals(entry.version())
                    || !archive.hash().equals(entry.archiveHash()) || manifest.formatVersion() != entry.packageFormatVersion()
                    || !manifest.runtime().equals(entry.runtime()) || !manifest.exports().equals(entry.exports())
                    || !dependencies(entry, manifest)) {
                throw new PackageException("PACKAGE_DATABASE_INVALID", "Package database content does not match its lockfile");
            }
        }
        lockfile.validateGraph();
        this.archives = List.copyOf(sorted);
        this.lockfile = lockfile;
    }

    private static boolean dependencies(PackageLockfile.Entry entry, PackageManifest manifest) {
        if (entry.dependencies().size() != manifest.dependencies().size()) {
            return false;
        }
        for (int index = 0; index < entry.dependencies().size(); index++) {
            PackageLockfile.Dependency locked = entry.dependencies().get(index);
            PackageDependency declared = manifest.dependencies().get(index);
            if (!locked.id().equals(declared.id()) || !declared.constraint().matches(locked.version())) {
                return false;
            }
        }
        return true;
    }

    public PackageLockfile lockfile() {
        return lockfile;
    }

    public List<PackageArchive> archives() {
        return archives;
    }

    public PackageArchive archive(PackageId id) {
        for (PackageArchive archive : archives) {
            if (archive.manifest().id().equals(id)) {
                return archive;
            }
        }
        return null;
    }

    public byte[] content() {
        return PackageDatabaseCodec.encode(this);
    }
}
