package dev.powerup.runtime.vm;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record VmSessionCreationResult(Optional<VmExecutionSession> session,
                                      List<VmDiagnostic> diagnostics) {
    public VmSessionCreationResult {
        session = Objects.requireNonNull(session, "session");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static VmSessionCreationResult success(VmExecutionSession session) {
        return new VmSessionCreationResult(Optional.of(Objects.requireNonNull(session, "session")), List.of());
    }

    public static VmSessionCreationResult failure(List<VmDiagnostic> diagnostics) {
        return new VmSessionCreationResult(Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return session.isPresent();
    }

    public VmExecutionSession sessionOrThrow() {
        return session.orElseThrow(() -> new IllegalStateException("VM session creation failed"));
    }
}
