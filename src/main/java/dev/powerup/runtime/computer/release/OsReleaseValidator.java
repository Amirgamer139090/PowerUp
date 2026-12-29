package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.kernel.KernelAbi;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Host-side OS release validation. Re-checks every package-declared claim against the authoritative
 * host hardware profile and the canonical runtime: target platform family and architecture
 * compatibility, required kernel ABI version (must equal {@link KernelAbi#ABI_VERSION}), required
 * capabilities (must be a subset of the host capabilities — package metadata never grants
 * capabilities), minimum RAM/storage requirements, and canonical PBC decode + verification of every
 * executable (`.pbc`) entry, including the required loader and kernel entry files. The kernel entry
 * module must declare the canonical `kernel_main` entry point. Integrity hashes establish content
 * integrity only, never publisher authenticity.
 */
public final class OsReleaseValidator {
    public static final String KERNEL_MAIN_ENTRY = "kernel_main";

    private OsReleaseValidator() {
    }

    /** Validation outcome with bounded diagnostics; empty diagnostics mean valid. */
    public record ValidationResult(boolean valid, List<String> diagnostics) {
        public ValidationResult {
            diagnostics = List.copyOf(diagnostics);
        }

        static ValidationResult success() {
            return new ValidationResult(true, List.of());
        }

        static ValidationResult failure(List<String> diagnostics) {
            return new ValidationResult(false, diagnostics);
        }
    }

    /** Validates a package against the host hardware profile and kernel ABI. */
    public static ValidationResult validate(OsReleasePackage pkg, BootHardwareView hardware) {
        Objects.requireNonNull(pkg, "pkg");
        Objects.requireNonNull(hardware, "hardware");
        List<String> diagnostics = new ArrayList<>();
        OsReleaseMetadata metadata = pkg.metadata();
        if (!metadata.targetFamilies().isEmpty()
                && !metadata.targetFamilies().contains(hardware.platformFamily())) {
            diagnostics.add("PLATFORM_INCOMPATIBLE: target families do not include " + hardware.platformFamily());
        }
        if (!metadata.architectures().isEmpty()
                && !metadata.architectures().contains(hardware.architecture())) {
            diagnostics.add("ARCHITECTURE_INCOMPATIBLE: architectures do not include " + hardware.architecture());
        }
        if (metadata.requiredKernelAbiVersion() != KernelAbi.ABI_VERSION) {
            diagnostics.add("ABI_INCOMPATIBLE: requires kernel ABI " + metadata.requiredKernelAbiVersion()
                    + " but host provides " + KernelAbi.ABI_VERSION);
        }
        Set<String> hostCapabilities = hardware.capabilities();
        for (String capability : metadata.requiredCapabilities()) {
            if (!hostCapabilities.contains(capability)) {
                diagnostics.add("CAPABILITY_DENIED: host does not provide capability " + capability);
            }
        }
        if (metadata.minRamBytes() > hardware.ramBytes()) {
            diagnostics.add("RAM_REQUIREMENT_UNMET: requires " + metadata.minRamBytes()
                    + " bytes but host has " + hardware.ramBytes());
        }
        if (metadata.minStorageBytes() > hardware.storageBytes()) {
            diagnostics.add("STORAGE_REQUIREMENT_UNMET: requires " + metadata.minStorageBytes()
                    + " bytes but host has " + hardware.storageBytes());
        }
        for (var entry : pkg.files()) {
            if (!entry.path().endsWith(".pbc")) {
                continue;
            }
            PbcDecodingResult decoded = PbcCodec.decode(entry.content(), PbcVerificationProfile.defaults());
            if (!decoded.isSuccess()) {
                diagnostics.add("INVALID_PBC: " + entry.path() + " failed canonical decoding");
                continue;
            }
            if (!PbcVerifier.verify(decoded.moduleOrThrow(), PbcVerificationProfile.defaults()).isValid()) {
                diagnostics.add("INVALID_PBC: " + entry.path() + " failed canonical verification");
                continue;
            }
            if (entry.path().equals(OsReleasePackage.KERNEL_ENTRY_FILE)
                    && !hasFunction(decoded.moduleOrThrow(), KERNEL_MAIN_ENTRY)) {
                diagnostics.add("MISSING_ENTRYPOINT: kernel.pbc does not declare " + KERNEL_MAIN_ENTRY);
            }
        }
        return diagnostics.isEmpty() ? ValidationResult.success() : ValidationResult.failure(diagnostics);
    }

    /** Validates or throws {@link OsReleaseException}. */
    public static void requireValid(OsReleasePackage pkg, BootHardwareView hardware) {
        ValidationResult result = validate(pkg, hardware);
        if (!result.valid()) {
            throw new OsReleaseException("PACKAGE_INVALID", result.diagnostics().get(0));
        }
    }

    private static boolean hasFunction(PbcModule module, String name) {
        for (PbcModule.Function function : module.functions()) {
            long nameIndex = function.nameIndex();
            if (nameIndex >= 0 && nameIndex < module.names().size()) {
                String functionName = new String(module.names().get((int) nameIndex).utf8(),
                        StandardCharsets.UTF_8);
                if (functionName.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }
}
