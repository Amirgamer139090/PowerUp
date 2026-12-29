package dev.powerup.runtime.vm;

import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;
import java.util.Set;

final class VmBuiltin implements ReferenceValue {
    static final Set<String> SUPPORTED = Set.of("int", "iter", "len", "next", "close", "range", "print", "Exception", "RuntimeError",
            "TypeError", "ValueError", "NameError", "UnboundLocalError", "ZeroDivisionError", "OverflowError",
            "IndexError", "KeyError", "ImportError", "PermissionError", "MemoryError", "RecursionError",
            "StopIteration", "spawn", "cancel");
    static final long BYTES = 32;

    private final String name;
    private final ObjectIdentity identity;

    VmBuiltin(String name, ObjectIdentity identity) {
        this.name = Objects.requireNonNull(name, "name");
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    String name() {
        return name;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.REFERENCE;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return BYTES;
    }
}
