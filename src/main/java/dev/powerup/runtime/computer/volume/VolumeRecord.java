package dev.powerup.runtime.computer.volume;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Bounded logical volume record (ADR-F). A volume is persistent storage policy over an actual
 * {@code StorageBackend} instance — never a new physical device. The record carries stable identity,
 * owning computer and owner authorization metadata, backing storage identity (optional device component
 * id), capacity/quota, mount path, access policy, bootability, monotonic sequence, content hash, and
 * lifecycle state. A record never grants access by itself; {@link VolumeAccessController} enforces policy.
 *
 * @param volumeId        stable volume identity
 * @param kind            system/data/recovery role
 * @param computerId      owning computer identity
 * @param ownerId         owning user identity (authorization metadata)
 * @param deviceComponentId optional backing device component identity; empty means the host-provided
 *                         backend itself is the backing store (no fabricated hardware)
 * @param filesystemVersion format/version metadata of the volume content layout
 * @param capacityBytes   hard capacity ceiling; must not exceed the backing device capacity
 * @param quotaBytes      writable byte budget within capacity (0 = capacity)
 * @param mountPath       normalized absolute mount namespace (logical, not a physical path)
 * @param readOnly        volume-level read-only flag
 * @param bootable        whether the volume may host bootable OS installations
 * @param ownerPolicy     bounded owner authorization policy label
 * @param sequence        monotonic allocation sequence (never reused within a catalog)
 * @param contentHash     SHA-256 hex of the volume's committed metadata content
 * @param state           lifecycle state
 */
public record VolumeRecord(VolumeId volumeId, VolumeKind kind, UUID computerId, UUID ownerId,
                           Optional<String> deviceComponentId, int filesystemVersion,
                           long capacityBytes, long quotaBytes, String mountPath, boolean readOnly,
                           boolean bootable, String ownerPolicy, long sequence, String contentHash,
                           VolumeState state) {
    public static final int FILESYSTEM_VERSION = 1;
    public static final int MAX_MOUNT_PATH_CHARS = 160;
    public static final int MAX_OWNER_POLICY_CHARS = 64;
    public static final int MAX_DEVICE_COMPONENT_ID_CHARS = 128;

    public VolumeRecord {
        Objects.requireNonNull(volumeId, "volumeId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(deviceComponentId, "deviceComponentId");
        Objects.requireNonNull(mountPath, "mountPath");
        Objects.requireNonNull(ownerPolicy, "ownerPolicy");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(state, "state");
        if (filesystemVersion != FILESYSTEM_VERSION) {
            throw new IllegalArgumentException("Unsupported volume filesystem version");
        }
        if (capacityBytes <= 0) {
            throw new IllegalArgumentException("Volume capacity must be positive");
        }
        if (quotaBytes < 0 || quotaBytes > capacityBytes) {
            throw new IllegalArgumentException("Volume quota out of bounds");
        }
        if (mountPath.isEmpty() || mountPath.length() > MAX_MOUNT_PATH_CHARS
                || !mountPath.startsWith("/") || mountPath.contains("..") || mountPath.contains("//")) {
            throw new IllegalArgumentException("Invalid volume mount path");
        }
        if (ownerPolicy.isEmpty() || ownerPolicy.length() > MAX_OWNER_POLICY_CHARS) {
            throw new IllegalArgumentException("Invalid owner policy");
        }
        if (contentHash.length() != 64 || !contentHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid volume content hash");
        }
        if (sequence < 0) {
            throw new IllegalArgumentException("Volume sequence must be non-negative");
        }
        if (deviceComponentId.isPresent()
                && (deviceComponentId.orElseThrow().isEmpty()
                || deviceComponentId.orElseThrow().length() > MAX_DEVICE_COMPONENT_ID_CHARS)) {
            throw new IllegalArgumentException("Invalid device component id");
        }
    }

    /** Effective writable byte budget: quotaBytes when positive, otherwise capacityBytes. */
    public long effectiveQuotaBytes() {
        return quotaBytes == 0 ? capacityBytes : quotaBytes;
    }

    /** Storage namespace of this volume's content inside its backing backend. */
    public String contentNamespace() {
        return "data/volumes/" + volumeId.value() + "/";
    }

    public VolumeRecord withState(VolumeState newState) {
        return new VolumeRecord(volumeId, kind, computerId, ownerId, deviceComponentId, filesystemVersion,
                capacityBytes, quotaBytes, mountPath, readOnly, bootable, ownerPolicy, sequence,
                contentHash, newState);
    }
}
