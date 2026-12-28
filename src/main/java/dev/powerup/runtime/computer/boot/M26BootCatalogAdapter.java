package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.computer.os.OsInstallationManager;
import dev.powerup.runtime.computer.os.OsPackage;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Explicit M26 coexistence boundary. M26's single-active-OS contract
 * ({@code ComputerOperatingSystem}, {@code OsBootloader}, {@code OsState}) and its
 * persisted records are unchanged; this adapter only derives a read-only,
 * metadata-level {@link BootCatalog} view of the currently installed M26 package.
 *
 * <p>M26 packages have one implicit entrypoint PBC and no kernel split, so the
 * derived entry carries explicit marker constants rather than fabricated
 * entry-point names. The view is coexistence metadata only: it is not an
 * executable handoff, and no M26 record is migrated or reinterpreted. Real volume
 * identities belong to OS-5.
 */
public final class M26BootCatalogAdapter {
    /** Logical volume reference for the M26 single-active-OS slot (not a path). */
    public static final String M26_VOLUME_ID = "m26-single-active-os";
    /** Marker for the M26 implicit whole-module entrypoint (not a function name). */
    public static final String M26_LOADER_ENTRY_MARKER = "m26:entrypoint";
    /** Marker because M26 has no separate kernel entry. */
    public static final String M26_KERNEL_ENTRY_MARKER = "m26:none";

    private M26BootCatalogAdapter() {
    }

    /**
     * Derives a single-entry catalog view of the installed M26 package, or empty
     * when no OS is installed or the M26 osId is not representable as a
     * {@link BootEntryId}. Never writes to or migrates M26 storage.
     */
    public static Optional<BootCatalog> deriveCatalog(OsInstallationManager installations,
                                                      BootVolumeBinding binding) {
        Objects.requireNonNull(installations, "installations");
        Objects.requireNonNull(binding, "binding");
        Optional<OsPackage> installed = installations.installed();
        if (installed.isEmpty()) {
            return Optional.empty();
        }
        OsPackage pkg = installed.orElseThrow();
        String osId = pkg.manifest().osId();
        final BootEntryId entryId;
        try {
            entryId = BootEntryId.of(osId);
        } catch (IllegalArgumentException error) {
            return Optional.empty(); // not representable; no fabricated identity
        }
        var version = pkg.manifest().version();
        BootEntry entry;
        try {
            entry = new BootEntry(
                    entryId,
                    osId,
                    SemanticVersion.of(version.major(), version.minor(), version.patch()),
                    M26_VOLUME_ID,
                    M26_LOADER_ENTRY_MARKER,
                    M26_KERNEL_ENTRY_MARKER,
                    0,          // priority
                    true,       // the single active M26 OS is the default entry
                    0,          // no logical timeout
                    Set.of(),   // no platform restriction declared by M26
                    Set.of(),   // no architecture restriction declared by M26
                    0,          // no minimum RAM declared by M26
                    0,          // no minimum storage declared by M26
                    Set.of(),   // no capabilities declared by M26
                    false,      // not a recovery entry
                    BootRecoveryFallback.NONE,
                    BootloaderProvisioner.sha256Hex(pkg.entrypointPbc()),
                    1);         // revision
        } catch (IllegalArgumentException error) {
            return Optional.empty();
        }
        return Optional.of(new BootCatalog(1, List.of(entry)));
    }
}
