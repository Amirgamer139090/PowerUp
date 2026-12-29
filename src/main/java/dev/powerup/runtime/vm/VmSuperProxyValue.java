package dev.powerup.runtime.vm;

import dev.powerup.runtime.HeapReferenceValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmSuperProxyValue implements HeapReferenceValue {
    static final long BYTES = 40;

    private final ObjectIdentity identity;
    private final VmObjectValue receiver;
    private final VmClassValue definingClass;
    private final long resourceBytes = BYTES + 2 * ResourceAccounting.REFERENCE_BYTES;

    VmSuperProxyValue(ObjectIdentity identity, VmObjectValue receiver, VmClassValue definingClass) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.definingClass = Objects.requireNonNull(definingClass, "definingClass");
    }

    @Override
    public ValueKind kind() {
        return ValueKind.SUPER_PROXY;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    public VmObjectValue receiver() {
        return receiver;
    }

    public VmClassValue definingClass() {
        return definingClass;
    }

    @Override
    public void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(receiver);
        sink.accept(definingClass);
    }
}
