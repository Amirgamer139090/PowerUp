package dev.powerup.runtime;

import java.util.Objects;

final class DictIterator implements IteratorValue {
    private final ObjectIdentity identity;
    private final DictValue dictionary;
    private final long expectedModificationCounter;
    private int index;

    DictIterator(ObjectIdentity identity, DictValue dictionary) {
        this(identity, dictionary, dictionary.modificationCounter(), 0);
    }

    DictIterator(ObjectIdentity identity, DictValue dictionary, long expectedModificationCounter, int index) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.dictionary = Objects.requireNonNull(dictionary, "dictionary");
        this.expectedModificationCounter = expectedModificationCounter;
        this.index = index;
    }

    @Override
    public Value next() {
        checkValid();
        if (index >= dictionary.size()) {
            throw new StopIteration();
        }
        return dictionary.internalKey(index++);
    }

    @Override
    public boolean hasNext() {
        checkValid();
        return index < dictionary.size();
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    DictValue source() {
        return dictionary;
    }

    DictValue dictionary() {
        return dictionary;
    }

    int index() {
        return index;
    }

    long expectedModificationCounter() {
        return expectedModificationCounter;
    }

    private void checkValid() {
        if (expectedModificationCounter != dictionary.modificationCounter()) {
            throw new RuntimeError("Dictionary changed structurally during iteration");
        }
    }
}
