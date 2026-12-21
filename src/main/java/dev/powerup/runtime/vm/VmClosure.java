package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmClosure implements ReferenceValue {
    static final long BYTES = 64;

    private final int functionId;
    private final String functionName;
    private final ObjectIdentity identity;
    private final VmCaptureEnvironment environment;

    VmClosure(int functionId, String functionName, ObjectIdentity identity,
              VmCaptureEnvironment environment) {
        this.functionId = functionId;
        this.functionName = Objects.requireNonNull(functionName, "functionName");
        this.identity = Objects.requireNonNull(identity, "identity");
        this.environment = Objects.requireNonNull(environment, "environment");
    }

    public int functionId() {
        return functionId;
    }

    public String functionName() {
        return functionName;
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

    VmCaptureEnvironment environment() {
        return environment;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(environment);
    }
}
