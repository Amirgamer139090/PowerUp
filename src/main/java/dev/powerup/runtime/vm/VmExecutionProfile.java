package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.Objects;

public record VmExecutionProfile(PbcVerificationProfile verificationProfile, long maxInstructions,
                                 int maxCallDepth, int maxOperandStack, long maxMemoryBytes,
                                 long maxCollectionElements, int maxCallArguments, int maxTasks,
                                 int maxSuspendedTasks, int maxRunnableTasks, int maxTaskWaiters,
                                 long maxInstructionsPerTask, long instructionsPerQuantum) {
    public VmExecutionProfile {
        verificationProfile = Objects.requireNonNull(verificationProfile, "verificationProfile");
        if (maxInstructions < 0 || maxCallDepth < 0 || maxOperandStack < 0 || maxMemoryBytes < 0
                || maxCollectionElements < 0 || maxCallArguments < 0 || maxTasks < 0 || maxSuspendedTasks < 0
                || maxRunnableTasks < 0 || maxTaskWaiters < 0 || maxInstructionsPerTask < 0
                || instructionsPerQuantum <= 0) {
            throw new IllegalArgumentException("VM limits must be non-negative and the quantum must be positive");
        }
    }

    public VmExecutionProfile(PbcVerificationProfile verificationProfile, long maxInstructions,
                              int maxCallDepth, int maxOperandStack, long maxMemoryBytes,
                              long maxCollectionElements, int maxCallArguments) {
        this(verificationProfile, maxInstructions, maxCallDepth, maxOperandStack, maxMemoryBytes,
                maxCollectionElements, maxCallArguments, VmAsyncRuntime.MAX_TASKS,
                VmAsyncRuntime.MAX_SUSPENDED_TASKS, VmAsyncRuntime.MAX_RUNNABLE_TASKS,
                VmAsyncRuntime.MAX_WAITERS, 100_000, VmAsyncRuntime.INSTRUCTIONS_PER_QUANTUM);
    }

    public static VmExecutionProfile defaults() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                4_194_304, 1_000_000, 64);
    }
}
