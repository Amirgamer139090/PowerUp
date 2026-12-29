package dev.powerup.runtime;

import java.math.BigInteger;
import java.util.Objects;

public final class RangeValue implements IterableValue {
    private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);

    private final ObjectIdentity identity;
    private final long start;
    private final long stop;
    private final long step;

    RangeValue(ObjectIdentity identity, long start, long stop, long step) {
        this.identity = Objects.requireNonNull(identity, "identity");
        if (step == 0) {
            throw new ValueError("Range step must not be zero");
        }
        this.start = start;
        this.stop = stop;
        this.step = step;
    }

    public long start() {
        return start;
    }

    public long stop() {
        return stop;
    }

    public long step() {
        return step;
    }

    public long length() {
        BigInteger length = computeLength(start, stop, step);
        return length.compareTo(MAX_LONG) >= 0 ? Long.MAX_VALUE : length.longValue();
    }

    public boolean hasLengthBeyond(long limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("limit must be non-negative");
        }
        return computeLength(start, stop, step).compareTo(BigInteger.valueOf(limit)) > 0;
    }

    static BigInteger computeLength(long start, long stop, long step) {
        if (step == 0) {
            throw new ValueError("Range step must not be zero");
        }
        if (step > 0) {
            if (start >= stop) {
                return BigInteger.ZERO;
            }
            BigInteger distance = BigInteger.valueOf(stop).subtract(BigInteger.valueOf(start));
            BigInteger positiveStep = BigInteger.valueOf(step);
            return distance.add(positiveStep).subtract(BigInteger.ONE).divide(positiveStep);
        }
        if (start <= stop) {
            return BigInteger.ZERO;
        }
        BigInteger distance = BigInteger.valueOf(start).subtract(BigInteger.valueOf(stop));
        BigInteger positiveStep = BigInteger.valueOf(step).negate();
        return distance.add(positiveStep).subtract(BigInteger.ONE).divide(positiveStep);
    }

    @Override
    public IteratorValue iterator(ValueRuntime runtime) {
        return runtime.newRangeIterator(this);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.RANGE;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return ResourceAccounting.RANGE_BYTES;
    }

    @Override
    public String toString() {
        return "range(start=" + start + ", stop=" + stop + ", step=" + step + ")";
    }
}
