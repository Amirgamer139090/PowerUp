package dev.powerup.runtime.pkg;

import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class PackageManager {
    public static final String ROOT = "/system/packages";
    public static final String DATABASE_PATH = ROOT + "/database.bin";

    private final ComputerFileSystem files;
    private final PackageLimits limits;
    private final RuntimeCompatibility runtime;
    private final List<PackageSource> sources;
    private final PackageResolver resolver;

    public PackageManager(ComputerFileSystem files) {
        this(files, PackageLimits.defaults());
    }

    public PackageManager(ComputerFileSystem files, PackageLimits limits) {
        this(files, limits, RuntimeCompatibility.current(), List.of());
    }

    public PackageManager(ComputerFileSystem files, PackageLimits limits, RuntimeCompatibility runtime,
                          List<PackageSource> sources) {
        this.files = Objects.requireNonNull(files, "files");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        Objects.requireNonNull(sources, "sources");
        this.sources = List.copyOf(sources);
        java.util.Set<String> sourceIds = new java.util.HashSet<>();
        for (PackageSource source : this.sources) {
            Objects.requireNonNull(source, "source");
            if (!sourceIds.add(source.id())) {
                throw new IllegalArgumentException("Duplicate package source identity");
            }
        }
        this.resolver = new PackageResolver(limits);
    }

    public synchronized PackageDatabase database() {
        try {
            if (!files.exists(DATABASE_PATH)) {
                return emptyDatabase();
            }
            return PackageDatabaseCodec.decode(files.read(DATABASE_PATH), limits);
        } catch (StorageException error) {
            if (error.code().equals("NOT_FOUND")) {
                return emptyDatabase();
            }
            throw error;
        }
    }

    public synchronized List<PackageArchive> list() {
        return database().archives();
    }

    public synchronized PackageArchive inspect(PackageId id) {
        return database().archive(Objects.requireNonNull(id, "id"));
    }

    public synchronized PackageArchive inspect(String id) {
        return inspect(PackageId.of(id));
    }

    public synchronized PackageLockfile lockfile() {
        return database().lockfile();
    }

    public synchronized byte[] lockfileBytes() {
        return PackageLockfileCodec.encode(lockfile(), limits);
    }

    public synchronized boolean verify() {
        try {
            database();
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    public synchronized boolean verify(PackageId id) {
        try {
            return inspect(id) != null && verify();
        } catch (RuntimeException error) {
            return false;
        }
    }

    public synchronized boolean verify(String id) {
        return verify(PackageId.of(id));
    }

    public synchronized PackageArchive verifyOrThrow(PackageId id) {
        PackageArchive archive = inspect(id);
        if (archive == null) {
            throw new PackageException("PACKAGE_NOT_INSTALLED", "Package is not installed: " + id.value());
        }
        database();
        return archive;
    }

    public synchronized PackageArchive install(PackageArchive archive) {
        Objects.requireNonNull(archive, "archive");
        return installInternal(archive.manifest().id(), VersionConstraint.exact(archive.manifest().version()), archive,
                "local");
    }

    public synchronized PackageArchive install(String id, String constraint) {
        return installInternal(PackageId.of(id), VersionConstraint.parse(constraint), null, null);
    }

    public synchronized PackageArchive install(PackageId id, VersionConstraint constraint) {
        return installInternal(id, constraint, null, null);
    }

    public synchronized PackageArchive update(String id, String constraint) {
        return install(id, constraint);
    }

    private PackageArchive installInternal(PackageId id, VersionConstraint constraint, PackageArchive direct,
                                           String directSource) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(constraint, "constraint");
        PackageDatabase current = database();
        List<PackageCandidate> candidates = candidates(current, direct, directSource);
        List<PackageCandidate> resolved = resolver.resolve(id, constraint, candidates);
        Map<PackageId, PackageCandidate> selected = candidatesById(current);
        for (PackageCandidate candidate : resolved) {
            selected.put(candidate.archive().manifest().id(), candidate);
        }
        PackageDatabase updated = createDatabase(selected.values(), current.lockfile().source());
        publish(updated);
        return updated.archive(id);
    }

    public synchronized PackageLockfile installLocked(PackageLockfile lockfile) {
        Objects.requireNonNull(lockfile, "lockfile");
        lockfile.validateGraph();
        if (!lockfile.runtime().isCompatibleWith(runtime)) {
            throw new PackageException("PACKAGE_RUNTIME_INCOMPATIBLE", "Lockfile targets an incompatible runtime");
        }
        PackageLockfileCodec.encode(lockfile, limits);
        PackageDatabase current = database();
        List<PackageCandidate> available = candidates(current, null, null);
        List<PackageArchive> archives = new ArrayList<>();
        for (PackageLockfile.Entry entry : lockfile.packages()) {
            PackageCandidate match = null;
            for (PackageCandidate candidate : available) {
                PackageManifest manifest = candidate.archive().manifest();
                if (!manifest.id().equals(entry.id()) || !manifest.version().equals(entry.version())
                        || !candidate.archive().hash().equals(entry.archiveHash())) {
                    continue;
                }
                if (match == null
                        || candidate.source().equals(entry.source()) && !match.source().equals(entry.source())
                        || !match.source().equals(entry.source()) && candidate.source().compareTo(match.source()) < 0) {
                    match = candidate;
                }
            }
            if (match == null) {
                throw new PackageException("PACKAGE_LOCK_CONTENT_MISSING",
                        "Locked archive is unavailable: " + entry.id().value() + " " + entry.version());
            }
            requireCompatible(match.archive());
            PackageArchiveCodec.encode(match.archive(), limits);
            archives.add(match.archive());
        }
        PackageDatabase updated = new PackageDatabase(lockfile, archives);
        publish(updated);
        return updated.lockfile();
    }

    public synchronized void remove(String id) {
        remove(PackageId.of(id));
    }

    public synchronized void remove(PackageId id) {
        PackageDatabase current = database();
        if (current.archive(id) == null) {
            throw new PackageException("PACKAGE_NOT_INSTALLED", "Package is not installed: " + id.value());
        }
        for (PackageArchive archive : current.archives()) {
            if (archive.manifest().id().equals(id)) {
                continue;
            }
            for (PackageDependency dependency : archive.manifest().dependencies()) {
                if (dependency.id().equals(id)) {
                    throw new PackageException("PACKAGE_DEPENDENTS_EXIST",
                            "Cannot remove " + id.value() + " while " + archive.manifest().id().value()
                                    + " depends on it");
                }
            }
        }
        Map<PackageId, PackageCandidate> selected = candidatesById(current);
        selected.remove(id);
        publish(createDatabase(selected.values(), current.lockfile().source()));
    }

    public synchronized void recover() {
        files.recover();
        database();
    }

    public synchronized PackageModule module(String moduleName) {
        String validated = PackageId.module(moduleName).value();
        if (PackageId.isProtectedModule(validated)) {
            throw new PackageException("PACKAGE_PROTECTED_MODULE", "Standard-library module names are protected");
        }
        PackageArchive match = null;
        for (PackageArchive archive : database().archives()) {
            if (!archive.manifest().exports().contains(validated)) {
                continue;
            }
            if (match != null) {
                throw new PackageException("PACKAGE_MODULE_COLLISION", "Multiple installed packages export " + validated);
            }
            match = archive;
        }
        if (match == null) {
            return null;
        }
        PackageArchive.Entry entry = match.entryForModule(validated);
        return new PackageModule(validated, match.manifest().id(), match.manifest().version(), match.hash(),
                entry.content(), entry.path().endsWith(".pbc"));
    }

    public synchronized long installedBytes() {
        return files.exists(ROOT) ? files.usage(ROOT) : 0;
    }

    public List<PackageSource> sources() {
        return sources;
    }

    private List<PackageCandidate> candidates(PackageDatabase current, PackageArchive direct, String directSource) {
        Map<String, PackageCandidate> unique = new TreeMap<>();
        for (PackageArchive archive : current.archives()) {
            PackageLockfile.Entry entry = current.lockfile().entry(archive.manifest().id());
            addCandidate(unique, new PackageCandidate(archive, entry == null ? "local" : entry.source()));
        }
        for (PackageSource source : sources) {
            List<PackageArchive> listed = source.list();
            if (listed == null) {
                throw new PackageException("PACKAGE_SOURCE_INVALID", "Package source returned no archive list");
            }
            for (PackageArchive archive : listed) {
                addCandidate(unique, new PackageCandidate(archive, source.id()));
            }
        }
        if (direct != null) {
            addCandidate(unique, new PackageCandidate(direct, directSource == null ? "local" : directSource));
        }
        return List.copyOf(unique.values());
    }

    private static void addCandidate(Map<String, PackageCandidate> candidates, PackageCandidate candidate) {
        String key = candidate.archive().manifest().id().value() + "@"
                + candidate.archive().manifest().version() + "@" + candidate.archive().hash();
        candidates.putIfAbsent(key, candidate);
    }

    private static Map<PackageId, PackageCandidate> candidatesById(PackageDatabase database) {
        Map<PackageId, PackageCandidate> result = new TreeMap<>();
        for (PackageArchive archive : database.archives()) {
            PackageLockfile.Entry entry = database.lockfile().entry(archive.manifest().id());
            result.put(archive.manifest().id(), new PackageCandidate(archive, entry == null ? "local" : entry.source()));
        }
        return result;
    }

    private PackageDatabase createDatabase(Collection<PackageCandidate> candidates, String source) {
        Map<PackageId, PackageCandidate> selected = new TreeMap<>();
        for (PackageCandidate candidate : candidates) {
            selected.put(candidate.archive().manifest().id(), candidate);
        }
        List<PackageCandidate> ordered = new ArrayList<>(selected.values());
        ordered.sort(Comparator.comparing(candidate -> candidate.archive().manifest().id()));
        List<PackageArchive> archives = new ArrayList<>();
        List<PackageLockfile.Entry> entries = new ArrayList<>();
        java.util.Map<String, PackageId> exportOwners = new java.util.HashMap<>();
        for (PackageCandidate candidate : ordered) {
            PackageArchive archive = candidate.archive();
            requireCompatible(archive);
            PackageArchiveCodec.encode(archive, limits);
            PackageManifest manifest = archive.manifest();
            for (String exported : manifest.exports()) {
                PackageId owner = exportOwners.putIfAbsent(exported, manifest.id());
                if (owner != null && !owner.equals(manifest.id())) {
                    throw new PackageException("PACKAGE_MODULE_COLLISION",
                            "Multiple packages export " + exported);
                }
            }
            List<PackageLockfile.Dependency> dependencies = new ArrayList<>();
            for (PackageDependency dependency : manifest.dependencies()) {
                PackageCandidate locked = selected.get(dependency.id());
                if (locked == null) {
                    throw new PackageException("PACKAGE_DEPENDENCY_MISSING",
                            "Dependency is not installed: " + dependency.id().value());
                }
                if (!dependency.constraint().matches(locked.archive().manifest().version())) {
                    throw new PackageException("PACKAGE_VERSION_CONFLICT",
                            "Installed " + dependency.id().value() + " does not satisfy " + dependency.constraint());
                }
                dependencies.add(new PackageLockfile.Dependency(dependency.id(), locked.archive().manifest().version()));
            }
            archives.add(archive);
            entries.add(new PackageLockfile.Entry(manifest.id(), manifest.version(), archive.hash(), candidate.source(),
                    manifest.formatVersion(), manifest.runtime(), dependencies, manifest.exports()));
        }
        return new PackageDatabase(new PackageLockfile(source, runtime, entries), archives);
    }

    private void requireCompatible(PackageArchive archive) {
        if (!archive.manifest().runtime().isCompatibleWith(runtime)) {
            throw new PackageException("PACKAGE_RUNTIME_INCOMPATIBLE",
                    "Package requires an incompatible runtime: " + archive.manifest().id().value());
        }
    }

    private void publish(PackageDatabase database) {
        ensureDirectory(ROOT);
        byte[] encoded = PackageDatabaseCodec.encode(database, limits);
        long oldRecord = 0;
        if (files.exists(DATABASE_PATH)) {
            oldRecord = Math.addExact(files.stat(DATABASE_PATH).size(), 32L);
        }
        long projected;
        try {
            projected = Math.addExact(Math.subtractExact(files.usage(ROOT), oldRecord), Math.addExact(encoded.length, 32L));
        } catch (ArithmeticException error) {
            throw new PackageException("PACKAGE_STORAGE_OVERFLOW", "Package storage size overflow");
        }
        if (projected > limits.maxInstalledBytes()) {
            throw new PackageException("PACKAGE_STORAGE_LIMIT", "Installed package storage quota exceeded");
        }
        final byte[] previous = files.exists(DATABASE_PATH) ? files.read(DATABASE_PATH) : null;
        long expected = revision(DATABASE_PATH);
        try {
            files.writeRevised(DATABASE_PATH, encoded, expected);
            byte[] published = files.read(DATABASE_PATH);
            if (!java.security.MessageDigest.isEqual(PackageArchiveCodec.sha256(encoded),
                    PackageArchiveCodec.sha256(published))) {
                throw new PackageException("PACKAGE_COMMIT_VERIFICATION", "Published package database failed verification");
            }
        } catch (RuntimeException failure) {
            try {
                files.recover();
                if (previous == null) {
                    if (files.exists(DATABASE_PATH)) {
                        files.deleteFile(DATABASE_PATH);
                    }
                } else if (files.exists(DATABASE_PATH)) {
                    files.writeRevised(DATABASE_PATH, previous, files.stat(DATABASE_PATH).generation());
                } else {
                    files.write(DATABASE_PATH, previous);
                }
            } catch (RuntimeException recoveryFailure) {
                failure.addSuppressed(recoveryFailure);
            }
            throw failure;
        }
    }

    private long revision(String path) {
        try {
            return files.stat(path).generation();
        } catch (StorageException error) {
            if (error.code().equals("NOT_FOUND")) {
                return -1;
            }
            throw error;
        }
    }

    private void ensureDirectory(String path) {
        if (files.exists(path)) {
            return;
        }
        try {
            files.createDirectory(path);
        } catch (StorageException error) {
            if (!error.code().equals("ALREADY_EXISTS") || !files.exists(path)) {
                throw error;
            }
        }
    }

    private static PackageDatabase emptyDatabase() {
        return new PackageDatabase(PackageLockfile.empty(), List.of());
    }
}
