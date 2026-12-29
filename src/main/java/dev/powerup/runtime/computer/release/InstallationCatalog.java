package dev.powerup.runtime.computer.release;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistent, generation-aware installation catalog. Bounded, deterministically ordered by
 * installation id, with duplicate detection. Carries the explicitly selected (default) installation
 * identity; selection changes only through host-authorized operations. A missing or corrupt catalog
 * is never interpreted as a valid empty catalog.
 */
public record InstallationCatalog(long generation, List<InstalledOsPackage> installations,
                                  Optional<String> selectedInstallationId) {
    public static final int MAX_INSTALLATIONS = 64;
    public static final int MAX_CATALOG_BYTES = 65_536;

    public InstallationCatalog {
        if (generation < 0) {
            throw new IllegalArgumentException("Catalog generation must be non-negative");
        }
        Objects.requireNonNull(installations, "installations");
        Objects.requireNonNull(selectedInstallationId, "selectedInstallationId");
        if (installations.size() > MAX_INSTALLATIONS) {
            throw new IllegalArgumentException("Too many installations in catalog");
        }
        List<InstalledOsPackage> sorted = new ArrayList<>(installations);
        sorted.sort(Comparator.comparing(InstalledOsPackage::installationId));
        for (int index = 1; index < sorted.size(); index++) {
            if (sorted.get(index - 1).installationId().equals(sorted.get(index).installationId())) {
                throw new IllegalArgumentException("Duplicate installation id in catalog");
            }
        }
        installations = List.copyOf(sorted);
        if (selectedInstallationId.isPresent()
                && installations.stream().noneMatch(i -> i.installationId().equals(selectedInstallationId.orElseThrow()))) {
            throw new IllegalArgumentException("Selected installation is not present in the catalog");
        }
    }

    public static InstallationCatalog empty() {
        return new InstallationCatalog(0, List.of(), Optional.empty());
    }

    public Optional<InstalledOsPackage> installation(String installationId) {
        return installations.stream().filter(i -> i.installationId().equals(installationId)).findFirst();
    }

    public Optional<InstalledOsPackage> committedInstallation(String installationId) {
        return installation(installationId).filter(i -> i.state() == InstallationState.COMMITTED);
    }

    public List<InstalledOsPackage> committed() {
        return installations.stream().filter(i -> i.state() == InstallationState.COMMITTED).toList();
    }

    public long nextSequence() {
        return installations.stream().mapToLong(InstalledOsPackage::generation).max().orElse(0) + 1;
    }
}
