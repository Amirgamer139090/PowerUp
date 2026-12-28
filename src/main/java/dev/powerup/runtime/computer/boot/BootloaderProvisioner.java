package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Provisions the real Power Up! guest bootloader. The source resource is compiled
 * through the canonical {@link SourceCompiler} pipeline (lexer → parser →
 * validator → resolver → compiler → PBC verifier → codec) using the restricted
 * bootloader execution profile, then decode-verified before use.
 */
public final class BootloaderProvisioner {
    public static final String BOOTLOADER_ID = "powerup-bootloader-1.0.0";
    public static final String BOOTLOADER_VERSION = "1.0.0";
    public static final String BOOTLOADER_SOURCE_RESOURCE = "/dev/powerup/boot/bootloader.pu";
    public static final String ENTRY_POINT = "boot_main";

    private BootloaderProvisioner() {
    }

    /** Compiles and verifies the guest bootloader through the canonical pipeline. */
    public static BootloaderImage compile(BootloaderExecutionProfile profile) {
        Objects.requireNonNull(profile, "profile");
        String source = loadSource();
        SourceCompilationResult result = SourceCompiler.compile(
                source, BOOTLOADER_ID, profile.toVmExecutionProfile());
        if (!result.success() || result.pbc() == null || result.module() == null) {
            throw new BootException("BOOTLOADER_COMPILATION_FAILED",
                    "Bootloader compilation failed: " + result.diagnostics());
        }
        PbcDecodingResult decoded = PbcCodec.decode(result.pbc(), PbcVerificationProfile.defaults());
        if (!decoded.isSuccess()) {
            throw new BootException("BOOTLOADER_PBC_INVALID",
                    "Bootloader PBC failed decode verification");
        }
        return new BootloaderImage(BOOTLOADER_ID, BOOTLOADER_VERSION, sha256Hex(result.pbc()),
                result.pbc(), decoded.moduleOrThrow());
    }

    private static String loadSource() {
        try (InputStream in = BootloaderProvisioner.class.getResourceAsStream(BOOTLOADER_SOURCE_RESOURCE)) {
            if (in == null) {
                throw new BootException("BOOTLOADER_RESOURCE_MISSING",
                        "Bootloader source resource not found: " + BOOTLOADER_SOURCE_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException error) {
            throw new BootException("BOOTLOADER_RESOURCE_READ_FAILED",
                    "Could not read bootloader source: " + error.getMessage());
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
