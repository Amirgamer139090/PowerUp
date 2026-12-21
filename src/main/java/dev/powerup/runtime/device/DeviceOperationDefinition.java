package dev.powerup.runtime.device;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public record DeviceOperationDefinition(String module, String function, Capability capability, ApiVersion apiVersion,
                                        List<DeviceValueType> parameters, DeviceValueType returnType, long cost,
                                        boolean blocking, boolean checkpointable) {
    private static final Pattern FUNCTION = Pattern.compile("[a-z][A-Za-z0-9_]{0,63}");

    public DeviceOperationDefinition {
        Objects.requireNonNull(module, "module");
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(capability, "capability");
        Objects.requireNonNull(apiVersion, "apiVersion");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(returnType, "returnType");
        if (!DeviceModules.MODULES.contains(module) || !FUNCTION.matcher(function).matches()
                || parameters.size() > 64 || cost < 0) {
            throw new IllegalArgumentException("Invalid device operation definition");
        }
        parameters = List.copyOf(parameters);
        for (DeviceValueType parameter : parameters) {
            Objects.requireNonNull(parameter, "parameter");
        }
    }

    public String key() {
        return module + "." + function;
    }
}
