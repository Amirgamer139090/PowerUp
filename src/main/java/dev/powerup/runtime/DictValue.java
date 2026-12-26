package dev.powerup.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class DictValue implements IterableValue {
    private static final class Entry {
        private final Value key;
        private Value value;

        private Entry(Value key, Value value) {
            this.key = key;
            this.value = value;
        }
    }

    private final ObjectIdentity identity;
    private final ResourceAccounting accounting;
    private final ArrayList<Entry> entries = new ArrayList<>();
    private long contentBytes;
    private long modificationCounter;

    DictValue(ObjectIdentity identity, ResourceAccounting accounting) {
        this(identity, accounting, List.of(), 0, 0);
    }

    DictValue(ObjectIdentity identity, ResourceAccounting accounting, List<DictionaryEntry> initial,
              long contentBytes, long modificationCounter) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.accounting = Objects.requireNonNull(accounting, "accounting");
        for (DictionaryEntry entry : initial) {
            this.entries.add(new Entry(entry.key(), entry.value()));
        }
        this.contentBytes = contentBytes;
        this.modificationCounter = modificationCounter;
    }

    void restoreContents(List<DictionaryEntry> initial, long contentBytes, long modificationCounter) {
        this.entries.clear();
        for (DictionaryEntry entry : initial) {
            this.entries.add(new Entry(entry.key(), entry.value()));
        }
        this.contentBytes = contentBytes;
        this.modificationCounter = modificationCounter;
    }

    public int size() {
        return entries.size();
    }

    public long modificationCounter() {
        return modificationCounter;
    }

    public Value get(Value key) {
        validateKey(key);
        int index = findIndex(key);
        if (index < 0) {
            throw new KeyError("Missing dictionary key of kind " + key.kind());
        }
        return entries.get(index).value;
    }

    public boolean containsKey(Value key) {
        validateKey(key);
        return findIndex(key) >= 0;
    }

    public Value put(Value key, Value value) {
        Objects.requireNonNull(value, "value");
        validateKey(key);
        int existingIndex = findIndex(key);
        if (existingIndex >= 0) {
            Entry entry = entries.get(existingIndex);
            Value previous = entry.value;
            entry.value = value;
            return previous;
        }
        ensureStructuralModificationAllowed();
        if (entries.size() == Integer.MAX_VALUE) {
            throw new MemoryError("Dictionary size exceeds the supported maximum");
        }
        long newSize = (long) entries.size() + 1;
        long newContentBytes = contentBytes + ResourceAccounting.DICT_ENTRY_BYTES;
        accounting.collectionGrown(contentBytes, newContentBytes, newSize);
        try {
            entries.add(new Entry(key, value));
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(newContentBytes, contentBytes, entries.size());
            throw exception;
        }
        contentBytes = newContentBytes;
        modificationCounter++;
        return NoneValue.INSTANCE;
    }

    public Value remove(Value key) {
        validateKey(key);
        int index = findIndex(key);
        if (index < 0) {
            throw new KeyError("Missing dictionary key of kind " + key.kind());
        }
        ensureStructuralModificationAllowed();
        long newContentBytes = contentBytes - ResourceAccounting.DICT_ENTRY_BYTES;
        accounting.collectionGrown(contentBytes, newContentBytes, entries.size() - 1L);
        Value removed;
        try {
            removed = entries.remove(index).value;
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(newContentBytes, contentBytes, entries.size());
            throw exception;
        }
        contentBytes = newContentBytes;
        modificationCounter++;
        return removed;
    }

    public void clear() {
        if (entries.isEmpty()) {
            return;
        }
        ensureStructuralModificationAllowed();
        long oldContentBytes = contentBytes;
        accounting.collectionGrown(oldContentBytes, 0, 0);
        try {
            entries.clear();
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(0, oldContentBytes, entries.size());
            throw exception;
        }
        contentBytes = 0;
        modificationCounter++;
    }

    public List<DictionaryEntry> entries() {
        List<DictionaryEntry> result = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            result.add(new DictionaryEntry(entry.key, entry.value));
        }
        return List.copyOf(result);
    }

    public List<Value> keys() {
        List<Value> result = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            result.add(entry.key);
        }
        return List.copyOf(result);
    }

    Value internalKey(int index) {
        return entries.get(index).key;
    }

    Value internalValue(int index) {
        return entries.get(index).value;
    }

    private int findIndex(Value key) {
        for (int index = 0; index < entries.size(); index++) {
            if (Values.equal(entries.get(index).key, key)) {
                return index;
            }
        }
        return -1;
    }

    private void validateKey(Value key) {
        Objects.requireNonNull(key, "key");
        if (!(key instanceof IntValue || key instanceof StringValue || key instanceof BooleanValue
                || key instanceof NoneValue)) {
            throw new TypeError("Dictionary key must be int, str, bool, or None");
        }
    }

    private void ensureStructuralModificationAllowed() {
        if (modificationCounter == Long.MAX_VALUE) {
            throw new OverflowError("Dictionary modification counter overflow");
        }
    }

    @Override
    public IteratorValue iterator(ValueRuntime runtime) {
        return runtime.newDictIterator(this);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.DICT;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return ResourceAccounting.DICT_HEADER_BYTES + contentBytes;
    }

    @Override
    public String toString() {
        return "dict(size=" + size() + ")";
    }
}
