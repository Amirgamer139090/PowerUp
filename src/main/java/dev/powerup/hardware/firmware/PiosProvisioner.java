package dev.powerup.hardware.firmware;

import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * Provisions the default PIOS firmware image.
 *
 * <p>PIOS is a real Power Up! guest program stored as a source resource.
 * This class compiles the PIOS source through the canonical pipeline
 * (Lexer → Parser → Compiler → PBC → Verifier) and packages it as a
 * {@link FirmwareImage} suitable for OS-1 firmware storage.
 *
 * <p>Provisioning is idempotent: the same PIOS source always produces
 * the same image ID and content hash.
 */
public final class PiosProvisioner {
    public static final String PIOS_IMAGE_ID = "pios-default-1.0.0";
    public static final SemanticVersion PIOS_VERSION = SemanticVersion.of(1, 0, 0);
    public static final String PIOS_SOURCE_RESOURCE = "/dev/powerup/firmware/pios.pu";

    private PiosProvisioner() {
    }

    /**
     * Compiles the PIOS source and returns the resulting PBC module.
     * Throws FirmwareException if compilation or verification fails.
     */
    public static PbcModule compilePios() {
        String source = loadPiosSource();
        VmExecutionProfile profile = VmExecutionProfile.defaults();
        SourceCompilationResult result = SourceCompiler.compile(source, PIOS_IMAGE_ID, profile);
        if (!result.success()) {
            throw new FirmwareException("PIOS_COMPILATION_FAILED",
                    "PIOS source compilation failed: " + result.diagnostics());
        }
        PbcModule module = result.module();
        if (module == null) {
            throw new FirmwareException("PIOS_COMPILATION_FAILED",
                    "PIOS compilation produced no module");
        }
        return module;
    }

    /**
     * Compiles the PIOS source and returns the PBC-encoded bytes.
     */
    public static byte[] compilePiosToBytes() {
        String source = loadPiosSource();
        VmExecutionProfile profile = VmExecutionProfile.defaults();
        SourceCompilationResult result = SourceCompiler.compile(source, PIOS_IMAGE_ID, profile);
        if (!result.success()) {
            throw new FirmwareException("PIOS_COMPILATION_FAILED",
                    "PIOS source compilation failed: " + result.diagnostics());
        }
        byte[] pbc = result.pbc();
        if (pbc == null) {
            throw new FirmwareException("PIOS_COMPILATION_FAILED",
                    "PIOS compilation produced no PBC bytes");
        }
        return pbc;
    }

    /**
     * Creates a default PIOS firmware image.
     * The content is the PBC-encoded PIOS module.
     */
    public static FirmwareImage createDefaultImage() {
        byte[] content = compilePiosToBytes();
        return FirmwareImage.create(
                FirmwareImageId.of(PIOS_IMAGE_ID),
                FirmwareFamily.PIOS,
                PIOS_VERSION,
                FirmwareLimits.FORMAT_VERSION,
                FirmwareImageRole.PRIMARY,
                FirmwareCompatibilityRequirements.none(),
                content
        );
    }

    /**
     * Provisions PIOS into firmware storage if no primary image exists.
     * Idempotent: does nothing if a valid primary image is already installed.
     * Never overwrites a custom image or the recovery image.
     *
     * @return true if PIOS was provisioned, false if a primary image already exists
     */
    public static boolean provisionIfNeeded(FirmwareStorage storage,
                                             dev.powerup.hardware.desktop.DesktopComputer computer,
                                             java.util.UUID requesterId) {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requesterId, "requesterId");

        // Check if a primary image already exists
        FirmwareStorageInspection inspection = storage.inspect(requesterId);
        boolean hasPrimary = inspection.activePrimary().isPresent()
                || inspection.images().stream().anyMatch(img ->
                        img.installation().role() == FirmwareImageRole.PRIMARY
                                && img.integrityStatus() == FirmwareIntegrityStatus.VERIFIED);
        if (hasPrimary) {
            return false; // Already provisioned — do not overwrite
        }

        FirmwareImage image = createDefaultImage();
        storage.installPrimary(image, computer, Optional.of("PIOS Default"), requesterId);
        return true;
    }

    private static String loadPiosSource() {
        try (InputStream in = PiosProvisioner.class.getResourceAsStream(PIOS_SOURCE_RESOURCE)) {
            if (in == null) {
                throw new FirmwareException("PIOS_RESOURCE_MISSING",
                        "PIOS source resource not found: " + PIOS_SOURCE_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new FirmwareException("PIOS_RESOURCE_READ_FAILED",
                    "Could not read PIOS source resource: " + e.getMessage());
        }
    }
}
