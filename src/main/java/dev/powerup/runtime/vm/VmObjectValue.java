package dev.powerup.runtime.vm;

import dev.powerup.runtime.HeapReferenceValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmObjectValue implements HeapReferenceValue {
    static final long BYTES = 48;

    public enum State {
        CONSTRUCTING,
        READY,
        FAILED
    }

    private final ObjectIdentity identity;
    private final VmClassValue classValue;
    private final Value[] fields;
    private final boolean[] initialized;
    private final long resourceBytes;
    private State state = State.CONSTRUCTING;

    VmObjectValue(ObjectIdentity identity, VmClassValue classValue, int fieldCount) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.classValue = Objects.requireNonNull(classValue, "classValue");
        if (fieldCount < 0) {
            throw new IllegalArgumentException("fieldCount must be non-negative");
        }
        this.fields = new Value[fieldCount];
        this.initialized = new boolean[fieldCount];
        this.resourceBytes = BYTES + (long) fieldCount * ResourceAccounting.REFERENCE_BYTES;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.OBJECT;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    public VmClassValue classValue() {
        return classValue;
    }

    public State state() {
        return state;
    }

    public int fieldCount() {
        return fields.length;
    }

    Value field(int slot) {
        return fields[slot];
    }

    boolean fieldInitialized(int slot) {
        return initialized[slot];
    }

    void setField(int slot, Value value) {
        fields[slot] = Objects.requireNonNull(value, "value");
        initialized[slot] = true;
    }

    boolean allFieldsInitialized() {
        for (boolean present : initialized) {
            if (!present) {
                return false;
            }
        }
        return true;
    }

    boolean completeConstruction() {
        if (state != State.CONSTRUCTING || !allFieldsInitialized()) {
            return false;
        }
        state = State.READY;
        return true;
    }

    void fail() {
        if (state == State.CONSTRUCTING) {
            state = State.FAILED;
        }
    }

    @Override
    public void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(classValue);
        for (int index = 0; index < fields.length; index++) {
            if (initialized[index]) {
                sink.accept(fields[index]);
            }
        }
    }
}
