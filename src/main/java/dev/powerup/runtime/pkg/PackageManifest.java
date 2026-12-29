package dev.powerup.runtime.pkg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record PackageManifest(PackageId id, String name, SemanticVersion version, String description, String maintainer,
                              String entryModule, int formatVersion, RuntimeCompatibility runtime,
                              List<PackageDependency> dependencies, List<String> exports, Map<String, String> integrity) {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_NAME_CHARS = 128;
    public static final int MAX_DESCRIPTION_CHARS = 1_024;
    public static final int MAX_MAINTAINER_CHARS = 256;

    public PackageManifest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(maintainer, "maintainer");
        Objects.requireNonNull(runtime, "runtime");
        Objects.requireNonNull(dependencies, "dependencies");
        Objects.requireNonNull(exports, "exports");
        Objects.requireNonNull(integrity, "integrity");
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported package format version");
        }
        if (name.isBlank() || name.length() > MAX_NAME_CHARS || textHasControls(name)
                || description.length() > MAX_DESCRIPTION_CHARS || textHasControls(description)
                || maintainer.length() > MAX_MAINTAINER_CHARS || textHasControls(maintainer)) {
            throw new IllegalArgumentException("Invalid package manifest text");
        }
        PackageId.module(entryModule);
        if (PackageId.isProtectedModule(entryModule)) {
            throw new IllegalArgumentException("Package entry module is protected");
        }
        List<PackageDependency> sortedDependencies = new ArrayList<>(dependencies);
        sortedDependencies.sort(Comparator.comparing((PackageDependency dependency) -> dependency.id())
                .thenComparing(dependency -> dependency.constraint().toString()));
        for (int index = 0; index < sortedDependencies.size(); index++) {
            if (index > 0 && sortedDependencies.get(index - 1).id().equals(sortedDependencies.get(index).id())) {
                throw new IllegalArgumentException("Duplicate package dependency");
            }
        }
        dependencies = List.copyOf(sortedDependencies);
        List<String> sortedExports = new ArrayList<>(exports);
        sortedExports.sort(String::compareTo);
        for (int index = 0; index < sortedExports.size(); index++) {
            String exported = sortedExports.get(index);
            PackageId.module(exported);
            if (PackageId.isProtectedModule(exported)) {
                throw new IllegalArgumentException("Package export is protected");
            }
            if (index > 0 && sortedExports.get(index - 1).equals(exported)) {
                throw new IllegalArgumentException("Duplicate package export");
            }
        }
        exports = List.copyOf(sortedExports);
        if (!exports.contains(entryModule)) {
            throw new IllegalArgumentException("Package entry module must be exported");
        }
        TreeMap<String, String> sortedIntegrity = new TreeMap<>();
        for (Map.Entry<String, String> entry : integrity.entrySet()) {
            String path = PackageArchive.validateEntryPath(entry.getKey());
            String hash = entry.getValue();
            if (hash == null || hash.length() != 64 || !hash.equals(hash.toLowerCase())
                    || !hash.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid package integrity hash");
            }
            sortedIntegrity.put(path, hash);
        }
        integrity = Collections.unmodifiableMap(sortedIntegrity);
    }

    public PackageManifest withIntegrity(Map<String, String> hashes) {
        return new PackageManifest(id, name, version, description, maintainer, entryModule, formatVersion, runtime,
                dependencies, exports, hashes);
    }

    private static boolean textHasControls(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isISOControl(character)) {
                return true;
            }
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(++index))) {
                    return true;
                }
            } else if (Character.isLowSurrogate(character)) {
                return true;
            }
        }
        return false;
    }
}
