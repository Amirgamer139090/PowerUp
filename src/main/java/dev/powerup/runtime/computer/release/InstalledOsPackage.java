package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.volume.VolumeId;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Installed OS package record. Separates the immutable release artifact from the installed instance:
 * stable installation identity, exact package id and version, target volume, owner/computer
 * authorization, installation generation, content identity hash, lifecycle state, and the required
 * boot metadata (entry-point identities plus denormalized platform/capability/hardware requirements)
 * used by the OS-3 boot catalog adapter. Only COMMITTED records are bootable.
 */
public record InstalledOsPackage(String installationId, PackageId packageId, SemanticVersion version,
                                 VolumeId volumeId, UUID computerId, UUID ownerId, long generation,
                                 String contentHash, InstallationState state, String osId,
                                 String loaderEntry, String kernelEntry, int priority,
                                 Set<String> targetFamilies, Set<String> architectures,
                                 Set<String> requiredCapabilities, long minRamBytes,
                                 long minStorageBytes) {
    public static final int MAX_INSTALLATION_ID_CHARS = 64;
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public InstalledOsPackage {
        Objects.requireNonNull(installationId, "installationId");
        Objects.requireNonNull(packageId, "packageId");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(volumeId, "volumeId");
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(osId, "osId");
        Objects.requireNonNull(loaderEntry, "loaderEntry");
        Objects.requireNonNull(kernelEntry, "kernelEntry");
        Objects.requireNonNull(targetFamilies, "targetFamilies");
        Objects.requireNonNull(architectures, "architectures");
        Objects.requireNonNull(requiredCapabilities, "requiredCapabilities");
        if (!ID_PATTERN.matcher(installationId).matches()) {
            throw new IllegalArgumentException("Invalid installation id");
        }
        if (generation < 0) {
            throw new IllegalArgumentException("Installation generation must be non-negative");
        }
        if (contentHash.length() != 64 || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid installation content hash");
        }
        if (priority < 0 || priority > 1_000_000) {
            throw new IllegalArgumentException("Invalid boot priority");
        }
        if (minRamBytes < 0 || minStorageBytes < 0) {
            throw new IllegalArgumentException("Minimum requirements must be non-negative");
        }
        targetFamilies = Set.copyOf(targetFamilies);
        architectures = Set.copyOf(architectures);
        requiredCapabilities = Set.copyOf(requiredCapabilities);
    }

    public InstalledOsPackage withState(InstallationState newState) {
        return new InstalledOsPackage(installationId, packageId, version, volumeId, computerId, ownerId,
                generation, contentHash, newState, osId, loaderEntry, kernelEntry, priority,
                targetFamilies, architectures, requiredCapabilities, minRamBytes, minStorageBytes);
    }

    /** Content namespace of this installation inside its volume (committed content). */
    public String contentNamespace() {
        return "os/" + installationId + "/";
    }

    /** Candidate namespace used while staging (never bootable). */
    public String candidateNamespace() {
        return "candidates/" + installationId + "/";
    }
}
