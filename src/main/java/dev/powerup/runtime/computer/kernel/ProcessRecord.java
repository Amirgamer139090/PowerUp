package dev.powerup.runtime.computer.kernel;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Stable process metadata. Only stable identities, program references, lifecycle
 * state, and bounded diagnostics are recorded — never live frames, stacks,
 * closures, VM objects, open handles, or Java references.
 */
public record ProcessRecord(ProcessId processId, String programRef, String entryPoint,
                            UUID computerId, UUID ownerId, ProcessState state,
                            long schedulerTaskId, List<String> diagnostics) {
    public static final int MAX_DIAGNOSTICS = 16;
    public static final int MAX_DIAGNOSTIC_LENGTH = 128;

    public ProcessRecord {
        Objects.requireNonNull(processId, "processId");
        Objects.requireNonNull(programRef, "programRef");
        Objects.requireNonNull(entryPoint, "entryPoint");
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(state, "state");
        if (schedulerTaskId <= 0) {
            throw new IllegalArgumentException("schedulerTaskId must be positive");
        }
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (diagnostics.size() > MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many process diagnostics");
        }
        diagnostics = List.copyOf(diagnostics);
    }

    public ProcessRecord withState(ProcessState newState) {
        return new ProcessRecord(processId, programRef, entryPoint, computerId, ownerId,
                newState, schedulerTaskId, diagnostics);
    }

    public ProcessRecord withDiagnostics(List<String> newDiagnostics) {
        return new ProcessRecord(processId, programRef, entryPoint, computerId, ownerId,
                state, schedulerTaskId, newDiagnostics);
    }
}
