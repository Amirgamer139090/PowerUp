package dev.powerup.runtime.computer.boot;

import java.util.Optional;

/**
 * Host-provided resolver for OS loader content bytes. OS-3 validates loader PBC
 * integrity, decode, verification, and entry-point identity when content is
 * resolvable; volume routing itself belongs to OS-5. An empty result means the
 * referenced OS image is not available.
 */
@FunctionalInterface
public interface BootContentSource {
    Optional<byte[]> loaderContent(BootEntry entry);
}
