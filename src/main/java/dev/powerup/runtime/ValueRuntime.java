package dev.powerup.runtime;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class ValueRuntime {
    private final ResourceAccounting accounting;
    private final IdentityAllocator identities;
    private final ManagedHeap heap;

    public ValueRuntime() {
        this(ResourceAccounting.defaults());
    }

    public ValueRuntime(ResourceAccounting accounting) {
        this(accounting, IdentityAllocator.global());
    }

    public ValueRuntime(ResourceAccounting accounting, IdentityAllocator identities) {
        this(accounting, identities, new ManagedHeap(accounting));
    }

    public ValueRuntime(ResourceAccounting accounting, IdentityAllocator identities, ManagedHeap heap) {
        this.accounting = Objects.requireNonNull(accounting, "accounting");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.heap = Objects.requireNonNull(heap, "heap");
        if (heap.accounting() != accounting) {
            throw new IllegalArgumentException("Managed heap and value runtime must share ResourceAccounting");
        }
    }

    public ResourceAccounting accounting() {
        return accounting;
    }

    public ManagedHeap heap() {
        return heap;
    }

    public NoneValue none() {
        return NoneValue.INSTANCE;
    }

    public BooleanValue bool(boolean value) {
        return BooleanValue.of(value);
    }

    public IntValue integer(long value) {
        accounting.objectAllocated(ResourceAccounting.INT_BYTES);
        try {
            IntValue result = new IntValue(value);
            heap.registerAllocated(result, ResourceAccounting.INT_BYTES, false, null);
            return result;
        } catch (RuntimeException | Error error) {
            accounting.objectReleased(ResourceAccounting.INT_BYTES);
            throw error;
        }
    }

    public IntValue integerFromFloat(double value) {
        return integer(Values.intFromFloat(value));
    }

    public FloatValue floating(double value) {
        accounting.objectAllocated(ResourceAccounting.FLOAT_BYTES);
        try {
            FloatValue result = new FloatValue(value);
            heap.registerAllocated(result, ResourceAccounting.FLOAT_BYTES, false, null);
            return result;
        } catch (RuntimeException | Error error) {
            accounting.objectReleased(ResourceAccounting.FLOAT_BYTES);
            throw error;
        }
    }

    public StringValue string(String value) {
        StringValue result = StringValue.create(this, value);
        try {
            heap.registerAllocated(result, result.resourceBytes(), true, null);
            return result;
        } catch (RuntimeException | Error error) {
            accounting.objectReleased(result.resourceBytes());
            throw error;
        }
    }

    public GuestExceptionValue guestException(GuestExceptionType type, String message) {
        return guestException(type, message, null);
    }

    public GuestExceptionValue guestException(GuestExceptionType type, String message, GuestExceptionValue context) {
        Objects.requireNonNull(type, "type");
        if (!type.isOrdinary()) {
            throw new IllegalArgumentException("Only ordinary exceptions can be constructed as guest values");
        }
        return createException(type, message, context);
    }

    public GuestExceptionValue controlException(GuestExceptionType type, String message) {
        Objects.requireNonNull(type, "type");
        if (type.isOrdinary()) {
            throw new IllegalArgumentException("Control exceptions must be non-ordinary");
        }
        return createException(type, message, null);
    }

    private GuestExceptionValue createException(GuestExceptionType type, String message, GuestExceptionValue context) {
        Objects.requireNonNull(message, "message");
        StringValue messageValue = string(message);
        boolean headerAllocated = false;
        try {
            accounting.objectAllocated(GuestExceptionValue.HEADER_BYTES);
            headerAllocated = true;
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            GuestExceptionValue result = new GuestExceptionValue(type, messageValue, context, identity);
            heap.registerAllocated(result, GuestExceptionValue.HEADER_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error error) {
            if (headerAllocated) {
                accounting.objectReleased(GuestExceptionValue.HEADER_BYTES);
            }
            heap.unregister(messageValue);
            accounting.objectReleased(messageValue.resourceBytes());
            throw error;
        }
    }

    public GuestExceptionValue contextualize(GuestExceptionValue exception, GuestExceptionValue context) {
        Objects.requireNonNull(exception, "exception");
        Objects.requireNonNull(context, "context");
        exception.attachContext(context);
        return exception;
    }

    public ListValue list(Value... values) {
        Objects.requireNonNull(values, "values");
        for (Value value : values) {
            Objects.requireNonNull(value, "value");
        }
        long contentBytes = contentBytes(values.length, ResourceAccounting.REFERENCE_BYTES);
        accounting.checkCollectionSize(values.length);
        long totalBytes = totalBytes(ResourceAccounting.LIST_HEADER_BYTES, contentBytes);
        accounting.checkAllocation(totalBytes);
        ObjectIdentity identity = identities.next(ValueKind.LIST);
        boolean headerAllocated = false;
        boolean contentAllocated = false;
        try {
            accounting.objectAllocated(ResourceAccounting.LIST_HEADER_BYTES);
            headerAllocated = true;
            accounting.collectionGrown(0, contentBytes, values.length);
            contentAllocated = true;
            ListValue result = new ListValue(identity, accounting, Arrays.asList(values), contentBytes);
            heap.registerAllocated(result, result.resourceBytes(), true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            if (contentAllocated) {
                accounting.collectionGrown(contentBytes, 0, 0);
            }
            if (headerAllocated) {
                accounting.objectReleased(ResourceAccounting.LIST_HEADER_BYTES);
            }
            throw exception;
        }
    }

    public void restoreListContents(ListValue list, List<Value> values, long modificationCounter) {
        Objects.requireNonNull(list, "list");
        Objects.requireNonNull(values, "values");
        if (modificationCounter < 0 || list.size() != 0) {
            throw new IllegalArgumentException("Invalid list restore state");
        }
        for (Value value : values) {
            Objects.requireNonNull(value, "value");
        }
        long contentBytes = contentBytes(values.size(), ResourceAccounting.REFERENCE_BYTES);
        accounting.checkCollectionSize(values.size());
        accounting.collectionGrown(0, contentBytes, values.size());
        try {
            list.restoreContents(values, contentBytes, modificationCounter);
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(contentBytes, 0, 0);
            throw exception;
        }
    }

    public DictValue dictionary() {
        accounting.checkAllocation(ResourceAccounting.DICT_HEADER_BYTES);
        ObjectIdentity identity = identities.next(ValueKind.DICT);
        accounting.objectAllocated(ResourceAccounting.DICT_HEADER_BYTES);
        try {
            DictValue result = new DictValue(identity, accounting);
            heap.registerAllocated(result, ResourceAccounting.DICT_HEADER_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.DICT_HEADER_BYTES);
            throw exception;
        }
    }

    public void restoreDictionaryContents(DictValue dictionary, List<DictionaryEntry> entries, long modificationCounter) {
        Objects.requireNonNull(dictionary, "dictionary");
        Objects.requireNonNull(entries, "entries");
        if (modificationCounter < 0 || dictionary.size() != 0) {
            throw new IllegalArgumentException("Invalid dictionary restore state");
        }
        accounting.checkCollectionSize(entries.size());
        List<DictionaryEntry> checked = new ArrayList<>(entries.size());
        for (DictionaryEntry entry : entries) {
            Objects.requireNonNull(entry, "entry");
            Value key = entry.key();
            Value value = entry.value();
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(value, "value");
            if (!(key instanceof IntValue || key instanceof StringValue || key instanceof BooleanValue
                    || key instanceof NoneValue)) {
                throw new TypeError("Dictionary key must be int, str, bool, or None");
            }
            for (DictionaryEntry existing : checked) {
                if (Values.equal(existing.key(), key)) {
                    throw new IllegalArgumentException("Duplicate dictionary key in checkpoint");
                }
            }
            checked.add(entry);
        }
        long contentBytes = contentBytes(entries.size(), ResourceAccounting.DICT_ENTRY_BYTES);
        accounting.collectionGrown(0, contentBytes, entries.size());
        try {
            dictionary.restoreContents(checked, contentBytes, modificationCounter);
        } catch (RuntimeException | Error exception) {
            accounting.collectionGrown(contentBytes, 0, 0);
            throw exception;
        }
    }

    public RangeValue range(long start, long stop, long step) {
        if (step == 0) {
            throw new ValueError("Range step must not be zero");
        }
        BigInteger length = RangeValue.computeLength(start, stop, step);
        if (length.compareTo(BigInteger.valueOf(accounting.maxCollectionElements())) > 0) {
            throw new MemoryError("Range length exceeds the collection element limit: " + length);
        }
        accounting.objectAllocated(ResourceAccounting.RANGE_BYTES);
        try {
            RangeValue result = new RangeValue(identities.next(ValueKind.RANGE), start, stop, step);
            heap.registerAllocated(result, ResourceAccounting.RANGE_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.RANGE_BYTES);
            throw exception;
        }
    }

    public IteratorValue iterator(Value value) {
        Objects.requireNonNull(value, "value");
        if (value instanceof IteratorValue iterator) {
            return iterator;
        }
        if (value instanceof IterableValue iterable) {
            return iterable.iterator(this);
        }
        throw new TypeError("Value is not iterable: " + value.kind());
    }

    IteratorValue newListIterator(ListValue list) {
        accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
        try {
            IteratorValue result = new ListIterator(identities.next(ValueKind.ITERATOR), list);
            heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
            throw exception;
        }
    }

    IteratorValue newDictIterator(DictValue dictionary) {
        accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
        try {
            IteratorValue result = new DictIterator(identities.next(ValueKind.ITERATOR), dictionary);
            heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
            throw exception;
        }
    }

    IteratorValue newStringIterator(StringValue string) {
        accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
        try {
            IteratorValue result = new StringIterator(identities.next(ValueKind.ITERATOR), string, this);
            heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
            throw exception;
        }
    }

    IteratorValue newRangeIterator(RangeValue range) {
        accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
        try {
            IteratorValue result = new RangeIterator(identities.next(ValueKind.ITERATOR), range, this);
            heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error exception) {
            accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
            throw exception;
        }
    }

    public IteratorValue restoreIterator(IteratorState state) {
        Objects.requireNonNull(state, "state");
        accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
        try {
            IteratorValue result = state.restore(identities.next(ValueKind.ITERATOR), this);
            heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
            return result;
        } catch (RuntimeException | Error error) {
            accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
            throw error;
        }
    }

    private static long contentBytes(long elementCount, long elementBytes) {
        try {
            return Math.multiplyExact(elementCount, elementBytes);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Collection resource size overflow");
        }
    }

    private static long totalBytes(long headerBytes, long contentBytes) {
        try {
            return Math.addExact(headerBytes, contentBytes);
        } catch (ArithmeticException exception) {
            throw new OverflowError("Collection resource size overflow");
        }
    }
}
