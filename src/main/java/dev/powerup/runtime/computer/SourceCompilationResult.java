package dev.powerup.runtime.computer;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import java.util.Objects;

public record SourceCompilationResult(boolean success, String programId, long sourceRevision, long programRevision,
                                      List<SourceDiagnostic> diagnostics, PbcModule module, byte[] pbc) {
    public SourceCompilationResult {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        boolean valid = success ? module != null && pbc != null && diagnostics.isEmpty()
                : module == null && pbc == null && !diagnostics.isEmpty();
        if (programId.isBlank() || sourceRevision < -1 || programRevision < -1 || !valid) {
            throw new IllegalArgumentException("Invalid source compilation result");
        }
        pbc = pbc == null ? null : pbc.clone();
    }

    @Override
    public byte[] pbc() {
        return pbc == null ? null : pbc.clone();
    }

    public static SourceCompilationResult failure(String programId, long sourceRevision,
                                                   List<SourceDiagnostic> diagnostics) {
        return new SourceCompilationResult(false, programId, sourceRevision, -1, diagnostics, null, null);
    }

    public static SourceCompilationResult success(String programId, long sourceRevision, long programRevision,
                                                   List<SourceDiagnostic> diagnostics, PbcModule module, byte[] pbc) {
        return new SourceCompilationResult(true, programId, sourceRevision, programRevision, diagnostics, module, pbc);
    }
}
