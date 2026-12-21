package dev.powerup.runtime.vm;

final class VmFailure extends RuntimeException {
    private final VmExecutionStatus status;
    private final VmDiagnostic diagnostic;

    VmFailure(VmExecutionStatus status, VmDiagnostic diagnostic) {
        super(diagnostic.message());
        this.status = status;
        this.diagnostic = diagnostic;
    }

    VmExecutionStatus status() {
        return status;
    }

    VmDiagnostic diagnostic() {
        return diagnostic;
    }
}
