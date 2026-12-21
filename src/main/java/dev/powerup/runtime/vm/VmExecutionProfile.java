package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.Objects;

public record VmExecutionProfile(PbcVerificationProfile verificationProfile, long maxInstructions,
                                 int maxCallDepth, int maxOperandStack, long maxMemoryBytes,
                                 long maxCollectionElements, int maxCallArguments) {
    public VmExecutionProfile {
        verificationProfile = Objects.requireNonNull(verificationProfile, "verificationProfile");
        if (maxInstructions < 0 || maxCallDepth < 0 || maxOperandStack < 0 || maxMemoryBytes < 0
                || maxCollectionElements < 0 || maxCallArguments < 0) {
            throw new IllegalArgumentException("VM limits must be non-negative");
        }
    }

    public static VmExecutionProfile defaults() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                4_194_304, 1_000_000, 64);
    }
}
