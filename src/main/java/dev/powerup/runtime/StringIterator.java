package dev.powerup.runtime;

import java.util.Objects;

final class StringIterator implements IteratorValue {
    private final ObjectIdentity identity;
    private final StringValue string;
    private final ValueRuntime runtime;
    private int index;

    StringIterator(ObjectIdentity identity, StringValue string, ValueRuntime runtime) {
        this(identity, string, runtime, 0);
    }

    StringIterator(ObjectIdentity identity, StringValue string, ValueRuntime runtime, int index) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.string = Objects.requireNonNull(string, "string");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.index = index;
    }

    @Override
    public Value next() {
        if (index >= string.length()) {
            throw new StopIteration();
        }
        int codePoint = string.internalCodePoint(index);
        Value result = runtime.string(new String(Character.toChars(codePoint)));
        index++;
        return result;
    }

    @Override
    public boolean hasNext() {
        return index < string.length();
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    StringValue source() {
        return string;
    }

    StringValue string() {
        return string;
    }

    int index() {
        return index;
    }
}
