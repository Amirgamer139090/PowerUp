package dev.powerup.hardware;

import java.util.Objects;

public record HardwareDiagnostic(String code, String message) {
    public HardwareDiagnostic {
        code = HardwareSpecSupport.text("code", code, 64);
        message = HardwareSpecSupport.text("message", message, 512);
    }
}
