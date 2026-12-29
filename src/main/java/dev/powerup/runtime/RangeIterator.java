package dev.powerup.runtime;

import java.util.Objects;

final class RangeIterator implements IteratorValue {
    private final ObjectIdentity identity;
    private final RangeValue range;
    private final ValueRuntime runtime;
    private long current;
    private boolean exhausted;

    RangeIterator(ObjectIdentity identity, RangeValue range, ValueRuntime runtime) {
        this(identity, range, runtime, range.start(), range.step() > 0 ? range.start() >= range.stop()
                : range.start() <= range.stop());
    }

    RangeIterator(ObjectIdentity identity, RangeValue range, ValueRuntime runtime, long current, boolean exhausted) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.range = Objects.requireNonNull(range, "range");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.current = current;
        this.exhausted = exhausted;
    }

    @Override
    public Value next() {
        if (exhausted) {
            throw new StopIteration();
        }
        long result = current;
        Value value = runtime.integer(result);
        long next;
        try {
            next = Math.addExact(current, range.step());
        } catch (ArithmeticException exception) {
            exhausted = true;
            return value;
        }
        if (range.step() > 0 ? next >= range.stop() : next <= range.stop()) {
            exhausted = true;
        } else {
            current = next;
        }
        return value;
    }

    @Override
    public boolean hasNext() {
        return !exhausted;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    RangeValue source() {
        return range;
    }

    RangeValue range() {
        return range;
    }

    long current() {
        return current;
    }

    boolean exhausted() {
        return exhausted;
    }
}
