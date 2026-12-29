package dev.powerup.runtime.storage;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record StorageResult<T>(Optional<T> value, List<StorageDiagnostic> diagnostics) {
    public StorageResult {
        value = Objects.requireNonNull(value, "value");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static <T> StorageResult<T> success(T value) {
        return new StorageResult<>(Optional.of(Objects.requireNonNull(value, "value")), List.of());
    }

    public static <T> StorageResult<T> failure(List<StorageDiagnostic> diagnostics) {
        return new StorageResult<>(Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return value.isPresent() && diagnostics.isEmpty();
    }

    public T valueOrThrow() {
        if (!isSuccess()) {
            throw new IllegalStateException("Storage operation failed");
        }
        return value.orElseThrow();
    }
}
