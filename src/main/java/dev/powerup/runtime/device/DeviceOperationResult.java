package dev.powerup.runtime.device;

import dev.powerup.runtime.Value;
import java.util.Objects;
import java.util.Optional;

public record DeviceOperationResult(Status status, Optional<Value> value, Optional<DeviceError> error) {
    public enum Status {
        SUCCESS,
        PERMISSION_DENIED,
        DEVICE_UNAVAILABLE,
        INVALID_ARGUMENT,
        RESOURCE_EXHAUSTED,
        ADAPTER_FAILURE,
        UNSUPPORTED,
        CHECKPOINT_REQUIRED,
        INTERNAL_ERROR
    }

    public DeviceOperationResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(error, "error");
        if (status == Status.SUCCESS && (value.isEmpty() || error.isPresent())
                || status != Status.SUCCESS && (value.isPresent() || error.isEmpty())) {
            throw new IllegalArgumentException("Invalid device operation result");
        }
    }

    public static DeviceOperationResult success(Value value) {
        return new DeviceOperationResult(Status.SUCCESS, Optional.of(Objects.requireNonNull(value, "value")),
                Optional.empty());
    }

    public static DeviceOperationResult failure(Status status, String code, String message, boolean catchable) {
        if (status == Status.SUCCESS) {
            throw new IllegalArgumentException("Failure status required");
        }
        return new DeviceOperationResult(status, Optional.empty(),
                Optional.of(new DeviceError(code, message, catchable)));
    }

    public static DeviceOperationResult unsupported() {
        return failure(Status.UNSUPPORTED, "DEVICE_OPERATION_UNSUPPORTED", "Device operation is not supported", false);
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }

    public Value valueOrThrow() {
        if (!isSuccess()) {
            throw new IllegalStateException("Device operation failed");
        }
        return value.orElseThrow();
    }
}
