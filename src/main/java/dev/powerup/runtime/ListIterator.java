package dev.powerup.runtime;

import java.util.Objects;

final class ListIterator implements IteratorValue {
    private final ObjectIdentity identity;
    private final ListValue list;
    private final long expectedModificationCounter;
    private int index;

    ListIterator(ObjectIdentity identity, ListValue list) {
        this(identity, list, list.modificationCounter(), 0);
    }

    ListIterator(ObjectIdentity identity, ListValue list, long expectedModificationCounter, int index) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.list = Objects.requireNonNull(list, "list");
        this.expectedModificationCounter = expectedModificationCounter;
        this.index = index;
    }

    @Override
    public Value next() {
        checkValid();
        if (index >= list.size()) {
            throw new StopIteration();
        }
        return list.internalGet(index++);
    }

    @Override
    public boolean hasNext() {
        checkValid();
        return index < list.size();
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    ListValue source() {
        return list;
    }

    int index() {
        return index;
    }

    long expectedModificationCounter() {
        return expectedModificationCounter;
    }

    private void checkValid() {
        if (expectedModificationCounter != list.modificationCounter()) {
            throw new RuntimeError("List changed structurally during iteration");
        }
    }
}
