package dev.powerup.runtime.device;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import java.util.List;
import java.util.Objects;

public record DeviceCall(DeviceId deviceId, ProgramId programId, String module, String function,
                         List<Value> arguments, long logicalTime, ValueRuntime values) {
    public DeviceCall {
        Objects.requireNonNull(deviceId, "deviceId");
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(arguments, "arguments");
        Objects.requireNonNull(values, "values");
        if (logicalTime < 0) {
            throw new IllegalArgumentException("Logical time must be non-negative");
        }
        arguments = List.copyOf(arguments);
        for (Value argument : arguments) {
            Objects.requireNonNull(argument, "argument");
        }
    }
}
