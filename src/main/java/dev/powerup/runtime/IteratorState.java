package dev.powerup.runtime;

import java.util.Objects;

public final class IteratorState {
    public enum Kind {
        LIST,
        DICT,
        STRING,
        RANGE
    }

    private final Kind kind;
    private final Value source;
    private final long position;
    private final long expectedModificationCounter;
    private final boolean exhausted;

    private IteratorState(Kind kind, Value source, long position, long expectedModificationCounter, boolean exhausted) {
        this.kind = kind;
        this.source = source;
        this.position = position;
        this.expectedModificationCounter = expectedModificationCounter;
        this.exhausted = exhausted;
    }

    public static IteratorState of(Kind kind, Value source, long position, long expectedModificationCounter,
                                   boolean exhausted) {
        return new IteratorState(Objects.requireNonNull(kind, "kind"), Objects.requireNonNull(source, "source"),
                position, expectedModificationCounter, exhausted);
    }

    public static IteratorState capture(IteratorValue iterator) {
        Objects.requireNonNull(iterator, "iterator");
        if (iterator instanceof ListIterator list) {
            return new IteratorState(Kind.LIST, list.source(), list.index(), list.expectedModificationCounter(), false);
        }
        if (iterator instanceof DictIterator dictionary) {
            return new IteratorState(Kind.DICT, dictionary.dictionary(), dictionary.index(),
                    dictionary.expectedModificationCounter(), false);
        }
        if (iterator instanceof StringIterator string) {
            return new IteratorState(Kind.STRING, string.string(), string.index(), 0, false);
        }
        if (iterator instanceof RangeIterator range) {
            return new IteratorState(Kind.RANGE, range.range(), range.current(), 0, range.exhausted());
        }
        throw new IllegalArgumentException("Unsupported iterator implementation");
    }

    public Kind kind() {
        return kind;
    }

    public Value source() {
        return source;
    }

    public long position() {
        return position;
    }

    public long expectedModificationCounter() {
        return expectedModificationCounter;
    }

    public boolean exhausted() {
        return exhausted;
    }

    IteratorValue restore(ObjectIdentity identity, ValueRuntime runtime) {
        return switch (kind) {
            case LIST -> new ListIterator(identity, (ListValue) source, expectedModificationCounter, (int) position);
            case DICT -> new DictIterator(identity, (DictValue) source, expectedModificationCounter, (int) position);
            case STRING -> new StringIterator(identity, (StringValue) source, runtime, (int) position);
            case RANGE -> new RangeIterator(identity, (RangeValue) source, runtime, position, exhausted);
        };
    }
}
