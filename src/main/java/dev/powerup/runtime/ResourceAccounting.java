package dev.powerup.runtime;

public final class ResourceAccounting {
    public static final long INT_BYTES = 16;
    public static final long FLOAT_BYTES = 16;
    public static final long REFERENCE_BYTES = 8;
    public static final long STRING_HEADER_BYTES = 32;
    public static final long CODE_POINT_BYTES = 4;
    public static final long LIST_HEADER_BYTES = 24;
    public static final long DICT_HEADER_BYTES = 24;
    public static final long DICT_ENTRY_BYTES = 16;
    public static final long RANGE_BYTES = 32;
    public static final long ITERATOR_BYTES = 24;

    private final long limitBytes;
    private final long maxCollectionElements;
    private long usedBytes;

    public ResourceAccounting(long limitBytes) {
        this(limitBytes, 1_000_000);
    }

    public ResourceAccounting(long limitBytes, long maxCollectionElements) {
        if (limitBytes < 0) {
            throw new IllegalArgumentException("limitBytes must be non-negative");
        }
        if (maxCollectionElements < 0) {
            throw new IllegalArgumentException("maxCollectionElements must be non-negative");
        }
        this.limitBytes = limitBytes;
        this.maxCollectionElements = maxCollectionElements;
    }

    public static ResourceAccounting defaults() {
        return new ResourceAccounting(1_048_576, 1_000_000);
    }

    public long limitBytes() {
        return limitBytes;
    }

    public long maxCollectionElements() {
        return maxCollectionElements;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public long remainingBytes() {
        return limitBytes - usedBytes;
    }

    public void checkAllocation(long bytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("bytes must be non-negative");
        }
        if (bytes > remainingBytes()) {
            throw new MemoryError("Logical memory limit exceeded: used " + usedBytes + ", limit "
                    + limitBytes + ", requested " + bytes, limitBytes, usedBytes, bytes);
        }
    }

    public void objectAllocated(long bytes) {
        checkAllocation(bytes);
        usedBytes += bytes;
    }

    public void objectReleased(long bytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("bytes must be non-negative");
        }
        if (bytes > usedBytes) {
            throw new IllegalStateException("Cannot release more bytes than are allocated");
        }
        usedBytes -= bytes;
    }

    public void collectionGrown(long oldBytes, long newBytes, long newElementCount) {
        if (oldBytes < 0 || newBytes < 0) {
            throw new IllegalArgumentException("Collection bytes must be non-negative");
        }
        checkCollectionSize(newElementCount);
        if (newBytes >= oldBytes) {
            objectAllocated(newBytes - oldBytes);
        } else {
            objectReleased(oldBytes - newBytes);
        }
    }

    public void checkCollectionSize(long size) {
        if (size < 0) {
            throw new IllegalArgumentException("size must be non-negative");
        }
        if (size > maxCollectionElements) {
            throw new MemoryError("Collection element limit exceeded: requested " + size
                    + ", limit " + maxCollectionElements);
        }
    }

    public void checkStringMemory(long utf8Bytes, long codePointCount) {
        checkAllocation(stringBytes(utf8Bytes, codePointCount));
    }

    public void stringAllocated(long utf8Bytes, long codePointCount) {
        objectAllocated(stringBytes(utf8Bytes, codePointCount));
    }

    public static long stringBytes(long utf8Bytes, long codePointCount) {
        if (utf8Bytes < 0 || codePointCount < 0) {
            throw new IllegalArgumentException("String sizes must be non-negative");
        }
        try {
            return Math.addExact(STRING_HEADER_BYTES,
                    Math.addExact(utf8Bytes, Math.multiplyExact(codePointCount, CODE_POINT_BYTES)));
        } catch (ArithmeticException exception) {
            throw new OverflowError("String resource size overflow");
        }
    }
}
