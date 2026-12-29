package dev.powerup.runtime;

public interface Value {
    ValueKind kind();

    ObjectIdentity identity();

    long resourceBytes();
}
