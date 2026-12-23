package dev.powerup.runtime.vm;

final class VmFailure extends RuntimeException {
    private final VmExecutionStatus status;
    private final VmDiagnostic diagnostic;
    private final boolean guestCatchable;

    VmFailure(VmExecutionStatus status, VmDiagnostic diagnostic) {
        this(status, diagnostic, true);
    }

    VmFailure(VmExecutionStatus status, VmDiagnostic diagnostic, boolean guestCatchable) {
        super(diagnostic.message());
        this.status = status;
        this.diagnostic = diagnostic;
        this.guestCatchable = guestCatchable;
    }

    VmExecutionStatus status() {
        return status;
    }

    VmDiagnostic diagnostic() {
        return diagnostic;
    }

    boolean guestCatchable() {
        return guestCatchable;
    }
}
