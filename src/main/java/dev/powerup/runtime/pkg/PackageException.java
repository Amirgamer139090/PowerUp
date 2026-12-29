package dev.powerup.runtime.pkg;

import java.util.List;
import java.util.Objects;

public final class PackageException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final List<PackageDiagnostic> diagnostics;

    public PackageException(String code, String message) {
        this(List.of(new PackageDiagnostic(code, message)));
    }

    public PackageException(List<PackageDiagnostic> diagnostics) {
        super(diagnostics.isEmpty() ? "Package operation failed" : diagnostics.getFirst().message());
        if (diagnostics.isEmpty() || diagnostics.size() > 64) {
            throw new IllegalArgumentException("Invalid package diagnostics");
        }
        this.diagnostics = List.copyOf(diagnostics);
        for (PackageDiagnostic diagnostic : this.diagnostics) {
            Objects.requireNonNull(diagnostic, "diagnostic");
        }
    }

    public String code() {
        return diagnostics.getFirst().code();
    }

    public List<PackageDiagnostic> diagnostics() {
        return diagnostics;
    }
}
