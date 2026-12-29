package dev.powerup.runtime.pbc;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record PbcEncodingResult(Optional<byte[]> bytes, List<PbcDiagnostic> diagnostics) {
    public PbcEncodingResult {
        bytes = Objects.requireNonNull(bytes, "bytes").map(byte[]::clone);
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static PbcEncodingResult success(byte[] bytes) {
        return new PbcEncodingResult(Optional.of(Objects.requireNonNull(bytes, "bytes")), List.of());
    }

    public static PbcEncodingResult failure(List<PbcDiagnostic> diagnostics) {
        return new PbcEncodingResult(Optional.empty(), diagnostics);
    }

    @Override
    public Optional<byte[]> bytes() {
        return bytes.map(byte[]::clone);
    }

    public boolean isSuccess() {
        return bytes.isPresent() && diagnostics.isEmpty();
    }

    public byte[] bytesOrThrow() {
        return bytes.orElseThrow(() -> new IllegalStateException("PBC encoding failed")).clone();
    }
}
