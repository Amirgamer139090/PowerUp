package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.Optional;

/**
 * Host-provided resolver for authorized process modules. OS-4 does not implement
 * OS-5 package/volume routing; the host supplies validated, already-verified
 * modules by stable reference. An empty result means the module is not available.
 */
@FunctionalInterface
public interface KernelModuleSource {
    Optional<PbcModule> module(String moduleRef);
}
