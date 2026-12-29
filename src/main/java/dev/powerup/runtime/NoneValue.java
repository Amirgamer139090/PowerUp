package dev.powerup.runtime;

public enum NoneValue implements Value {
    INSTANCE;

    @Override
    public ValueKind kind() {
        return ValueKind.NONE;
    }

    @Override
    public ObjectIdentity identity() {
        return ObjectIdentity.none();
    }

    @Override
    public long resourceBytes() {
        return 0;
    }

    @Override
    public String toString() {
        return "None";
    }
}
