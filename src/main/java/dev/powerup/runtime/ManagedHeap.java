package dev.powerup.runtime;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;

public final class ManagedHeap {
    public static final long DEFAULT_MAX_OBJECTS = 1_000_000;
    public static final long DEFAULT_MAX_MARK_WORK = 8_000_000;

    @FunctionalInterface
    public interface ReferenceSink {
        void accept(Object reference);
    }

    @FunctionalInterface
    public interface ReferenceSource {
        void collect(ReferenceSink sink);
    }

    @FunctionalInterface
    public interface RootProvider {
        void collectRoots(ReferenceSink sink);
    }

    public enum CollectionFailure {
        ROOT_PROVIDER_FAILED,
        REFERENCE_SOURCE_FAILED,
        WORK_LIMIT_EXCEEDED,
        INVALID_HEAP
    }

    public static final class CollectionException extends RuntimeException {
        private final CollectionFailure failure;

        private CollectionException(CollectionFailure failure, String message) {
            super(message);
            this.failure = failure;
        }

        private CollectionException(CollectionFailure failure, String message, Throwable cause) {
            super(message, cause);
            this.failure = failure;
        }

        public CollectionFailure failure() {
            return failure;
        }
    }

    public record CollectionResult(int markedObjects, int reclaimedObjects, int reclaimedAllocations,
                                   long usedBytes) {
    }

    private static final class Allocation {
        private final Object owner;
        private final long bytes;
        private final boolean heapObject;
        private final ValueKind kind;
        private final ReferenceSource source;
        private final Runnable cleanup;
        private boolean active = true;
        private boolean marked;

        private Allocation(Object owner, long bytes, boolean heapObject, ReferenceSource source, Runnable cleanup) {
            this.owner = owner;
            this.bytes = bytes;
            this.heapObject = heapObject;
            this.kind = owner instanceof Value value ? value.kind() : null;
            this.source = source;
            this.cleanup = cleanup;
        }
    }

    private final ResourceAccounting accounting;
    private final long maxObjects;
    private final long maxMarkWork;
    private final IdentityHashMap<Object, Allocation> byOwner = new IdentityHashMap<>();
    private final ArrayList<Allocation> records = new ArrayList<>();
    private RootProvider rootProvider;
    private int activeCount;
    private int managedCount;
    private long allocatedObjects;
    private long reclaimedObjects;
    private long reclaimedAllocations;
    private long collectionCount;
    private long peakBytes;
    private long collectionThreshold;
    private long lastObservedUsage;
    private boolean collectionRequested;
    private boolean collecting;

    public ManagedHeap() {
        this(ResourceAccounting.defaults());
    }

    public ManagedHeap(ResourceAccounting accounting) {
        this(accounting, DEFAULT_MAX_OBJECTS, DEFAULT_MAX_MARK_WORK, defaultThreshold(accounting));
    }

    public ManagedHeap(ResourceAccounting accounting, long maxObjects, long maxMarkWork,
                       long collectionThreshold) {
        this.accounting = Objects.requireNonNull(accounting, "accounting");
        if (maxObjects < 0 || maxMarkWork < 0 || collectionThreshold <= 0) {
            throw new IllegalArgumentException("Heap limits must be positive and thresholds must be greater than zero");
        }
        this.maxObjects = maxObjects;
        this.maxMarkWork = maxMarkWork;
        this.collectionThreshold = collectionThreshold;
        this.lastObservedUsage = accounting.usedBytes();
        this.peakBytes = accounting.usedBytes();
    }

    private static long defaultThreshold(ResourceAccounting accounting) {
        Objects.requireNonNull(accounting, "accounting");
        if (accounting.limitBytes() == 0) {
            return 1;
        }
        return Math.max(1, accounting.limitBytes() / 4);
    }

    public ResourceAccounting accounting() {
        return accounting;
    }

