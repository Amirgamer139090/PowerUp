package dev.powerup.runtime.computer.boot;

import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Immutable boot-entry definition. An entry is metadata, not proof that its
 * referenced OS image is valid; the host revalidates content, integrity, and
 * hardware compatibility before any execution.
 *
 * <p>All collections are defensively copied and all values are validated at the
 * canonical constructor boundary: no negative or out-of-range values, no
 * unbounded strings, no duplicate capability identifiers, and no unknown
 * platform or capability identifiers.
 */
public record BootEntry(BootEntryId id, String osId, SemanticVersion osVersion, String volumeId,
                        String loaderEntry, String kernelEntry, int priority, boolean defaultEntry,
                        int timeoutTicks, Set<String> requiredPlatformFamilies, Set<String> requiredArchitectures,
                        long minRamBytes, long minStorageBytes, Set<String> requiredCapabilities,
                        boolean recoveryEntry, BootRecoveryFallback recoveryFallback,
                        String contentHash, long revision) {

    public static final int MAX_PRIORITY = 1_000_000;
    public static final int MAX_TIMEOUT_TICKS = 1_000_000;
    public static final int MAX_CAPABILITIES_PER_ENTRY = 64;
    public static final long MAX_REQUIREMENT_BYTES = 1L << 40; // 1 TiB
    public static final int MAX_TEXT_LENGTH = 128;

    public BootEntry {
        Objects.requireNonNull(id, "id");
        osId = requireText(osId, "osId");
        Objects.requireNonNull(osVersion, "osVersion");
        volumeId = requireText(volumeId, "volumeId");
        loaderEntry = requireText(loaderEntry, "loaderEntry");
        kernelEntry = requireText(kernelEntry, "kernelEntry");
        if (priority < 0 || priority > MAX_PRIORITY) {
            throw new IllegalArgumentException("Priority out of range");
        }
        if (timeoutTicks < 0 || timeoutTicks > MAX_TIMEOUT_TICKS) {
            throw new IllegalArgumentException("Timeout out of range");
        }
        requiredPlatformFamilies = requirePlatformFamilies(requiredPlatformFamilies);
        requiredArchitectures = requireTextSet(requiredArchitectures, "requiredArchitectures", MAX_TEXT_LENGTH);
        if (minRamBytes < 0 || minRamBytes > MAX_REQUIREMENT_BYTES) {
            throw new IllegalArgumentException("Minimum RAM out of range");
        }
        if (minStorageBytes < 0 || minStorageBytes > MAX_REQUIREMENT_BYTES) {
            throw new IllegalArgumentException("Minimum storage out of range");
        }
        requiredCapabilities = requireCapabilities(requiredCapabilities);
        Objects.requireNonNull(recoveryFallback, "recoveryFallback");
        contentHash = requireContentHash(contentHash);
        if (revision < 0) {
            throw new IllegalArgumentException("Revision must be non-negative");
        }
        requiredPlatformFamilies = Set.copyOf(requiredPlatformFamilies);
        requiredArchitectures = Set.copyOf(requiredArchitectures);
        requiredCapabilities = Set.copyOf(requiredCapabilities);
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isEmpty() || value.length() > MAX_TEXT_LENGTH || !value.chars().allMatch(BootEntry::printable)) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        return value;
    }

    private static boolean printable(int c) {
        return c >= 0x20 && c < 0x7F;
    }

    private static Set<String> requirePlatformFamilies(Set<String> families) {
        Objects.requireNonNull(families, "requiredPlatformFamilies");
        if (families.size() > PlatformFamily.values().length) {
            throw new IllegalArgumentException("Too many platform families");
        }
        Set<String> copy = new TreeSet<>();
        for (String family : families) {
            Objects.requireNonNull(family, "platformFamily");
            try {
                PlatformFamily.valueOf(family); // reject unknown identifiers
            } catch (IllegalArgumentException error) {
                throw new IllegalArgumentException("Unknown platform family: " + family);
            }
            copy.add(family);
        }
        return copy;
    }

    private static Set<String> requireTextSet(Set<String> values, String field, int maxLength) {
        Objects.requireNonNull(values, field);
        Set<String> copy = new TreeSet<>();
        for (String value : values) {
            Objects.requireNonNull(value, field);
            if (value.isEmpty() || value.length() > maxLength || !value.chars().allMatch(BootEntry::printable)) {
                throw new IllegalArgumentException("Invalid " + field + " value");
            }
            copy.add(value);
        }
        return copy;
    }

    private static Set<String> requireCapabilities(Set<String> capabilities) {
        Objects.requireNonNull(capabilities, "requiredCapabilities");
        if (capabilities.size() > MAX_CAPABILITIES_PER_ENTRY) {
            throw new IllegalArgumentException("Too many required capabilities");
        }
        Set<String> copy = new TreeSet<>();
        for (String capability : capabilities) {
            Objects.requireNonNull(capability, "capability");
            if (Capability.fromId(capability) == null) {
                throw new IllegalArgumentException("Unknown capability: " + capability);
            }
            copy.add(capability);
        }
        return copy;
    }

    private static String requireContentHash(String hash) {
        Objects.requireNonNull(hash, "contentHash");
        if (hash.length() != 64 || !hash.chars().allMatch(c ->
                (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
            throw new IllegalArgumentException("contentHash must be 64 lowercase hex characters");
        }
        return hash;
    }

    /** Entries with no platform or architecture restriction accept every family/architecture. */
    public boolean requiresPlatform(String family) {
        return requiredPlatformFamilies.isEmpty() || requiredPlatformFamilies.contains(family);
    }

    public boolean requiresArchitecture(String architecture) {
        return requiredArchitectures.isEmpty() || requiredArchitectures.contains(architecture);
    }

    public boolean requiresCapabilities(List<String> availableCapabilities) {
        return availableCapabilities.containsAll(requiredCapabilities);
    }
}
