package dev.powerup.runtime.pkg;

import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.VirtualEntry;
import dev.powerup.runtime.storage.VirtualPath;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class VfsPackageSource implements PackageSource {
    private final String id;
    private final ComputerFileSystem files;
    private final String directory;
    private final PackageLimits limits;

    public VfsPackageSource(String id, ComputerFileSystem files, String directory) {
        this(id, files, directory, PackageLimits.defaults());
    }

    public VfsPackageSource(String id, ComputerFileSystem files, String directory, PackageLimits limits) {
        this.id = validateId(id);
        this.files = Objects.requireNonNull(files, "files");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.directory = VirtualPath.parse(directory).value();
        if (!this.directory.equals("/data") && !this.directory.startsWith("/data/")
                && !this.directory.equals("/packages") && !this.directory.startsWith("/packages/")) {
            throw new IllegalArgumentException("Package sources must be confined to /data or /packages");
        }
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public List<PackageArchive> list() {
        if (!files.exists(directory)) {
            return List.of();
        }
        List<VirtualEntry> entries = files.list(directory);
        if (entries.size() > limits.maxPackages()) {
            throw new PackageException("PACKAGE_SOURCE_LIMIT", "Package source contains too many entries");
        }
        List<PackageArchive> archives = new ArrayList<>();
        for (VirtualEntry entry : entries) {
            if (entry.directory() || !entry.name().endsWith(".pkg")) {
                continue;
            }
            archives.add(PackageArchiveCodec.decode(files.read(entry.path().value()), limits));
        }
        archives.sort(Comparator.comparing((PackageArchive archive) -> archive.manifest().id())
                .thenComparing(archive -> archive.manifest().version()).thenComparing(PackageArchive::hash));
        return new LocalPackageSource(id, archives).list();
    }

    private static String validateId(String id) {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > 256) {
            throw new IllegalArgumentException("Invalid package source identity");
        }
        for (int index = 0; index < id.length(); index++) {
            if (Character.isISOControl(id.charAt(index))) {
                throw new IllegalArgumentException("Invalid package source identity");
            }
        }
        return id;
    }
}
