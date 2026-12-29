package dev.powerup.runtime;

public final class FloatValue implements Value {
    private final double value;

    FloatValue(double value) {
        this.value = value;
    }

    public double value() {
        return value;
    }

    public boolean isNaN() {
        return Double.isNaN(value);
    }

    public boolean isInfinite() {
        return Double.isInfinite(value);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.FLOAT;
    }

    @Override
    public ObjectIdentity identity() {
        return ObjectIdentity.floating(value);
    }

    @Override
    public long resourceBytes() {
        return ResourceAccounting.FLOAT_BYTES;
    }

    @Override
    public String toString() {
        return Double.toString(value);
    }
}
