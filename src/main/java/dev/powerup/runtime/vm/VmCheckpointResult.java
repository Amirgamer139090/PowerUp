package dev.powerup.runtime.vm;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record VmCheckpointResult(Optional<byte[]> bytes, List<VmDiagnostic> diagnostics) {
    public VmCheckpointResult {
        bytes = Objects.requireNonNull(bytes, "bytes").map(byte[]::clone);
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static VmCheckpointResult success(byte[] bytes) {
        return new VmCheckpointResult(Optional.of(Objects.requireNonNull(bytes, "bytes")), List.of());
    }

    public static VmCheckpointResult failure(List<VmDiagnostic> diagnostics) {
        return new VmCheckpointResult(Optional.empty(), diagnostics);
    }

    @Override
    public Optional<byte[]> bytes() {
        return bytes.map(byte[]::clone);
    }

    public boolean isSuccess() {
        return bytes.isPresent() && diagnostics.isEmpty();
    }

    public byte[] bytesOrThrow() {
        return bytes.orElseThrow(() -> new IllegalStateException("Checkpoint encoding failed")).clone();
    }
}
