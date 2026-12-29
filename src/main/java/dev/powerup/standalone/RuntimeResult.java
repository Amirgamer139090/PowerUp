package dev.powerup.standalone;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VmTraceback;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public record RuntimeResult(VmExecutionStatus status, Optional<Value> value, List<VmDiagnostic> diagnostics,
                            Map<String, Value> globals, Optional<VmTraceback> traceback,
                            boolean outputLimitExceeded) {
    public RuntimeResult {
        status = Objects.requireNonNull(status, "status");
        value = Objects.requireNonNull(value, "value");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        globals = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(globals, "globals")));
        traceback = Objects.requireNonNull(traceback, "traceback");
    }

    public static RuntimeResult fromVm(VmExecutionResult result) {
        Objects.requireNonNull(result, "result");
        return new RuntimeResult(result.status(), result.value(), result.diagnostics(), result.globals(),
                result.traceback(), false);
    }

    public static RuntimeResult failure(VmExecutionStatus status, List<VmDiagnostic> diagnostics) {
        return new RuntimeResult(status, Optional.empty(), diagnostics, Map.of(), Optional.empty(), false);
    }

    public static RuntimeResult outputLimit(VmExecutionResult result) {
        Objects.requireNonNull(result, "result");
        List<VmDiagnostic> diagnostics = new java.util.ArrayList<>(result.diagnostics());
        diagnostics.add(new VmDiagnostic("OUTPUT_LIMIT_EXCEEDED", "Guest output limit exceeded", -1, -1));
        return new RuntimeResult(VmExecutionStatus.FAILED, Optional.empty(), List.copyOf(diagnostics),
                result.globals(), result.traceback(), true);
    }

    public boolean isSuccess() {
        return status == VmExecutionStatus.COMPLETED && !outputLimitExceeded;
    }

    public int exitCode() {
        if (isSuccess()) {
            return 0;
        }
        if (outputLimitExceeded || status == VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED
                || status == VmExecutionStatus.MEMORY_LIMIT_EXCEEDED
                || status == VmExecutionStatus.OPERAND_STACK_LIMIT_EXCEEDED
                || status == VmExecutionStatus.CALL_DEPTH_EXCEEDED) {
            return 4;
        }
        return switch (status) {
            case CANCELLED -> 3;
            case INTERNAL_ERROR -> 2;
            default -> 1;
        };
    }

    public String formattedTraceback() {
        return traceback.map(VmTraceback::format).orElse("");
    }
}
