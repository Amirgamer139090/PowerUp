package dev.powerup.hardware.firmware;

import java.util.List;
import java.util.Objects;

public final class FirmwareException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;
    private final List<FirmwareDiagnostic> diagnostics;

    public FirmwareException(String code, String message) {
        this(code, message, List.of(FirmwareDiagnostic.of(code, message)));
    }

    public FirmwareException(String code, String message, List<FirmwareDiagnostic> diagnostics) {
        super(Objects.requireNonNull(message, "message"));
        this.code = Objects.requireNonNull(code, "code");
        this.diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        if (diagnostics.size() > FirmwareLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many firmware diagnostics");
        }
    }

    public String code() {
        return code;
    }

    public List<FirmwareDiagnostic> diagnostics() {
        return diagnostics;
    }
}
