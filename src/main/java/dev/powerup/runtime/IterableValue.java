package dev.powerup.runtime;

public interface IterableValue extends Value {
    IteratorValue iterator(ValueRuntime runtime);
}
