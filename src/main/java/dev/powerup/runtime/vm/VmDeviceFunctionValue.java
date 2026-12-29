package dev.powerup.runtime.vm;

import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmDeviceFunctionValue implements ReferenceValue {
    static final long BYTES = 32;

    private final String module;
    private final String function;
    private final ObjectIdentity identity;

    VmDeviceFunctionValue(String module, String function, ObjectIdentity identity) {
        this.module = Objects.requireNonNull(module, "module");
        this.function = Objects.requireNonNull(function, "function");
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    public String module() {
        return module;
    }

    public String function() {
        return function;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.REFERENCE;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return BYTES;
    }
}
