package dev.powerup.runtime.device;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record DeviceRestoreResult(Optional<DeviceExecutionContext> context, List<DeviceError> errors) {
    public DeviceRestoreResult {
        context = Objects.requireNonNull(context, "context");
        errors = List.copyOf(Objects.requireNonNull(errors, "errors"));
    }

    public static DeviceRestoreResult success(DeviceExecutionContext context) {
        return new DeviceRestoreResult(Optional.of(Objects.requireNonNull(context, "context")), List.of());
    }

    public static DeviceRestoreResult failure(List<DeviceError> errors) {
        return new DeviceRestoreResult(Optional.empty(), errors);
    }

    public boolean isSuccess() {
        return context.isPresent() && errors.isEmpty();
    }

    public DeviceExecutionContext contextOrThrow() {
        return context.orElseThrow(() -> new IllegalStateException("Device checkpoint restoration failed"));
    }
}
