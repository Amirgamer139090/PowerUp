package dev.powerup.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ManagedHeapTest {
    @Test
    void allocationAccountingDistinguishesHeapObjectsFromPrimitiveRecords() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        IntValue integer = runtime.integer(1);
        ListValue list = runtime.list();

        assertFalse(heap.isManaged(integer));
        assertTrue(heap.isAllocationTracked(integer));
        assertEquals(ValueKind.INT, heap.valueKind(integer).orElseThrow());
        assertTrue(heap.isManaged(list));
        assertEquals(1, heap.managedObjectCount());
        assertEquals(2, heap.trackedAllocationCount());
        assertEquals(ResourceAccounting.INT_BYTES + ResourceAccounting.LIST_HEADER_BYTES, heap.usedBytes());
    }

    @Test
    void stringsAreManagedImmutableObjects() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        StringValue string = runtime.string("managed");

        assertTrue(heap.isManaged(string));
        heap.collect(java.util.List.of(string));
        assertTrue(heap.isManaged(string));
        heap.collect(java.util.List.of());
        assertFalse(heap.isManaged(string));
        assertEquals(0, heap.usedBytes());
    }

    @Test
    void rootsRetainObjectsAndSweepReclaimsUnreachableAllocations() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue rooted = runtime.list();
        ListValue garbage = runtime.list();
        long before = heap.usedBytes();

        ManagedHeap.CollectionResult result = heap.collect(java.util.List.of(rooted));

        assertTrue(heap.isManaged(rooted));
        assertFalse(heap.isManaged(garbage));
        assertEquals(1, result.reclaimedObjects());
        assertEquals(before - ResourceAccounting.LIST_HEADER_BYTES, result.usedBytes());
        assertEquals(1, heap.reclaimedObjectCount());
        heap.validate();
    }

    @Test
    void cyclesAreMarkedIterativelyAndReclaimedTogether() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue left = runtime.list();
        ListValue right = runtime.list();
        left.add(right);
        right.add(left);

        heap.collect(java.util.List.of(left));
        assertTrue(heap.isManaged(left));
        assertTrue(heap.isManaged(right));

        heap.collect(java.util.List.of());
        assertFalse(heap.isManaged(left));
        assertFalse(heap.isManaged(right));
        assertEquals(0, heap.usedBytes());
        assertEquals(2, heap.reclaimedObjectCount());
        heap.validate();
    }

    @Test
    void sharedChildrenAndIteratorSourcesStayAliveWhileReachable() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue child = runtime.list(runtime.integer(7));
        ListValue parent = runtime.list(child);
        IteratorValue iterator = runtime.iterator(parent);

        heap.collect(java.util.List.of(iterator));
        assertTrue(heap.isManaged(iterator));
        assertTrue(heap.isManaged(parent));
        assertTrue(heap.isManaged(child));
        assertTrue(heap.isAllocationTracked(child.get(0)));

        heap.collect(java.util.List.of());
        assertFalse(heap.isManaged(iterator));
        assertFalse(heap.isManaged(parent));
        assertFalse(heap.isManaged(child));
        assertEquals(0, heap.usedBytes());
    }

    @Test
    void deepGraphsUseBoundedIterativeTraversal() {
        ResourceAccounting accounting = new ResourceAccounting(1_000_000);
        ManagedHeap heap = new ManagedHeap(accounting, 10_000, 100_000, 1);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue root = runtime.list();
        ListValue current = root;
        for (int index = 0; index < 2_000; index++) {
            ListValue next = runtime.list();
            current.add(next);
            current = next;
        }

        heap.collect(java.util.List.of(root));
        assertEquals(2_001, heap.managedObjectCount());
        heap.collect(java.util.List.of());
        assertEquals(0, heap.managedObjectCount());
        assertEquals(0, heap.usedBytes());
    }

    @Test
    void dictionaryAndLazyIteratorEdgesAreTraced() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        DictValue dictionary = runtime.dictionary();
        ListValue value = runtime.list();
        dictionary.put(runtime.string("key"), value);
        IteratorValue dictionaryIterator = runtime.iterator(dictionary);
        RangeValue range = runtime.range(0, 3, 1);
        IteratorValue rangeIterator = runtime.iterator(range);

        heap.collect(java.util.List.of(dictionaryIterator, rangeIterator));
        assertTrue(heap.isManaged(dictionary));
        assertTrue(heap.isManaged(value));
        assertTrue(heap.isManaged(range));

        heap.collect(java.util.List.of());
        assertEquals(0, heap.usedBytes());
    }

    @Test
    void exceptionContextAndMessageAreTracedWithoutDoubleRelease() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        GuestExceptionValue context = runtime.guestException(GuestExceptionType.VALUE_ERROR, "context");
        GuestExceptionValue exception = runtime.guestException(GuestExceptionType.RUNTIME_ERROR, "failure", context);

        heap.collect(java.util.List.of(exception));
        assertTrue(heap.isManaged(exception));
        assertTrue(heap.isManaged(context));
        assertTrue(heap.isAllocationTracked(exception.messageValue()));

        heap.collect(java.util.List.of());
        assertFalse(heap.isManaged(exception));
        assertFalse(heap.isManaged(context));
        assertEquals(0, heap.usedBytes());
        heap.validate();
    }

    @Test
    void repeatedCollectionIsIdempotentAndTracksStatistics() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        runtime.list();

        heap.collect(java.util.List.of());
        long used = heap.usedBytes();
        long reclaimed = heap.reclaimedObjectCount();
        heap.collect(java.util.List.of());

        assertEquals(used, heap.usedBytes());
        assertEquals(reclaimed, heap.reclaimedObjectCount());
        assertEquals(2, heap.collectionCount());
        assertEquals(0, heap.managedObjectCount());
    }

    @Test
    void allocationAndMarkingLimitsFailWithoutDamagingTheHeap() {
        ResourceAccounting accounting = new ResourceAccounting(100);
        ManagedHeap limitedObjects = new ManagedHeap(accounting, 1, 100, 1);
        limitedObjects.allocate(new Object(), 1, true, null);
        assertThrows(MemoryError.class, () -> limitedObjects.allocate(new Object(), 1, true, null));
        assertEquals(1, limitedObjects.usedBytes());

        ResourceAccounting markingAccounting = new ResourceAccounting(10_000);
        ManagedHeap limitedWork = new ManagedHeap(markingAccounting, 100, 1, 1);
        ValueRuntime runtime = new ValueRuntime(markingAccounting, new IdentityAllocator(1), limitedWork);
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2));
        long before = limitedWork.usedBytes();
        ManagedHeap.CollectionException error = assertThrows(ManagedHeap.CollectionException.class,
                () -> limitedWork.collect(java.util.List.of(list)));
        assertEquals(ManagedHeap.CollectionFailure.WORK_LIMIT_EXCEEDED, error.failure());
        assertTrue(limitedWork.isManaged(list));
        assertEquals(before, limitedWork.usedBytes());
        limitedWork.validate();
    }

    @Test
    void reentrantCollectionIsRejectedWithoutSweeping() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue list = runtime.list();
        heap.setRootProvider(sink -> heap.collect());

        ManagedHeap.CollectionException error = assertThrows(ManagedHeap.CollectionException.class, heap::collect);
        assertEquals(ManagedHeap.CollectionFailure.INVALID_HEAP, error.failure());
        assertTrue(heap.isManaged(list));
        heap.validate();
    }

    @Test
    void rootProviderFailureDoesNotSweepLiveObjects() {
        ResourceAccounting accounting = new ResourceAccounting(10_000);
        ManagedHeap heap = new ManagedHeap(accounting);
        ValueRuntime runtime = new ValueRuntime(accounting, new IdentityAllocator(1), heap);
        ListValue list = runtime.list();
        heap.setRootProvider(sink -> {
            throw new IllegalStateException("root failure");
        });

        assertThrows(ManagedHeap.CollectionException.class, heap::collect);
        assertTrue(heap.isManaged(list));
        assertEquals(ResourceAccounting.LIST_HEADER_BYTES, heap.usedBytes());
        heap.validate();
    }
}
