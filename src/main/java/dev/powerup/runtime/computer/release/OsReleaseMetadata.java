package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.pkg.PackageDependency;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * OS release metadata (ADR-F versioned manifest extension, format version 1). Declares the target
 * platform compatibility, required kernel ABI version, required capabilities, boot entry-point
 * identities, minimum hardware requirements, and package dependencies. Package-declared metadata
 * never grants host capabilities: {@link OsReleaseValidator} re-checks every claim against the
 * authoritative host hardware profile before installation.
 */
public record OsReleaseMetadata(int formatVersion, String releaseKind, String osId,
                                Set<String> targetFamilies, Set<String> architectures,
                                int requiredKernelAbiVersion, Set<String> requiredCapabilities,
                                String loaderEntry, String kernelEntry,
                                long minRamBytes, long minStorageBytes,
                                List<PackageDependency> dependencies) {
    public static final int FORMAT_VERSION = 1;
    public static final String KIND_OS = "OS";
    public static final int MAX_TEXT_CHARS = 128;
    public static final int MAX_SET_ENTRIES = 64;

    public OsReleaseMetadata {
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported OS release format version");
        }
        if (!KIND_OS.equals(releaseKind)) {
            throw new IllegalArgumentException("Unsupported release kind");
        }
        Objects.requireNonNull(osId, "osId");
        Objects.requireNonNull(targetFamilies, "targetFamilies");
        Objects.requireNonNull(architectures, "architectures");
        Objects.requireNonNull(requiredCapabilities, "requiredCapabilities");
        Objects.requireNonNull(loaderEntry, "loaderEntry");
        Objects.requireNonNull(kernelEntry, "kernelEntry");
        Objects.requireNonNull(dependencies, "dependencies");
        if (osId.isEmpty() || osId.length() > MAX_TEXT_CHARS) {
            throw new IllegalArgumentException("Invalid osId");
        }
        if (requiredKernelAbiVersion <= 0) {
            throw new IllegalArgumentException("Invalid required kernel ABI version");
        }
        if (loaderEntry.isEmpty() || loaderEntry.length() > MAX_TEXT_CHARS
                || kernelEntry.isEmpty() || kernelEntry.length() > MAX_TEXT_CHARS) {
            throw new IllegalArgumentException("Invalid entry-point identity");
        }
        if (minRamBytes < 0 || minStorageBytes < 0) {
            throw new IllegalArgumentException("Minimum requirements must be non-negative");
        }
        targetFamilies = immutableStringSet(targetFamilies, "targetFamilies");
        architectures = immutableStringSet(architectures, "architectures");
        requiredCapabilities = immutableStringSet(requiredCapabilities, "requiredCapabilities");
        List<PackageDependency> sorted = new ArrayList<>(dependencies);
        sorted.sort(Comparator.comparing((PackageDependency d) -> d.id().value())
                .thenComparing(d -> d.constraint().toString()));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i - 1).id().equals(sorted.get(i).id())) {
                throw new IllegalArgumentException("Duplicate package dependency");
            }
        }
        dependencies = List.copyOf(sorted);
    }

    private static Set<String> immutableStringSet(Set<String> source, String name) {
        if (source.size() > MAX_SET_ENTRIES) {
            throw new IllegalArgumentException("Too many entries in " + name);
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String value : source) {
            Objects.requireNonNull(value, name + " must not contain null");
            if (value.isEmpty() || value.length() > MAX_TEXT_CHARS) {
                throw new IllegalArgumentException("Invalid entry in " + name);
            }
            sorted.add(value);
        }
        return Set.copyOf(sorted);
    }
}
