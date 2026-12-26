package dev.powerup.runtime.device;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record DeviceCheckpointResult(Optional<byte[]> bytes, List<DeviceError> errors) {
    public DeviceCheckpointResult {
        bytes = Objects.requireNonNull(bytes, "bytes").map(byte[]::clone);
        errors = List.copyOf(Objects.requireNonNull(errors, "errors"));
    }

    public static DeviceCheckpointResult success(byte[] bytes) {
        return new DeviceCheckpointResult(Optional.of(Objects.requireNonNull(bytes, "bytes")), List.of());
    }

    public static DeviceCheckpointResult failure(List<DeviceError> errors) {
        return new DeviceCheckpointResult(Optional.empty(), errors);
    }

    @Override
    public Optional<byte[]> bytes() {
        return bytes.map(byte[]::clone);
    }

    public boolean isSuccess() {
        return bytes.isPresent() && errors.isEmpty();
    }

    public byte[] bytesOrThrow() {
        return bytes.orElseThrow(() -> new IllegalStateException("Device checkpoint encoding failed")).clone();
    }
}
