package dev.powerup.runtime.computer.boot;

import java.util.Objects;
import java.util.UUID;

/**
 * Smallest explicit, validated boot-volume binding for OS-3. It binds a boot
 * catalog to one computer and one owning user; the dedicated {@code StorageBackend}
 * instance is supplied by the host and is not invented here. OS-5 owns the full
 * volume catalog and multi-volume routing; no physical volume or path identity is
 * fabricated by this binding.
 */
public record BootVolumeBinding(UUID computerId, UUID ownerId) {
    public BootVolumeBinding {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(ownerId, "ownerId");
    }
}
