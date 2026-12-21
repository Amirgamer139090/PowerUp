package dev.powerup.compiler;

import dev.powerup.language.BuiltinRegistry;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.Objects;

public record CompilerOptions(BuiltinRegistry builtinRegistry, PbcVerificationProfile verificationProfile,
                              int recursionLimit) {
    public CompilerOptions {
        builtinRegistry = Objects.requireNonNull(builtinRegistry, "builtinRegistry");
        verificationProfile = Objects.requireNonNull(verificationProfile, "verificationProfile");
        if (recursionLimit < 1 || recursionLimit > 64) {
            throw new IllegalArgumentException("recursionLimit must be between 1 and 64");
        }
    }

    public static CompilerOptions defaults() {
        return new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64);
    }
}
