package dev.powerup.language;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public record BuiltinRegistry(Set<String> names) {
    public BuiltinRegistry {
        Objects.requireNonNull(names, "names");
        TreeSet<String> sorted = new TreeSet<>();
        for (String name : names) {
            Objects.requireNonNull(name, "name");
            if (name.isBlank()) {
                throw new IllegalArgumentException("built-in names must not be blank");
            }
            sorted.add(name);
        }
        names = Collections.unmodifiableSet(sorted);
    }

    public static BuiltinRegistry defaults() {
        return new BuiltinRegistry(Set.of("int", "iter", "len", "next", "close", "range", "print", "Exception", "RuntimeError",
                "TypeError", "ValueError", "NameError", "UnboundLocalError", "ZeroDivisionError", "OverflowError",
                "IndexError", "KeyError", "ImportError", "PermissionError", "MemoryError", "RecursionError",
                "StopIteration", "powerup", "spawn", "cancel"));
    }

    public boolean contains(String name) {
        return name != null && names.contains(name);
    }
}
