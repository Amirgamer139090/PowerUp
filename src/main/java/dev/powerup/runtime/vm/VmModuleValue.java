package dev.powerup.runtime.vm;

import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmModuleValue implements ReferenceValue {
    static final long BYTES = 32;

    private final String modulePath;
    private final ObjectIdentity identity;

    VmModuleValue(String modulePath, ObjectIdentity identity) {
        this.modulePath = Objects.requireNonNull(modulePath, "modulePath");
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    public String modulePath() {
        return modulePath;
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
