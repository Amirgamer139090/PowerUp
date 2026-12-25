package dev.powerup.compiler;

import dev.powerup.language.BuiltinRegistry;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.Objects;

/**
 * Compiler options.
 *
 * <p>{@code sourceMaps} controls whether a deterministic source-map optional section is emitted
 * into the PBC module. It defaults to {@code false} so existing compilation output, fingerprints,
 * and release artifacts are byte-for-byte unchanged; debug and development builds opt in with
 * {@link #defaultsWithSourceMaps(String)} or the canonical constructor. {@code sourceId}
 * identifies the compiled source or module in every emitted span.</p>
 */
public record CompilerOptions(BuiltinRegistry builtinRegistry, PbcVerificationProfile verificationProfile,
                              int recursionLimit, boolean sourceMaps, String sourceId) {
    public CompilerOptions {
        builtinRegistry = Objects.requireNonNull(builtinRegistry, "builtinRegistry");
        verificationProfile = Objects.requireNonNull(verificationProfile, "verificationProfile");
        if (recursionLimit < 1 || recursionLimit > 64) {
            throw new IllegalArgumentException("recursionLimit must be between 1 and 64");
        }
        sourceId = Objects.requireNonNull(sourceId, "sourceId");
        if (sourceId.isBlank()) {
            throw new IllegalArgumentException("sourceId must not be blank");
        }
    }

    /** Compatible constructor: source maps disabled, matching pre-Stage-12 behavior. */
    public CompilerOptions(BuiltinRegistry builtinRegistry, PbcVerificationProfile verificationProfile,
                           int recursionLimit) {
        this(builtinRegistry, verificationProfile, recursionLimit, false, "<module>");
    }

    public static CompilerOptions defaults() {
        return new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64);
    }

    /** Debug/development options that emit source-map metadata for the given source identity. */
    public static CompilerOptions defaultsWithSourceMaps(String sourceId) {
        return new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64,
                true, sourceId);
    }
}
