package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;

public record VmDeviceResult(boolean success, Value value, String errorCode, String errorMessage,
                             boolean catchable) {
    public VmDeviceResult {
        if (success && (value == null || errorCode != null || errorMessage != null)) {
            throw new IllegalArgumentException("Successful device result must carry only a value");
        }
        if (!success && (value != null || errorCode == null || errorMessage == null)) {
            throw new IllegalArgumentException("Failed device result must carry an error");
        }
    }

    public static VmDeviceResult success(Value value) {
        return new VmDeviceResult(true, value, null, null, false);
    }

    public static VmDeviceResult failure(String code, String message, boolean catchable) {
        return new VmDeviceResult(false, null, code, message, catchable);
    }
}
