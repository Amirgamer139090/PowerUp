package dev.powerup.runtime.storage;

import java.util.List;
import java.util.Objects;

public class StorageException extends RuntimeException {
    private final String code;
    private final StorageIdentifier identifier;
    private final List<StorageDiagnostic> diagnostics;

    public StorageException(String code, String message) {
        this(code, message, null, List.of());
    }

    public StorageException(String code, String message, StorageIdentifier identifier) {
        this(code, message, identifier, List.of());
    }

    public StorageException(String code, String message, StorageIdentifier identifier,
                            List<StorageDiagnostic> diagnostics) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
        this.identifier = identifier;
        this.diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        if (code.isBlank()) {
            throw new IllegalArgumentException("Storage error code must not be blank");
        }
    }

    public String code() {
        return code;
    }

    public StorageIdentifier identifier() {
        return identifier;
    }

    public List<StorageDiagnostic> diagnostics() {
        return diagnostics;
    }
}
