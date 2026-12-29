package dev.powerup.runtime;

public final class IntValue implements Value {
    private final long value;

    IntValue(long value) {
        this.value = value;
    }

    public long value() {
        return value;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.INT;
    }

    @Override
    public ObjectIdentity identity() {
        return ObjectIdentity.integer(value);
    }

    @Override
    public long resourceBytes() {
        return ResourceAccounting.INT_BYTES;
    }

    @Override
    public String toString() {
        return Long.toString(value);
    }
}
