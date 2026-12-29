package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.volume.VolumeId;
import dev.powerup.runtime.computer.volume.VolumeManager;
import dev.powerup.runtime.computer.volume.VolumeRecord;
import dev.powerup.runtime.computer.volume.VolumeState;
import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Host-authorized OS release package installation lifecycle (ADR-F staged transaction protocol).
 * Separates the immutable release artifact, the installed package record, the installed content, and
 * the active/default OS selection.
 *
 * <p>Installation protocol: (1) validate the package against the host hardware profile and kernel
 * ABI; (2) authorize the target volume, computer, and owner; (3) reserve capacity; (4) write content
 * into a non-active candidate namespace; (5) read back and verify every content hash; (6) write and
 * verify committed copies; (7) atomically publish the COMMITTED installation record — the commit
 * point; (8) remove candidate state best-effort. Boot metadata is derived only from COMMITTED
 * records. On any failure before commit, candidate and committed namespaces are rolled back
 * best-effort and the previous working installation is untouched. Upgrades install a new generation
 * alongside the preserved previous installation; selection changes only through explicit host
 * authorization. {@link #reconcile()} recovers interrupted operations by removing orphaned candidate
 * and committed namespaces that have no COMMITTED catalog record.
 */
public final class OsPackageManager {
    private static final int MAX_LIST_RECORDS = 256; // StorageProfile default maxListRecords

    private final StorageBackend backend;
    private final VolumeManager volumes;
    private final InstallationCatalogStorage installations;
    private final UUID computerId;

    public OsPackageManager(StorageBackend backend, VolumeManager volumes, UUID computerId) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.volumes = Objects.requireNonNull(volumes, "volumes");
        this.computerId = Objects.requireNonNull(computerId, "computerId");
        this.installations = new InstallationCatalogStorage(backend);
    }

    /** Current committed installation catalog, or the explicit empty initial catalog. */
    public InstallationCatalog catalog() {
        InstallationCatalogStorage.LoadResult result = installations.load();
        return switch (result.status()) {
            case FOUND -> result.catalog().orElseThrow();
            case MISSING -> InstallationCatalog.empty();
            case CORRUPT -> throw new OsReleaseException("CATALOG_CORRUPT",
                    result.diagnostics().get(0).message());
        };
    }

    /** Inspects a release package against the host hardware profile (admit step). */
    public OsReleaseValidator.ValidationResult inspect(OsReleasePackage pkg, BootHardwareView hardware) {
        return OsReleaseValidator.validate(pkg, hardware);
    }

    public List<InstalledOsPackage> list() {
        return catalog().installations();
    }

    public Optional<InstalledOsPackage> inspectInstallation(String installationId) {
        return catalog().installation(installationId);
    }

    public Optional<InstalledOsPackage> selected() {
        InstallationCatalog catalog = catalog();
        return catalog.selectedInstallationId().flatMap(catalog::committedInstallation);
    }

    /**
     * Installs a release package onto a logical volume using the staged transaction protocol.
     * Idempotent: an already COMMITTED installation of the same package id and version on the same
     * volume is returned without rewriting content.
     */
    public InstalledOsPackage install(OsReleasePackage pkg, VolumeId volumeId, UUID ownerId,
                                      BootHardwareView hardware) {
        Objects.requireNonNull(pkg, "pkg");
        OsReleaseValidator.requireValid(pkg, hardware);
        VolumeRecord volume = authorizeVolume(volumeId, ownerId);
        InstallationCatalog catalog = catalog();
        for (InstalledOsPackage existing : catalog.committed()) {
            if (existing.volumeId().equals(volumeId)
                    && existing.packageId().equals(pkg.id())
                    && existing.version().equals(pkg.version())) {
                return existing; // idempotent repeat of the same installation
            }
        }
        final long stagingBytes;
        try {
            stagingBytes = Math.addExact(pkg.totalBytes(), pkg.totalBytes());
        } catch (ArithmeticException overflow) {
            throw new OsReleaseException("CAPACITY_OVERFLOW", "Installation size accounting overflow");
        }
        volumes.checkCapacity(volume, stagingBytes);
        String installationId = "inst-" + catalog.nextSequence();
        OsReleaseMetadata metadata = pkg.metadata();
        InstalledOsPackage staged = new InstalledOsPackage(installationId, pkg.id(), pkg.version(),
                volumeId, computerId, ownerId, catalog.generation() + 1, pkg.contentHash(),
                InstallationState.STAGED, metadata.osId(), metadata.loaderEntry(), metadata.kernelEntry(), 0,
                metadata.targetFamilies(), metadata.architectures(), metadata.requiredCapabilities(),
                metadata.minRamBytes(), metadata.minStorageBytes());
        try {
            writeNamespace(volumeId, staged.candidateNamespace(), pkg);
            verifyNamespace(volumeId, staged.candidateNamespace(), pkg);
            writeNamespace(volumeId, staged.contentNamespace(), pkg);
            verifyNamespace(volumeId, staged.contentNamespace(), pkg);
        } catch (RuntimeException error) {
            rollbackNamespaces(volumeId, installationId);
            throw new OsReleaseException("INSTALLATION_FAILED", "Staged installation failed: "
                    + error.getMessage());
        }
        InstalledOsPackage committed = staged.withState(InstallationState.COMMITTED);
        List<InstalledOsPackage> updated = new ArrayList<>(catalog.installations());
        updated.add(committed);
        InstallationCatalogStorage.StoreResult store = installations.store(
                new InstallationCatalog(catalog.generation() + 1, updated, catalog.selectedInstallationId()),
                catalog.generation());
        if (!store.stored()) {
            rollbackNamespaces(volumeId, installationId);
            throw new OsReleaseException("COMMIT_FAILED", "Could not publish installation catalog: "
                    + store.diagnostics().get(0).message());
        }
        deletePrefix(volumeId, staged.candidateNamespace());
        return committed;
    }

    /**
     * Upgrades an installation by installing the new release as a new generation. The previous
     * working installation is preserved and remains bootable until the new one is safely committed;
     * the active/default selection is not changed implicitly.
     */
    public InstalledOsPackage upgrade(OsReleasePackage pkg, VolumeId volumeId, UUID ownerId,
                                      BootHardwareView hardware) {
        return install(pkg, volumeId, ownerId, hardware);
    }

    /**
     * Removes an inactive installation. The currently selected installation can never be removed
     * without a safe alternative and explicit authorization. Removal marks the record REMOVED
     * atomically, then deletes content best-effort.
     */
    public boolean remove(String installationId, UUID ownerId) {
        InstallationCatalog catalog = catalog();
        Optional<InstalledOsPackage> existing = catalog.installation(installationId);
        if (existing.isEmpty()) {
            return false;
        }
        InstalledOsPackage record = existing.orElseThrow();
        if (record.state() != InstallationState.COMMITTED) {
            return false;
        }
        if (!record.ownerId().equals(ownerId)) {
            throw new OsReleaseException("OWNER_DENIED", "Owner is not authorized for this installation");
        }
        if (catalog.selectedInstallationId().filter(installationId::equals).isPresent()) {
            throw new OsReleaseException("SELECTED_INSTALLATION_DENIED",
                    "The selected installation cannot be removed without a safe alternative");
        }
        List<InstalledOsPackage> updated = new ArrayList<>();
        for (InstalledOsPackage item : catalog.installations()) {
            updated.add(item.installationId().equals(installationId)
                    ? item.withState(InstallationState.REMOVED) : item);
        }
        InstallationCatalogStorage.StoreResult store = installations.store(
                new InstallationCatalog(catalog.generation() + 1, updated,
                        catalog.selectedInstallationId()),
                catalog.generation());
        if (!store.stored()) {
            throw new OsReleaseException("COMMIT_FAILED", "Could not publish installation catalog: "
                    + store.diagnostics().get(0).message());
        }
        deletePrefix(record.volumeId(), record.contentNamespace());
        return true;
    }

    /** Selects the active/default OS installation (host-authorized, owner-checked). */
    public InstalledOsPackage select(String installationId, UUID ownerId) {
        InstallationCatalog catalog = catalog();
        InstalledOsPackage record = catalog.committedInstallation(installationId)
                .orElseThrow(() -> new OsReleaseException("INSTALLATION_NOT_COMMITTED",
                        "Installation is not committed and bootable: " + installationId));
        if (!record.ownerId().equals(ownerId)) {
            throw new OsReleaseException("OWNER_DENIED", "Owner is not authorized for this installation");
        }
        if (volumes.volume(record.volumeId()).isEmpty()) {
            throw new OsReleaseException("VOLUME_UNKNOWN", "Installation volume is not active");
        }
        InstallationCatalogStorage.StoreResult store = installations.store(
                new InstallationCatalog(catalog.generation() + 1, catalog.installations(),
                        Optional.of(installationId)), catalog.generation());
        if (!store.stored()) {
            throw new OsReleaseException("COMMIT_FAILED", "Could not publish installation catalog: "
                    + store.diagnostics().get(0).message());
        }
        return record;
    }

    /**
     * Recovers interrupted installation operations: deletes candidate namespaces and committed
     * content namespaces that have no COMMITTED catalog record. Committed installations and their
     * content are never touched.
     *
     * @return the number of orphaned namespaces removed
     */
    public int reconcile() {
        InstallationCatalog catalog = catalog();
        Set<String> committedIds = new HashSet<>();
        for (InstalledOsPackage record : catalog.committed()) {
            committedIds.add(record.installationId());
        }
        int removed = 0;
        for (VolumeRecord volume : volumes.listVolumes()) {
            if (volume.state() != VolumeState.ACTIVE) {
                continue;
            }
            removed += removeOrphanedNamespaces(volume.volumeId(), "candidates/", committedIds);
            removed += removeOrphanedNamespaces(volume.volumeId(), "os/", committedIds);
        }
        return removed;
    }

    /** Reads an installed content file (for boot content sources and inspection). */
    public Optional<byte[]> readContent(InstalledOsPackage installation, String entryPath) {
        if (installation.state() != InstallationState.COMMITTED) {
            return Optional.empty();
        }
        final StorageIdentifier id;
        try {
            id = StorageIdentifier.of("data", "volumes/" + installation.volumeId().value()
                    + "/" + installation.contentNamespace() + entryPath);
        } catch (IllegalArgumentException error) {
            return Optional.empty();
        }
        if (!backend.exists(id)) {
            return Optional.empty();
        }
        try {
            return Optional.of(backend.read(id));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }

    private VolumeRecord authorizeVolume(VolumeId volumeId, UUID ownerId) {
        VolumeRecord volume = volumes.volume(volumeId)
                .orElseThrow(() -> new OsReleaseException("VOLUME_UNKNOWN", "Volume is not active"));
        if (!volume.computerId().equals(computerId)) {
            throw new OsReleaseException("CROSS_COMPUTER_DENIED", "Volume belongs to another computer");
        }
        if (!volume.ownerId().equals(ownerId)) {
            throw new OsReleaseException("OWNER_DENIED", "Owner is not authorized for this volume");
        }
        if (!volume.bootable()) {
            throw new OsReleaseException("NOT_BOOTABLE", "Volume does not accept bootable installations");
        }
        if (volume.readOnly()) {
            throw new OsReleaseException("READ_ONLY_VOLUME", "Volume is read-only");
        }
        return volume;
    }

    private void writeNamespace(VolumeId volumeId, String namespace, OsReleasePackage pkg) {
        for (PackageArchive.Entry entry : pkg.files()) {
            StorageIdentifier id = contentId(volumeId, namespace, entry.path());
            if (backend.exists(id)) {
                throw new OsReleaseException("NAMESPACE_CONFLICT",
                        "Installation namespace already contains: " + entry.path());
            }
            backend.write(id, entry.content());
        }
    }

    private void verifyNamespace(VolumeId volumeId, String namespace, OsReleasePackage pkg) {
        for (PackageArchive.Entry entry : pkg.files()) {
            byte[] content = backend.read(contentId(volumeId, namespace, entry.path()));
            if (!MessageDigest.isEqual(sha256(content), sha256(entry.content()))) {
                throw new OsReleaseException("CONTENT_INTEGRITY",
                        "Persisted content hash mismatch: " + entry.path());
            }
        }
    }

    private void rollbackNamespaces(VolumeId volumeId, String installationId) {
        deletePrefix(volumeId, "candidates/" + installationId + "/");
        deletePrefix(volumeId, "os/" + installationId + "/");
    }

    private int removeOrphanedNamespaces(VolumeId volumeId, String namespace, Set<String> committedIds) {
        Set<String> orphaned = new HashSet<>();
        String prefix = ("volumes/" + volumeId.value() + "/" + namespace).replaceAll("/+$", "");
        StorageIdentifier after = null;
        while (true) {
            List<StorageMetadata> page = backend.list("data", prefix, after, MAX_LIST_RECORDS);
            if (page.isEmpty()) {
                break;
            }
            for (StorageMetadata metadata : page) {
                String remainder = metadata.id().path()
                        .substring(("volumes/" + volumeId.value() + "/" + namespace).length());
                int slash = remainder.indexOf('/');
                if (slash > 0 && !committedIds.contains(remainder.substring(0, slash))) {
                    orphaned.add(remainder.substring(0, slash));
                }
                after = metadata.id();
            }
            if (page.size() < MAX_LIST_RECORDS) {
                break;
            }
        }
        int removed = 0;
        for (String installationId : orphaned) {
            deletePrefix(volumeId, namespace + installationId + "/");
            removed++;
        }
        return removed;
    }

    private void deletePrefix(VolumeId volumeId, String namespace) {
        String prefix = ("volumes/" + volumeId.value() + "/" + namespace).replaceAll("/+$", "");
        StorageIdentifier after = null;
        while (true) {
            List<StorageMetadata> page = backend.list("data", prefix, after, MAX_LIST_RECORDS);
            if (page.isEmpty()) {
                break;
            }
            for (StorageMetadata metadata : page) {
                try {
                    backend.delete(metadata.id());
                } catch (RuntimeException ignored) {
                    // best-effort cleanup during rollback/reconcile/removal
                }
                after = metadata.id();
            }
            if (page.size() < MAX_LIST_RECORDS) {
                break;
            }
        }
    }

    private StorageIdentifier contentId(VolumeId volumeId, String namespace, String entryPath) {
        try {
            return StorageIdentifier.of("data", "volumes/" + volumeId.value() + "/" + namespace + entryPath);
        } catch (IllegalArgumentException error) {
            throw new OsReleaseException("INVALID_PATH", "Invalid installation content path: "
                    + error.getMessage());
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }
}
