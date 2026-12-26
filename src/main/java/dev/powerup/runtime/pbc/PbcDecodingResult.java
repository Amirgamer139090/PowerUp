package dev.powerup.runtime.pbc;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record PbcDecodingResult(Optional<PbcModule> module, Optional<PbcVerificationResult> verification,
                                List<PbcDiagnostic> diagnostics) {
    public PbcDecodingResult {
        module = Objects.requireNonNull(module, "module");
        verification = Objects.requireNonNull(verification, "verification");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static PbcDecodingResult success(PbcModule module, PbcVerificationResult verification) {
        return new PbcDecodingResult(Optional.of(Objects.requireNonNull(module, "module")),
                Optional.of(Objects.requireNonNull(verification, "verification")), List.of());
    }

    public static PbcDecodingResult verificationFailure(PbcModule module, PbcVerificationResult verification) {
        return new PbcDecodingResult(Optional.of(Objects.requireNonNull(module, "module")),
                Optional.of(Objects.requireNonNull(verification, "verification")), verification.diagnostics());
    }

    public static PbcDecodingResult failure(List<PbcDiagnostic> diagnostics) {
        return new PbcDecodingResult(Optional.empty(), Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return module.isPresent() && verification.isPresent() && verification.get().isValid() && diagnostics.isEmpty();
    }

    public PbcModule moduleOrThrow() {
        if (!isSuccess()) {
            throw new IllegalStateException("PBC decoding or verification failed");
        }
        return module.orElseThrow();
    }
}
