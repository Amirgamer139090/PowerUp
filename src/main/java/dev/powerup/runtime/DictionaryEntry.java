package dev.powerup.runtime;

import java.util.Objects;

public record DictionaryEntry(Value key, Value value) {
    public DictionaryEntry {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
    }
}
