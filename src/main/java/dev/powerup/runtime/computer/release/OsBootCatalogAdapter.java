package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.boot.BootCatalog;
import dev.powerup.runtime.computer.boot.BootContentSource;
import dev.powerup.runtime.computer.boot.BootEntry;
import dev.powerup.runtime.computer.boot.BootEntryId;
import dev.powerup.runtime.computer.boot.BootRecoveryFallback;
import dev.powerup.runtime.computer.boot.BootVolumeBinding;
import dev.powerup.runtime.computer.volume.VolumeManager;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * OS-5 boot integration adapter (mirrors the explicit M26 coexistence boundary pattern). Derives a
 * read-only {@link BootCatalog} view from COMMITTED OS-5 installations and a {@link BootContentSource}
 * that serves loader content from installed volume content. It never writes to boot or volume
 * storage, never creates a second bootloader, and never fabricates entries:
 * <ul>
 *   <li>only COMMITTED installations on active volumes bound to the given computer and owner appear;</li>
 *   <li>installations with missing or unreadable loader content are skipped, so boot metadata never
 *       points to incomplete installations;</li>
 *   <li>entries whose identity is not representable as a {@link BootEntryId} are skipped rather than
 *       fabricated;</li>
 *   <li>the selected installation is the default entry; selection changes only through
 *       {@link OsPackageManager#select}.</li>
 * </ul>
 * Boot handoff revalidation continues to use the existing {@code BootHandoff} contract against this
 * derived catalog and content source.
 */
public final class OsBootCatalogAdapter {
    /** Derived boot view: the catalog plus the content source serving loader content. */
    public record DerivedBootView(BootCatalog catalog, BootContentSource contentSource) {
        public DerivedBootView {
            Objects.requireNonNull(catalog, "catalog");
            Objects.requireNonNull(contentSource, "contentSource");
        }
    }

    private OsBootCatalogAdapter() {
    }

    public static DerivedBootView derive(OsPackageManager manager, VolumeManager volumes,
                                         BootVolumeBinding binding) {
        Objects.requireNonNull(manager, "manager");
        Objects.requireNonNull(volumes, "volumes");
        Objects.requireNonNull(binding, "binding");
        InstallationCatalog catalog = manager.catalog();
        Optional<InstalledOsPackage> selected = manager.selected();
        List<BootEntry> entries = new ArrayList<>();
        Map<BootEntryId, InstalledOsPackage> byEntryId = new HashMap<>();
        for (InstalledOsPackage installation : catalog.committed()) {
            if (!installation.computerId().equals(binding.computerId())
                    || !installation.ownerId().equals(binding.ownerId())) {
                continue; // cross-computer or cross-owner installation: never exposed
            }
            if (volumes.volume(installation.volumeId()).isEmpty()) {
                continue; // volume removed or inactive: no boot metadata for it
            }
            Optional<byte[]> loader = manager.readContent(installation, OsReleasePackage.LOADER_ENTRY_FILE);
            if (loader.isEmpty()) {
                continue; // incomplete installation: never produce a dangling boot entry
            }
            final BootEntryId entryId;
            try {
                entryId = BootEntryId.of(installation.osId() + "-"
                        + installation.version().major() + "." + installation.version().minor()
                        + "." + installation.version().patch());
            } catch (IllegalArgumentException error) {
                continue; // not representable; no fabricated identity
            }
            final BootEntry entry;
            try {
                entry = new BootEntry(entryId, installation.osId(), installation.version(),
                        installation.volumeId().value(), installation.loaderEntry(),
                        installation.kernelEntry(), installation.priority(),
                        selected.filter(s -> s.installationId().equals(installation.installationId())).isPresent(),
                        0, installation.targetFamilies(), installation.architectures(),
                        installation.minRamBytes(), installation.minStorageBytes(),
                        installation.requiredCapabilities(), false, BootRecoveryFallback.NONE,
                        sha256Hex(loader.orElseThrow()), installation.generation());
            } catch (IllegalArgumentException error) {
                continue;
            }
            entries.add(entry);
            byEntryId.put(entryId, installation);
        }
        BootCatalog bootCatalog = new BootCatalog(catalog.generation(), entries);
        BootContentSource contentSource = entry -> {
            InstalledOsPackage installation = byEntryId.get(entry.id());
            if (installation == null) {
                return Optional.empty();
            }
            return manager.readContent(installation, OsReleasePackage.LOADER_ENTRY_FILE);
        };
        return new DerivedBootView(bootCatalog, contentSource);
    }

    private static String sha256Hex(byte[] data) {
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
