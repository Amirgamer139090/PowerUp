package dev.powerup.runtime;

public interface IteratorValue extends IterableValue {
    Value next();

    boolean hasNext();

    @Override
    default IteratorValue iterator(ValueRuntime runtime) {
        return this;
    }

    @Override
    default ValueKind kind() {
        return ValueKind.ITERATOR;
    }

    @Override
    default long resourceBytes() {
        return ResourceAccounting.ITERATOR_BYTES;
    }
}
