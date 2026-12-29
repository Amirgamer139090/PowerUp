package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class PackageLockfile {
    public record Dependency(PackageId id, SemanticVersion version) {
        public Dependency {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(version, "version");
        }
    }

    public record Entry(PackageId id, SemanticVersion version, String archiveHash, String source,
                        int packageFormatVersion, RuntimeCompatibility runtime, List<Dependency> dependencies,
                        List<String> exports) {
        public Entry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(archiveHash, "archiveHash");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(runtime, "runtime");
            Objects.requireNonNull(dependencies, "dependencies");
            Objects.requireNonNull(exports, "exports");
            if (packageFormatVersion != PackageManifest.FORMAT_VERSION || !validHash(archiveHash)
                    || source.isBlank() || source.length() > 256 || sourceHasControls(source)) {
                throw new IllegalArgumentException("Invalid locked package entry");
            }
            List<Dependency> sorted = new ArrayList<>(dependencies);
            sorted.sort(Comparator.comparing(dependency -> dependency.id()));
            for (int index = 0; index < sorted.size(); index++) {
                if (index > 0 && sorted.get(index - 1).id().equals(sorted.get(index).id())) {
                    throw new IllegalArgumentException("Duplicate locked dependency");
                }
            }
            dependencies = List.copyOf(sorted);
            List<String> sortedExports = new ArrayList<>(exports);
            sortedExports.sort(String::compareTo);
            for (int index = 0; index < sortedExports.size(); index++) {
                PackageId.module(sortedExports.get(index));
                if (PackageId.isProtectedModule(sortedExports.get(index))
                        || index > 0 && sortedExports.get(index - 1).equals(sortedExports.get(index))) {
                    throw new IllegalArgumentException("Invalid locked package export");
                }
            }
            exports = List.copyOf(sortedExports);
        }

        private static boolean validHash(String value) {
            return value.length() == 64 && value.matches("[0-9a-f]{64}");
        }

        private static boolean sourceHasControls(String value) {
            for (int index = 0; index < value.length(); index++) {
                if (Character.isISOControl(value.charAt(index))) {
                    return true;
                }
            }
            return false;
        }
    }

    public static final int FORMAT_VERSION = 1;
    private final int formatVersion;
    private final String source;
    private final RuntimeCompatibility runtime;
    private final List<Entry> packages;

    public PackageLockfile(String source, RuntimeCompatibility runtime, List<Entry> packages) {
        this(FORMAT_VERSION, source, runtime, packages);
    }

    public PackageLockfile(int formatVersion, String source, RuntimeCompatibility runtime, List<Entry> packages) {
        if (formatVersion != FORMAT_VERSION || source == null || source.isBlank() || source.length() > 256
                || runtime == null || packages == null) {
            throw new IllegalArgumentException("Invalid package lockfile");
        }
        for (int index = 0; index < source.length(); index++) {
            if (Character.isISOControl(source.charAt(index))) {
                throw new IllegalArgumentException("Invalid package lockfile source");
            }
        }
        List<Entry> sorted = new ArrayList<>(packages);
        sorted.sort(Comparator.comparing(entry -> entry.id()));
        for (int index = 0; index < sorted.size(); index++) {
            if (index > 0 && sorted.get(index - 1).id().equals(sorted.get(index).id())) {
                throw new IllegalArgumentException("Duplicate locked package");
            }
        }
        this.formatVersion = formatVersion;
        this.source = source;
        this.runtime = runtime;
        this.packages = List.copyOf(sorted);
    }

    public static PackageLockfile empty() {
        return new PackageLockfile("local", RuntimeCompatibility.current(), List.of());
    }

    public int formatVersion() {
        return formatVersion;
    }

    public String source() {
        return source;
    }

    public RuntimeCompatibility runtime() {
        return runtime;
    }

    public List<Entry> packages() {
        return packages;
    }

    public Entry entry(PackageId id) {
        for (Entry entry : packages) {
            if (entry.id().equals(id)) {
                return entry;
            }
        }
        return null;
    }

    public void validateGraph() {
        Map<PackageId, Entry> byId = new HashMap<>();
        for (Entry entry : packages) {
            byId.put(entry.id(), entry);
            for (Dependency dependency : entry.dependencies()) {
                Entry locked = byId.get(dependency.id());
                if (locked == null) {
                    locked = entry(dependency.id());
                }
                if (locked == null || !locked.version().equals(dependency.version())) {
                    throw new PackageException("PACKAGE_LOCK_GRAPH_INVALID", "Lockfile dependency is missing or has another version");
                }
            }
            if (!entry.runtime().isCompatibleWith(runtime)) {
                throw new PackageException("PACKAGE_RUNTIME_INCOMPATIBLE", "Locked package has incompatible runtime requirements");
            }
        }
        Set<PackageId> visiting = new HashSet<>();
        Set<PackageId> visited = new HashSet<>();
        for (Entry entry : packages) {
            visit(entry.id(), byId, visiting, visited);
        }
    }

    private static void visit(PackageId id, Map<PackageId, Entry> byId, Set<PackageId> visiting, Set<PackageId> visited) {
        if (visited.contains(id)) {
            return;
        }
        if (!visiting.add(id)) {
            throw new PackageException("PACKAGE_DEPENDENCY_CYCLE", "Package dependency cycle detected");
        }
        Entry entry = byId.get(id);
        if (entry == null) {
            throw new PackageException("PACKAGE_DEPENDENCY_MISSING", "Locked dependency is absent");
        }
        for (Dependency dependency : entry.dependencies()) {
            visit(dependency.id(), byId, visiting, visited);
        }
        visiting.remove(id);
        visited.add(id);
    }
}
