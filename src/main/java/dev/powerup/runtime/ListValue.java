package dev.powerup.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ListValue implements IterableValue {
    private final ObjectIdentity identity;
    private final ResourceAccounting accounting;
    private final ArrayList<Value> elements;
    private long contentBytes;
    private long modificationCounter;

    ListValue(ObjectIdentity identity, ResourceAccounting accounting, List<Value> initial, long contentBytes) {
        this(identity, accounting, initial, contentBytes, 0);
    }

    ListValue(ObjectIdentity identity, ResourceAccounting accounting, List<Value> initial, long contentBytes,
              long modificationCounter) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.accounting = Objects.requireNonNull(accounting, "accounting");
        this.elements = new ArrayList<>(initial);
        this.contentBytes = contentBytes;
        this.modificationCounter = modificationCounter;
    }

    void restoreContents(List<Value> initial, long contentBytes, long modificationCounter) {
        this.elements.clear();
        this.elements.addAll(initial);
        this.contentBytes = contentBytes;
        this.modificationCounter = modificationCounter;
    }

    public int size() {
        return elements.size();
    }

    public long modificationCounter() {
        return modificationCounter;
    }

    public Value get(long index) {
        return elements.get(Values.normalizeIndex(index, size()));
    }

    public Value get(Value index) {
        if (!(index instanceof IntValue integer)) {
            throw new TypeError("List index must be int");
        }
        return get(integer.value());
    }

    public Value set(long index, Value value) {
        Objects.requireNonNull(value, "value");
        return elements.set(Values.normalizeIndex(index, size()), value);
    }

    public Value set(Value index, Value value) {
        if (!(index instanceof IntValue integer)) {
            throw new TypeError("List index must be int");
        }
        return set(integer.value(), value);
    }

    public void add(Value value) {
        add(size(), value);
    }

    public void add(long index, Value value) {
        Objects.requireNonNull(value, "value");
        int insertionIndex = insertionIndex(index);
        ensureStructuralModificationAllowed();
        if (size() == Integer.MAX_VALUE) {
            throw new MemoryError("List size exceeds the supported maximum");
        }
        long newSize = (long) size() + 1;
        long newContentBytes = contentBytes + ResourceAccounting.REFERENCE_BYTES;
        accounting.collectionGrown(contentBytes, newContentBytes, newSize);
        try {
            elements.add(insertionIndex, value);
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(newContentBytes, contentBytes, size());
            throw exception;
        }
        contentBytes = newContentBytes;
        modificationCounter++;
    }

    public Value remove(long index) {
        int normalizedIndex = Values.normalizeIndex(index, size());
        ensureStructuralModificationAllowed();
        long newContentBytes = contentBytes - ResourceAccounting.REFERENCE_BYTES;
        accounting.collectionGrown(contentBytes, newContentBytes, size() - 1L);
        Value removed;
        try {
            removed = elements.remove(normalizedIndex);
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(newContentBytes, contentBytes, size());
            throw exception;
        }
        contentBytes = newContentBytes;
        modificationCounter++;
        return removed;
    }

    public Value remove(Value index) {
        if (!(index instanceof IntValue integer)) {
            throw new TypeError("List index must be int");
        }
        return remove(integer.value());
    }

    public void clear() {
        if (elements.isEmpty()) {
            return;
        }
        ensureStructuralModificationAllowed();
        long oldContentBytes = contentBytes;
        accounting.collectionGrown(oldContentBytes, 0, 0);
        try {
            elements.clear();
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(0, oldContentBytes, size());
            throw exception;
        }
        contentBytes = 0;
        modificationCounter++;
    }

    public List<Value> elements() {
        return List.copyOf(elements);
    }

    Value internalGet(int index) {
        return elements.get(index);
    }

    private int insertionIndex(long index) {
        if (index < 0 || index > size()) {
            throw new IndexError("List insertion index out of bounds: " + index);
        }
        return (int) index;
    }

    private void ensureStructuralModificationAllowed() {
        if (modificationCounter == Long.MAX_VALUE) {
            throw new OverflowError("List modification counter overflow");
        }
    }

    @Override
    public IteratorValue iterator(ValueRuntime runtime) {
        return runtime.newListIterator(this);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.LIST;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return ResourceAccounting.LIST_HEADER_BYTES + contentBytes;
    }

    @Override
    public String toString() {
        return "list(size=" + size() + ")";
    }
}
