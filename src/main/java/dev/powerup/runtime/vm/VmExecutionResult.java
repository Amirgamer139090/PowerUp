package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record VmExecutionResult(VmExecutionStatus status, Optional<Value> value,
                                List<VmDiagnostic> diagnostics, Map<String, Value> globals,
                                Optional<VmTraceback> traceback) {
    public VmExecutionResult {
        status = Objects.requireNonNull(status, "status");
        value = Objects.requireNonNull(value, "value");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        globals = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(globals, "globals")));
        traceback = Objects.requireNonNull(traceback, "traceback");
    }

    /** Compatible constructor: results without guest traceback metadata. */
    public VmExecutionResult(VmExecutionStatus status, Optional<Value> value,
                             List<VmDiagnostic> diagnostics, Map<String, Value> globals) {
        this(status, value, diagnostics, globals, Optional.empty());
    }

    public static VmExecutionResult success(Value value, Map<String, Value> globals) {
        return new VmExecutionResult(VmExecutionStatus.COMPLETED,
                Optional.of(Objects.requireNonNull(value, "value")), List.of(), globals);
    }

    public static VmExecutionResult failure(VmExecutionStatus status, VmDiagnostic diagnostic,
                                            Map<String, Value> globals) {
        return new VmExecutionResult(status, Optional.empty(), List.of(diagnostic), globals);
    }

    public static VmExecutionResult failure(VmExecutionStatus status, VmDiagnostic diagnostic,
                                            Map<String, Value> globals, VmTraceback traceback) {
        return new VmExecutionResult(status, Optional.empty(), List.of(diagnostic), globals,
                Optional.of(Objects.requireNonNull(traceback, "traceback")));
    }

    public static VmExecutionResult verificationFailure(List<VmDiagnostic> diagnostics) {
        return new VmExecutionResult(VmExecutionStatus.VERIFICATION_FAILED, Optional.empty(),
                diagnostics, Map.of());
    }

    public boolean isSuccess() {
        return status == VmExecutionStatus.COMPLETED;
    }

    public Value valueOrThrow() {
        return value.orElseThrow(() -> new IllegalStateException("VM execution did not produce a value"));
    }
}
