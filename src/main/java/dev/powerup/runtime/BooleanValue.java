package dev.powerup.runtime;

public final class BooleanValue implements Value {
    public static final BooleanValue TRUE = new BooleanValue(true);
    public static final BooleanValue FALSE = new BooleanValue(false);

    private final boolean value;

    private BooleanValue(boolean value) {
        this.value = value;
    }

    public static BooleanValue of(boolean value) {
        return value ? TRUE : FALSE;
    }

    public boolean value() {
        return value;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.BOOL;
    }

    @Override
    public ObjectIdentity identity() {
        return ObjectIdentity.bool(value);
    }

    @Override
    public long resourceBytes() {
        return 0;
    }

    @Override
    public String toString() {
        return Boolean.toString(value);
    }
}
