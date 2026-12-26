package dev.powerup.runtime;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class StringValue implements IterableValue {
    private final String value;
    private final int[] codePoints;
    private final long resourceBytes;
    private final long utf8Length;
    private final ObjectIdentity identity;

    private StringValue(String value, int[] codePoints, long resourceBytes, long utf8Length) {
        this.value = value;
        this.codePoints = codePoints;
        this.resourceBytes = resourceBytes;
        this.utf8Length = utf8Length;
        this.identity = ObjectIdentity.string(value);
    }

    static StringValue create(ValueRuntime runtime, String value) {
        Objects.requireNonNull(runtime, "runtime");
        Objects.requireNonNull(value, "value");
        int codePointCount = validateAndCount(value);
        long utf8Length = utf8Length(value);
        long resourceBytes = ResourceAccounting.stringBytes(utf8Length, codePointCount);
        runtime.accounting().checkStringMemory(utf8Length, codePointCount);
        int[] codePoints = value.codePoints().toArray();
        runtime.accounting().stringAllocated(utf8Length, codePointCount);
        try {
            return new StringValue(value, codePoints, resourceBytes, utf8Length);
        } catch (RuntimeException | Error exception) {
            runtime.accounting().objectReleased(resourceBytes);
            throw exception;
        }
    }

    private static int validateAndCount(String value) {
        int count = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw new ValueError("String contains an unpaired high surrogate");
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                throw new ValueError("String contains an unpaired low surrogate");
            }
            count++;
        }
        return count;
    }

    private static long utf8Length(String value) {
        long length = 0;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            long bytes = switch (codePoint) {
                case 0 -> 1;
                default -> codePoint <= 0x7F ? 1 : codePoint <= 0x7FF ? 2 : codePoint <= 0xFFFF ? 3 : 4;
            };
            try {
                length = Math.addExact(length, bytes);
            } catch (ArithmeticException exception) {
                throw new OverflowError("UTF-8 string size overflow");
            }
            offset += Character.charCount(codePoint);
        }
        return length;
    }

    public String value() {
        return value;
    }

    public int length() {
        return codePoints.length;
    }

    public boolean isEmpty() {
        return codePoints.length == 0;
    }

    public int codePoint(long index) {
        return codePoints[Values.normalizeIndex(index, codePoints.length)];
    }

    public int codePoint(Value index) {
        if (!(index instanceof IntValue integer)) {
            throw new TypeError("String index must be int");
        }
        return codePoint(integer.value());
    }

    int internalCodePoint(int index) {
        return codePoints[index];
    }

    public int[] codePoints() {
        return codePoints.clone();
    }

    public long utf8Length() {
        return utf8Length;
    }

    public byte[] utf8Bytes() {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    public StringValue slice(ValueRuntime runtime, long start, long stop) {
        return slice(runtime, start, stop, 1);
    }

    public StringValue slice(ValueRuntime runtime, long start, long stop, long step) {
        Objects.requireNonNull(runtime, "runtime");
        if (step == 0) {
            throw new ValueError("Slice step must not be zero");
        }
        long length = codePoints.length;
        long normalizedStart = normalizeSliceIndex(start, length, step);
        long normalizedStop = normalizeSliceIndex(stop, length, step);
        int[] result = new int[codePoints.length];
        int count = 0;
        long index = normalizedStart;
        while (step > 0 ? index < normalizedStop : index > normalizedStop) {
            result[count++] = codePoints[(int) index];
            try {
                index = Math.addExact(index, step);
            } catch (ArithmeticException exception) {
                break;
            }
        }
        return runtime.string(new String(result, 0, count));
    }

    private static long normalizeSliceIndex(long index, long length, long step) {
        long normalized = index;
        if (normalized < 0) {
            normalized += length;
        }
        if (step > 0) {
            return Math.max(0, Math.min(length, normalized));
        }
        if (normalized < 0) {
            return -1;
        }
        if (normalized >= length) {
            return length - 1;
        }
        return normalized;
    }

    @Override
    public IteratorValue iterator(ValueRuntime runtime) {
        return runtime.newStringIterator(this);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.STRING;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    @Override
    public String toString() {
        return value;
    }
}
