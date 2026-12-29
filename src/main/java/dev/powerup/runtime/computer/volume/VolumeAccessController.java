package dev.powerup.runtime.computer.volume;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Host-side volume mount and access contract. Enforces, for every operation:
 * <ul>
 *   <li>no cross-computer volume access and no unauthorized owner access;</li>
 *   <li>no path traversal or namespace escape (canonical {@link StorageIdentifier} validation);</li>
 *   <li>no implicit access to unmounted volumes and no access after unmount/invalidation;</li>
 *   <li>no stale mount use after the volume catalog generation changes or the volume is removed;</li>
 *   <li>no write access through read-only mounts or read-only volumes;</li>
 *   <li>capacity enforcement through {@link VolumeManager} before writes.</li>
 * </ul>
 * This is a minimal secure volume abstraction over existing storage facilities — not a POSIX
 * filesystem and not a general-purpose filesystem driver.
 */
public final class VolumeAccessController {
    private final VolumeManager volumes;
    private final StorageBackend backend;
    private final Map<VolumeId, VolumeMount> mounts = new HashMap<>();

    public VolumeAccessController(VolumeManager volumes, StorageBackend backend) {
        this.volumes = Objects.requireNonNull(volumes, "volumes");
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    /**
     * Mounts an active volume for an authorized computer and owner. A read-only volume can only be
     * mounted read-only. The mount captures the current catalog generation for stale-reference
     * protection. One active mount per volume per controller; mounting again replaces the previous
     * mount only after it was unmounted.
     */
    public VolumeMount mount(VolumeId volumeId, UUID computerId, UUID ownerId,
                             VolumeAccessMode requestedMode) {
        Objects.requireNonNull(volumeId, "volumeId");
        VolumeRecord record = volumes.volume(volumeId)
                .orElseThrow(() -> new VolumeException("VOLUME_UNKNOWN", "Volume is not active"));
        if (!record.computerId().equals(computerId)) {
            throw new VolumeException("CROSS_COMPUTER_DENIED", "Volume belongs to another computer");
        }
        if (!record.ownerId().equals(ownerId)) {
            throw new VolumeException("OWNER_DENIED", "Owner is not authorized for this volume");
        }
        VolumeAccessMode mode = requestedMode;
        if (record.readOnly()) {
            if (mode == VolumeAccessMode.READ_WRITE) {
                throw new VolumeException("READ_ONLY_VOLUME", "Volume is read-only");
            }
            mode = VolumeAccessMode.READ_ONLY;
        }
        VolumeMount existing = mounts.get(volumeId);
        if (existing != null && existing.isActive()) {
            throw new VolumeException("ALREADY_MOUNTED", "Volume is already mounted");
        }
        VolumeMount mount = new VolumeMount(volumeId, computerId, ownerId, record.mountPath(), mode,
                volumes.catalog().generation(), MountState.MOUNTED);
        mounts.put(volumeId, mount);
        return mount;
    }

    /** Unmounts an active mount; subsequent access is rejected. */
    public VolumeMount unmount(VolumeMount mount) {
        requireMount(mount);
        VolumeMount unmounted = mount.withState(MountState.UNMOUNTED);
        mounts.put(mount.volumeId(), unmounted);
        return unmounted;
    }

    /** Invalidates all active mounts (for example after a catalog reset or hardware change). */
    public void invalidateAll() {
        for (Map.Entry<VolumeId, VolumeMount> entry : mounts.entrySet()) {
            if (entry.getValue().isActive()) {
                mounts.put(entry.getKey(), entry.getValue().withState(MountState.INVALIDATED));
            }
        }
    }

    public Optional<VolumeMount> mountOf(VolumeId volumeId) {
        return Optional.ofNullable(mounts.get(volumeId)).filter(VolumeMount::isActive);
    }

    /** Reads a file inside a mounted volume namespace. */
    public byte[] read(VolumeMount mount, String relativePath) {
        StorageIdentifier id = authorize(mount, relativePath);
        try {
            return backend.read(id);
        } catch (RuntimeException error) {
            throw new VolumeException("READ_FAILED", "Volume read failed: " + error.getMessage());
        }
    }

    public boolean exists(VolumeMount mount, String relativePath) {
        StorageIdentifier id = authorize(mount, relativePath);
        return backend.exists(id);
    }

    /** Writes a file inside a mounted volume namespace. Read-only mounts and volumes are rejected. */
    public void write(VolumeMount mount, String relativePath, byte[] payload) {
        StorageIdentifier id = authorize(mount, relativePath);
        if (mount.accessMode() != VolumeAccessMode.READ_WRITE) {
            throw new VolumeException("READ_ONLY_MOUNT", "Mount is read-only");
        }
        VolumeRecord record = volumes.volume(mount.volumeId())
                .orElseThrow(() -> new VolumeException("VOLUME_UNKNOWN", "Volume is not active"));
        if (record.readOnly()) {
            throw new VolumeException("READ_ONLY_VOLUME", "Volume is read-only");
        }
        volumes.checkCapacity(record, payload.length);
        try {
            if (backend.exists(id)) {
                long expected = backend.metadata(id).generation();
                backend.atomicReplace(id, payload, expected);
            } else {
                backend.write(id, payload);
            }
        } catch (RuntimeException error) {
            throw new VolumeException("WRITE_FAILED", "Volume write failed: " + error.getMessage());
        }
    }

    /** Deletes a file inside a mounted volume namespace (read-write mounts only). */
    public void delete(VolumeMount mount, String relativePath) {
        StorageIdentifier id = authorize(mount, relativePath);
        if (mount.accessMode() != VolumeAccessMode.READ_WRITE) {
            throw new VolumeException("READ_ONLY_MOUNT", "Mount is read-only");
        }
        backend.delete(id);
    }

    /** Lists file metadata inside a mounted volume namespace prefix. */
    public java.util.List<dev.powerup.runtime.storage.StorageMetadata> list(VolumeMount mount,
                                                                            String prefix) {
        authorize(mount, prefix.isEmpty() ? "placeholder" : prefix);
        String fullPrefix = ("volumes/" + mount.volumeId().value() + "/" + prefix).replaceAll("/+$", "");
        return backend.list("data", fullPrefix, null, 256);
    }

    private StorageIdentifier authorize(VolumeMount mount, String relativePath) {
        requireMount(mount);
        VolumeRecord record = volumes.volume(mount.volumeId())
                .orElseThrow(() -> new VolumeException("VOLUME_UNKNOWN", "Volume is not active"));
        if (!record.computerId().equals(mount.computerId()) || !record.ownerId().equals(mount.ownerId())) {
            throw new VolumeException("AUTHORIZATION_CHANGED", "Mount authorization no longer matches");
        }
        long currentGeneration = volumes.catalog().generation();
        if (mount.generation() != currentGeneration) {
            throw new VolumeException("STALE_MOUNT",
                    "Mount is stale after a volume catalog generation change");
        }
        final StorageIdentifier id;
        try {
            // Canonical confinement: StorageIdentifier rejects absolute paths, ".." segments,
            // invalid segment characters, and overlong paths.
            id = StorageIdentifier.of("data",
                    "volumes/" + mount.volumeId().value() + "/" + relativePath);
        } catch (IllegalArgumentException error) {
            throw new VolumeException("PATH_REJECTED", "Path escapes the mounted namespace: "
                    + error.getMessage());
        }
        return id;
    }

    private void requireMount(VolumeMount mount) {
        Objects.requireNonNull(mount, "mount");
        VolumeMount current = mounts.get(mount.volumeId());
        if (current == null || !current.isActive() || !current.equals(mount)) {
            throw new VolumeException("MOUNT_INACTIVE", "Mount is not active");
        }
    }
}
