package dev.powerup.runtime.vm;

import dev.powerup.runtime.HeapReferenceValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmBoundMethodValue implements HeapReferenceValue {
    static final long BYTES = 48;

    private final ObjectIdentity identity;
    private final VmClosure closure;
    private final VmObjectValue receiver;
    private final VmClassValue lookupStart;
    private final long resourceBytes = BYTES + 3 * ResourceAccounting.REFERENCE_BYTES;

    VmBoundMethodValue(ObjectIdentity identity, VmClosure closure, VmObjectValue receiver,
                       VmClassValue lookupStart) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.closure = Objects.requireNonNull(closure, "closure");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.lookupStart = Objects.requireNonNull(lookupStart, "lookupStart");
    }

    @Override
    public ValueKind kind() {
        return ValueKind.BOUND_METHOD;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    public VmClosure closure() {
        return closure;
    }

    public VmObjectValue receiver() {
        return receiver;
    }

    public VmClassValue lookupStart() {
        return lookupStart;
    }

    @Override
    public void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(closure);
        sink.accept(receiver);
        sink.accept(lookupStart);
    }
}
