package dev.powerup.runtime;

public interface HeapReferenceValue extends ReferenceValue {
    void collectReferences(ManagedHeap.ReferenceSink sink);
}