    public void setRootProvider(RootProvider rootProvider) {
        if (collecting) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Root provider cannot be changed during collection");
        }
        this.rootProvider = rootProvider;
    }

    public void allocate(Object owner, long bytes, boolean heapObject, ReferenceSource source) {
        accounting.checkAllocation(bytes);
        accounting.objectAllocated(bytes);
        boolean registered = false;
        try {
            registerAllocated(owner, bytes, heapObject, source);
            registered = true;
        } finally {
            if (!registered) {
                accounting.objectReleased(bytes);
            }
        }
    }

    public void registerAllocated(Object owner, long bytes, boolean heapObject, ReferenceSource source) {
        registerAllocated(owner, bytes, heapObject, source, null);
    }

    public void registerAllocated(Object owner, long bytes, boolean heapObject, ReferenceSource source,
                                  Runnable cleanup) {
        if (collecting) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Allocation cannot be registered during collection");
        }
        Objects.requireNonNull(owner, "owner");
        if (bytes < 0) {
            throw new IllegalArgumentException("bytes must be non-negative");
        }
        if (byOwner.containsKey(owner)) {
            throw new IllegalArgumentException("Object is already registered with the managed heap");
        }
        if (activeCount >= maxObjects) {
            throw new MemoryError("Managed heap object limit exceeded: " + maxObjects,
                    accounting.limitBytes(), accounting.usedBytes(), maxObjects - activeCount);
        }
        Allocation allocation = new Allocation(owner, bytes, heapObject, source, cleanup);
        byOwner.put(owner, allocation);
        records.add(allocation);
        activeCount++;
        if (heapObject) {
            managedCount++;
            allocatedObjects++;
        }
        noteUsage();
    }

    public boolean unregister(Object owner) {
        if (collecting) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Allocation cannot be unregistered during collection");
        }
        Allocation allocation = byOwner.remove(owner);
        if (allocation == null) {
            return false;
        }
        allocation.active = false;
        activeCount--;
        if (allocation.heapObject) {
            managedCount--;
        }
        if (records.size() >= 64 && records.size() - activeCount >= records.size() / 2) {
            compact();
        }
        noteUsage();
        return true;
    }

    public boolean isManaged(Object owner) {
        Allocation allocation = byOwner.get(owner);
        return allocation != null && allocation.heapObject;
    }

    public boolean isAllocationTracked(Object owner) {
        Allocation allocation = byOwner.get(owner);
        return allocation != null && allocation.active;
    }

    public Optional<ValueKind> valueKind(Object owner) {
        Allocation allocation = byOwner.get(owner);
        if (allocation == null || !allocation.active || allocation.kind == null) {
            return Optional.empty();
        }
        return Optional.of(allocation.kind);
    }

    public int managedObjectCount() {
        return managedCount;
    }

    public int trackedAllocationCount() {
        return activeCount;
    }

    public long allocatedObjectCount() {
        return allocatedObjects;
    }

    public long reclaimedObjectCount() {
        return reclaimedObjects;
    }

    public long reclaimedAllocationCount() {
        return reclaimedAllocations;
    }

    public long collectionCount() {
        return collectionCount;
    }

    public long usedBytes() {
        return accounting.usedBytes();
    }

    public long peakBytes() {
        noteUsage();
        return peakBytes;
    }

    public long ownedBytes() {
        long total = 0;
        for (Allocation allocation : records) {
            if (allocation.active) {
                total = Math.addExact(total, ownedBytes(allocation));
            }
        }
        return total;
    }

    public boolean collectionRequested() {
        noteUsage();
        return collectionRequested;
    }

    public CollectionResult collectIfRequested() {
        noteUsage();
        return collectionRequested ? collect() : null;
    }

    public CollectionResult collect() {
        return collectInternal(rootProvider);
    }

    public CollectionResult collect(Iterable<?> roots) {
        Objects.requireNonNull(roots, "roots");
        return collectInternal(sink -> {
            for (Object root : roots) {
                sink.accept(root);
            }
        });
    }

    public void validate() {
        int active = 0;
        int managed = 0;
        long owned = 0;
        for (Allocation allocation : records) {
            if (!allocation.active) {
                continue;
            }
            active++;
            if (allocation.heapObject) {
                managed++;
            }
            long bytes = ownedBytes(allocation);
            if (bytes < 0) {
                throw new CollectionException(CollectionFailure.INVALID_HEAP, "Negative managed allocation size");
            }
            owned = Math.addExact(owned, bytes);
        }
        if (active != activeCount || managed != managedCount || byOwner.size() != activeCount) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP, "Managed heap indexes are inconsistent");
        }
        if (owned > accounting.usedBytes()) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Managed allocations own more bytes than ResourceAccounting contains");
        }
    }

    public void noteUsage() {
        long used = accounting.usedBytes();
        peakBytes = Math.max(peakBytes, used);
        if (used > lastObservedUsage && used >= collectionThreshold) {
            collectionRequested = true;
        }
        lastObservedUsage = used;
    }

    private CollectionResult collectInternal(RootProvider provider) {
        if (collecting) {
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Managed heap collection cannot be reentered");
        }
        collecting = true;
        try {
            return collectInternalBounded(provider);
        } finally {
            collecting = false;
        }
    }

    private CollectionResult collectInternalBounded(RootProvider provider) {
        noteUsage();
        for (Allocation allocation : records) {
            if (allocation.active) {
                allocation.marked = false;
            }
        }
        ArrayDeque<Object> pending = new ArrayDeque<>();
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        long[] work = new long[1];
        ReferenceSink sink = reference -> enqueueRootOrReference(reference, pending, seen, work, false);
        if (provider != null) {
            try {
                provider.collectRoots(reference -> enqueueRootOrReference(reference, pending, seen, work, true));
            } catch (CollectionException error) {
                clearMarks();
                throw error;
            } catch (RuntimeException error) {
                clearMarks();
                throw new CollectionException(CollectionFailure.ROOT_PROVIDER_FAILED,
                        "Managed heap root discovery failed", error);
            }
        }
        try {
            while (!pending.isEmpty()) {
                Object current = pending.removeFirst();
                Allocation allocation = byOwner.get(current);
                if (allocation != null && allocation.active) {
                    if (allocation.marked) {
                        continue;
                    }
                    allocation.marked = true;
                }
                ReferenceSource source = allocation != null && allocation.active ? allocation.source : null;
                if (source == null) {
                    source = valueSource(current);
                }
                if (source != null) {
                    source.collect(sink);
                }
            }
            return sweep();
        } catch (CollectionException error) {
            clearMarks();
            throw error;
        } catch (RuntimeException error) {
            clearMarks();
            throw new CollectionException(CollectionFailure.REFERENCE_SOURCE_FAILED,
                    "Managed heap reference discovery failed", error);
        }
    }

    private void enqueueRootOrReference(Object reference, ArrayDeque<Object> pending,
                                        IdentityHashMap<Object, Boolean> seen, long[] work, boolean root) {
        if (reference == null || seen.put(reference, Boolean.TRUE) != null) {
            return;
        }
        if (root && !byOwner.containsKey(reference) && !(reference instanceof Value)) {
            throw new CollectionException(CollectionFailure.ROOT_PROVIDER_FAILED,
                    "Root provider returned an unregistered non-value object");
        }
        if (work[0] >= maxMarkWork) {
            throw new CollectionException(CollectionFailure.WORK_LIMIT_EXCEEDED,
                    "Managed heap marking work limit exceeded: " + maxMarkWork);
        }
        work[0]++;
        pending.addLast(reference);
    }

    private CollectionResult sweep() {
        for (Allocation allocation : records) {
            if (allocation.active && !allocation.marked && allocation.cleanup != null) {
                allocation.cleanup.run();
            }
        }
        int markedObjects = 0;
        long releaseBytes = 0;
        for (Allocation allocation : records) {
            if (!allocation.active) {
                continue;
            }
            if (allocation.marked) {
                if (allocation.heapObject) {
                    markedObjects++;
                }
                continue;
            }
            releaseBytes = Math.addExact(releaseBytes, ownedBytes(allocation));
        }
        if (releaseBytes > accounting.usedBytes()) {
            clearMarks();
            throw new CollectionException(CollectionFailure.INVALID_HEAP,
                    "Sweep release exceeds ResourceAccounting ownership");
        }
        int reclaimedObjectsThisCollection = 0;
        int reclaimedAllocationsThisCollection = 0;
        for (Allocation allocation : records) {
            if (!allocation.active || allocation.marked) {
                continue;
            }
            long bytes = ownedBytes(allocation);
            allocation.active = false;
            allocation.marked = false;
            byOwner.remove(allocation.owner);
            activeCount--;
            reclaimedAllocationsThisCollection++;
            if (allocation.heapObject) {
                managedCount--;
                reclaimedObjects++;
                reclaimedObjectsThisCollection++;
            }
            if (bytes > 0) {
                accounting.objectReleased(bytes);
            }
        }
        reclaimedAllocations += reclaimedAllocationsThisCollection;
        for (Allocation allocation : records) {
            if (allocation.active) {
                allocation.marked = false;
            }
        }
        compact();
        collectionCount++;
        collectionRequested = false;
        lastObservedUsage = accounting.usedBytes();
        collectionThreshold = nextThreshold(collectionThreshold, lastObservedUsage);
        return new CollectionResult(markedObjects, reclaimedObjectsThisCollection,
                reclaimedAllocationsThisCollection, accounting.usedBytes());
    }

    private long nextThreshold(long current, long used) {
        long doubled = current > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : current * 2;
        long minimum = used == Long.MAX_VALUE ? Long.MAX_VALUE : used + 1;
        long desired = Math.max(doubled, minimum);
        long limit = accounting.limitBytes();
        long reserve = Math.max(1, Math.min(256, limit / 16));
        long maximum = Math.max(1, limit - reserve);
        return Math.min(desired, maximum);
    }

    private void clearMarks() {
        for (Allocation allocation : records) {
            allocation.marked = false;
        }
    }

    private void compact() {
        if (activeCount == records.size()) {
            return;
        }
        ArrayList<Allocation> activeRecords = new ArrayList<>(activeCount);
        for (Allocation allocation : records) {
            if (allocation.active) {
                activeRecords.add(allocation);
            }
        }
        records.clear();
        records.addAll(activeRecords);
    }

    private long ownedBytes(Allocation allocation) {
        if (allocation.owner instanceof GuestExceptionValue) {
            return GuestExceptionValue.HEADER_BYTES;
        }
        if (allocation.owner instanceof Value value) {
            return value.resourceBytes();
        }
        return allocation.bytes;
    }

    private ReferenceSource valueSource(Object object) {
        if (!(object instanceof Value value)) {
            return null;
        }
        if (value instanceof ListValue list) {
            return sink -> {
                for (int index = 0; index < list.size(); index++) {
                    sink.accept(list.internalGet(index));
                }
            };
        }
        if (value instanceof DictValue dictionary) {
            return sink -> {
                for (int index = 0; index < dictionary.size(); index++) {
                    sink.accept(dictionary.internalKey(index));
                    sink.accept(dictionary.internalValue(index));
                }
            };
        }
        if (value instanceof GuestExceptionValue exception) {
            return sink -> {
                sink.accept(exception.messageValue());
                exception.context().ifPresent(sink::accept);
            };
        }
        if (value instanceof ListIterator iterator) {
            return sink -> sink.accept(iterator.source());
        }
        if (value instanceof DictIterator iterator) {
            return sink -> sink.accept(iterator.source());
        }
        if (value instanceof StringIterator iterator) {
            return sink -> sink.accept(iterator.source());
        }
        if (value instanceof RangeIterator iterator) {
            return sink -> sink.accept(iterator.source());
        }
        if (value instanceof HeapReferenceValue references) {
            return references::collectReferences;
        }
        return sink -> {
        };
    }
}
