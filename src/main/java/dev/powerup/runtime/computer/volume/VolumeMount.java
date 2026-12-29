package dev.powerup.runtime.computer.volume;

import java.util.Objects;
import java.util.UUID;

/**
 * Host-issued volume mount. Binds a volume identity to a computer and owner authorization context,
 * a mount namespace, an access mode, the catalog generation at mount time (stale-reference
 * protection), and a lifecycle state. A mount grants no access after unmount, invalidation, volume
 * removal, or catalog generation change.
 */
public record VolumeMount(VolumeId volumeId, UUID computerId, UUID ownerId, String mountPath,
                          VolumeAccessMode accessMode, long generation, MountState state) {
    public VolumeMount {
        Objects.requireNonNull(volumeId, "volumeId");
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(mountPath, "mountPath");
        Objects.requireNonNull(accessMode, "accessMode");
        Objects.requireNonNull(state, "state");
        if (generation < 0) {
            throw new IllegalArgumentException("Mount generation must be non-negative");
        }
    }

    public VolumeMount withState(MountState newState) {
        return new VolumeMount(volumeId, computerId, ownerId, mountPath, accessMode, generation, newState);
    }

    public boolean isActive() {
        return state == MountState.MOUNTED;
    }
}
