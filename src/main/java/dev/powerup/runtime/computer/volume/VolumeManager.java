package dev.powerup.runtime.computer.volume;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Host-side logical volume manager. Creates, lists, and removes logical volumes over an actual
 * host-provided {@link StorageBackend} — a volume is bounded persistent storage policy, never a new
 * physical device. Volume content lives in the dedicated namespace {@code data/volumes/<volumeId>/}
 * inside the backing backend; capacity is validated against the backend quota and the volume's own
 * capacity/quota bounds. Catalog mutations are atomic and generation-checked through
 * {@link VolumeCatalogStorage}; a failed mutation rolls back the namespace marker without leaving a
 * partially created volume.
 */
public final class VolumeManager {
    public static final String VOLUME_NAMESPACE_PREFIX = "data/volumes/";
    private static final int MAX_LIST_RECORDS = 256; // StorageProfile default maxListRecords

    private final StorageBackend backend;
    private final VolumeCatalogStorage storage;
    private final UUID computerId;

    public VolumeManager(StorageBackend backend, UUID computerId) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.computerId = Objects.requireNonNull(computerId, "computerId");
        this.storage = new VolumeCatalogStorage(backend);
    }

    /** Current committed catalog, or the explicit empty initial catalog when none exists. */
    public VolumeCatalog catalog() {
        VolumeCatalogStorage.CatalogLoadResult result = storage.load();
        return switch (result.status()) {
            case FOUND -> result.catalog().orElseThrow();
            case MISSING -> VolumeCatalog.empty();
            case CORRUPT -> throw new VolumeException("CATALOG_CORRUPT",
                    result.diagnostics().get(0).message());
        };
    }

    public List<VolumeRecord> listVolumes() {
        return catalog().volumes();
    }

    public Optional<VolumeRecord> volume(VolumeId id) {
        return catalog().activeVolume(id);
    }

    /**
     * Creates a logical volume against the backing backend. Validates capacity against the backend
     * quota and the requested bounds, allocates a unique sequence, writes the namespace marker, and
     * atomically publishes the new catalog generation. On catalog failure the marker is removed
     * best-effort so no partially created volume remains.
     */
    public VolumeRecord createVolume(VolumeId volumeId, VolumeKind kind, UUID ownerId,
                                     Optional<String> deviceComponentId, long capacityBytes,
                                     long quotaBytes, String mountPath, boolean readOnly,
                                     boolean bootable, String ownerPolicy) {
        Objects.requireNonNull(volumeId, "volumeId");
        if (capacityBytes <= 0 || capacityBytes > backend.quota().quotaBytes()) {
            throw new VolumeException("CAPACITY_EXCEEDED",
                    "Volume capacity exceeds the backing storage quota");
        }
        VolumeCatalog catalog = catalog();
        if (catalog.volume(volumeId).isPresent()) {
            throw new VolumeException("DUPLICATE_VOLUME", "Volume id already exists: " + volumeId);
        }
        long sequence = catalog.nextSequence();
        byte[] marker = markerPayload(volumeId, kind);
        VolumeRecord record = new VolumeRecord(volumeId, kind, computerId, ownerId, deviceComponentId,
                VolumeRecord.FILESYSTEM_VERSION, capacityBytes, quotaBytes, mountPath, readOnly,
                bootable, ownerPolicy, sequence, sha256Hex(marker), VolumeState.ACTIVE);
        StorageIdentifier markerId = StorageIdentifier.of("data",
                "volumes/" + volumeId.value() + "/volume.meta");
        if (backend.exists(markerId)) {
            throw new VolumeException("NAMESPACE_CONFLICT",
                    "Volume namespace already exists: " + volumeId);
        }
        try {
            backend.write(markerId, marker);
        } catch (RuntimeException error) {
            throw new VolumeException("VOLUME_CREATE_FAILED", "Could not allocate volume namespace: "
                    + error.getMessage());
        }
        List<VolumeRecord> updated = new ArrayList<>(catalog.volumes());
        updated.add(record);
        VolumeCatalogStorage.CatalogStoreResult store = storeCatalog(
                new VolumeCatalog(catalog.generation() + 1, updated), catalog.generation());
        if (!store.stored()) {
            try {
                backend.delete(markerId);
            } catch (RuntimeException ignored) {
                // best-effort rollback of the namespace marker
            }
            throw new VolumeException("CATALOG_UPDATE_FAILED", "Could not publish volume catalog: "
                    + store.diagnostics().get(0).message());
        }
        return record;
    }

    /**
     * Removes a volume: the catalog record becomes a REMOVED tombstone atomically, then content
     * records under the volume namespace are deleted best-effort. A REMOVED volume grants no access.
     */
    public boolean removeVolume(VolumeId volumeId) {
        VolumeCatalog catalog = catalog();
        Optional<VolumeRecord> existing = catalog.volume(volumeId);
        if (existing.isEmpty() || existing.orElseThrow().state() != VolumeState.ACTIVE) {
            return false;
        }
        List<VolumeRecord> updated = new ArrayList<>();
        for (VolumeRecord record : catalog.volumes()) {
            updated.add(record.volumeId().equals(volumeId)
                    ? record.withState(VolumeState.REMOVED) : record);
        }
        VolumeCatalogStorage.CatalogStoreResult store = storeCatalog(
                new VolumeCatalog(catalog.generation() + 1, updated), catalog.generation());
        if (!store.stored()) {
            throw new VolumeException("CATALOG_UPDATE_FAILED", "Could not publish volume catalog: "
                    + store.diagnostics().get(0).message());
        }
        deleteNamespace(volumeId);
        return true;
    }

    /** Used payload bytes of a volume's content namespace, or -1 when unknown. */
    public long usedBytes(VolumeId volumeId) {
        if (volume(volumeId).isEmpty()) {
            return -1;
        }
        long used = 0;
        String prefix = "volumes/" + volumeId.value(); // list prefix must not end with "/"
        StorageIdentifier after = null;
        while (true) {
            List<StorageMetadata> page = backend.list("data", prefix, after, MAX_LIST_RECORDS);
            if (page.isEmpty()) {
                break;
            }
            for (StorageMetadata metadata : page) {
                used = Math.addExact(used, metadata.payloadSize());
                after = metadata.id();
            }
            if (page.size() < MAX_LIST_RECORDS) {
                break;
            }
        }
        return used;
    }

    /**
     * Validates that {@code additionalBytes} fit within the volume's effective quota, its capacity,
     * and the remaining backing-backend quota. Throws {@link VolumeException} on exhaustion.
     */
    public void checkCapacity(VolumeRecord volume, long additionalBytes) {
        if (additionalBytes < 0) {
            throw new VolumeException("INVALID_CAPACITY", "Negative capacity request");
        }
        long used = usedBytes(volume.volumeId());
        if (used < 0) {
            throw new VolumeException("VOLUME_UNKNOWN", "Volume is not active: " + volume.volumeId());
        }
        long projected;
        try {
            projected = Math.addExact(used, additionalBytes);
        } catch (ArithmeticException overflow) {
            throw new VolumeException("CAPACITY_OVERFLOW", "Capacity accounting overflow");
        }
        if (projected > volume.effectiveQuotaBytes() || projected > volume.capacityBytes()) {
            throw new VolumeException("CAPACITY_EXCEEDED",
                    "Volume capacity exhausted: " + volume.volumeId());
        }
        long backendUsed = backend.quota().usedBytes();
        if (backendUsed > backend.quota().quotaBytes() - projected) {
            throw new VolumeException("CAPACITY_EXCEEDED",
                    "Backing storage quota exhausted");
        }
    }

    /** Deletes all content records under a volume namespace (best-effort, bounded pages). */
    public void deleteNamespace(VolumeId volumeId) {
        String prefix = "volumes/" + volumeId.value(); // list prefix must not end with "/"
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
                    // best-effort namespace cleanup during removal/reconcile
                }
                after = metadata.id();
            }
            if (page.size() < MAX_LIST_RECORDS) {
                break;
            }
        }
    }

    private VolumeCatalogStorage.CatalogStoreResult storeCatalog(VolumeCatalog catalog, long expectedGeneration) {
        return storage.store(catalog, expectedGeneration);
    }

    private static byte[] markerPayload(VolumeId volumeId, VolumeKind kind) {
        return (volumeId.value() + "|" + kind.name()).getBytes(StandardCharsets.UTF_8);
    }

    static String sha256Hex(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }
}
