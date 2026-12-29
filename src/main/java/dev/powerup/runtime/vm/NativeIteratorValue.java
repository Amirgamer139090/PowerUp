package dev.powerup.runtime.vm;

import dev.powerup.runtime.HeapReferenceValue;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.Value;
import java.util.Objects;

/**
 * A managed iterator backed by a {@link VmNativeFunction.NativeIteratorSource}.
 * Created exclusively through {@link VmNativeFunction.NativeCallContext#iterator}.
 * Instances are registered with the GC and charged to the memory budget.
 * The source's next() must throw StopIteration when exhausted,
 * matching the IteratorValue contract.
 *
 * Implements HeapReferenceValue so the GC can trace guest Value
 * references held by the source (e.g. cycle's ListValue cache).
 */
final class NativeIteratorValue implements IteratorValue, HeapReferenceValue {
    private final ObjectIdentity identity;
    private final VmNativeFunction.NativeIteratorSource source;

    NativeIteratorValue(ObjectIdentity identity, VmNativeFunction.NativeIteratorSource source) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.source = Objects.requireNonNull(source, "source");
    }

    @Override
    public Value next() {
        return source.next();
    }

    @Override
    public boolean hasNext() {
        return source.hasNext();
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public void collectReferences(ManagedHeap.ReferenceSink sink) {
        source.collectReferences(sink);
    }
}
