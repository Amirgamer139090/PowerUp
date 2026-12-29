package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.computer.boot.BootException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Provisions the real Power Up! guest kernel. The source resource is compiled
 * through the canonical {@link SourceCompiler} pipeline using the restricted
 * kernel execution profile, then decode-verified before use.
 */
public final class KernelProvisioner {
    public static final String KERNEL_ID = "powerup-kernel-1.0.0";
    public static final String KERNEL_VERSION = "1.0.0";
    public static final String KERNEL_SOURCE_RESOURCE = "/dev/powerup/os/kernel/kernel.pu";

    private KernelProvisioner() {
    }

    /** Compiles and verifies the guest kernel through the canonical pipeline. */
    public static KernelImage compile(KernelExecutionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        String source = loadSource();
        SourceCompilationResult result = SourceCompiler.compile(
                source, KERNEL_ID, profile.toVmExecutionProfile());
        if (!result.success() || result.pbc() == null) {
            throw new BootException("KERNEL_COMPILATION_FAILED",
                    "Kernel compilation failed: " + result.diagnostics());
        }
        // Verify the compiled PBC through the canonical decode/verify pipeline before
        // publishing the image. The image carries only the authoritative PBC bytes;
        // the module is decoded from these bytes at the execution boundary.
        PbcDecodingResult decoded = PbcCodec.decode(result.pbc(), PbcVerificationProfile.defaults());
        if (!decoded.isSuccess()
                || !PbcVerifier.verify(decoded.moduleOrThrow(), PbcVerificationProfile.defaults()).isValid()) {
            throw new BootException("KERNEL_PBC_INVALID", "Kernel PBC failed canonical verification");
        }
        return new KernelImage(KERNEL_ID, KERNEL_VERSION, sha256Hex(result.pbc()), result.pbc());
    }

    private static String loadSource() {
        try (InputStream in = KernelProvisioner.class.getResourceAsStream(KERNEL_SOURCE_RESOURCE)) {
            if (in == null) {
                throw new BootException("KERNEL_RESOURCE_MISSING",
                        "Kernel source resource not found: " + KERNEL_SOURCE_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new BootException("KERNEL_RESOURCE_READ_FAILED",
                    "Could not read kernel source: " + error.getMessage());
        }
    }

    static String sha256Hex(byte[] data) {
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
