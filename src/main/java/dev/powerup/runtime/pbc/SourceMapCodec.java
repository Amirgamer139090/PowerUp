package dev.powerup.runtime.pbc;

import dev.powerup.language.SourceSpan;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic binary codec for {@link SourceMap} metadata (format {@code PSM1}).
 *
 * <p>All integers are big-endian. The encoding is canonical: entries are written in the sorted
 * order guaranteed by {@link SourceMap}, strings are UTF-8, and no padding is emitted, so encoding
 * the same map twice produces identical bytes. Decoding rejects wrong magic, unsupported versions,
 * nonzero flags, truncated records, trailing bytes, invalid UTF-8, invalid spans, overlapping
 * ranges, and metadata that exceeds {@link SourceMapLimits}. Decoding complexity is linear in the
 * number of entries and bounded by the configured limits.</p>
 */
public final class SourceMapCodec {
    private static final byte[] MAGIC = {'P', 'S', 'M', '1'};
    private static final int HEADER_SIZE = 4 + 2 + 2 + 4 + 2;
    private static final int ENTRY_FIXED_SIZE = 4 + 8 + 8 + 1 + 4 + 4 + 4 + 4 + 4 + 4 + 4 + 2;
    private static final int FLAG_SYNTHETIC = 1;

    private SourceMapCodec() {
    }

    public static byte[] encode(SourceMap map) {
        return encode(map, SourceMapLimits.defaults());
    }

    public static byte[] encode(SourceMap map, SourceMapLimits limits) {
        Objects.requireNonNull(map, "map");
        Objects.requireNonNull(limits, "limits");
        if (map.size() > limits.maxEntries()) {
            throw new SourceMapException("SOURCE_MAP_LIMIT", "Source-map entry count exceeds the "
                    + "configured limit", -1);
        }
        byte[] sourceId = utf8(map.sourceId());
        int size = HEADER_SIZE + sourceId.length;
        List<byte[]> spanIds = new ArrayList<>(map.size());
        for (SourceMapEntry entry : map.entries()) {
            byte[] spanId = utf8(entry.span().sourceId());
            spanIds.add(spanId);
            size = Math.addExact(size, ENTRY_FIXED_SIZE + spanId.length);
        }
        if (size > limits.maxBytes()) {
            throw new SourceMapException("SOURCE_MAP_LIMIT", "Source-map metadata exceeds the "
                    + "configured size limit", -1);
        }
        ByteBuffer output = ByteBuffer.allocate(size);
        output.put(MAGIC);
        output.putShort((short) SourceMap.FORMAT_VERSION);
        output.putShort((short) 0);
        output.putInt(map.size());
        putString(output, sourceId);
        for (int index = 0; index < map.size(); index++) {
            SourceMapEntry entry = map.entries().get(index);
            SourceSpan span = entry.span();
            output.putInt(entry.functionId());
            output.putLong(entry.startOffset());
            output.putLong(entry.endOffset());
            output.put((byte) (span.synthetic() ? FLAG_SYNTHETIC : 0));
            output.putInt(span.functionId());
            output.putInt(span.startOffset());
            output.putInt(span.endOffset());
            output.putInt(span.startLine());
            output.putInt(span.startColumn());
            output.putInt(span.endLine());
            output.putInt(span.endColumn());
            putString(output, spanIds.get(index));
        }
        return output.array();
    }

    public static SourceMap decode(byte[] bytes) {
        return decode(bytes, SourceMapLimits.defaults());
    }

    public static SourceMap decode(byte[] bytes, SourceMapLimits limits) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(limits, "limits");
        if (bytes.length > limits.maxBytes()) {
            throw new SourceMapException("SOURCE_MAP_LIMIT", "Source-map metadata exceeds the "
                    + "configured size limit", -1);
        }
        if (bytes.length < HEADER_SIZE) {
            throw new SourceMapException("SOURCE_MAP_TRUNCATED", "Source-map header is truncated",
                    bytes.length);
        }
        ByteBuffer input = ByteBuffer.wrap(bytes);
        byte[] magic = new byte[4];
        input.get(magic);
        for (int index = 0; index < MAGIC.length; index++) {
            if (magic[index] != MAGIC[index]) {
                throw new SourceMapException("SOURCE_MAP_MAGIC", "Invalid source-map magic", 0);
            }
        }
        int version = input.getShort() & 0xFFFF;
        if (version != SourceMap.FORMAT_VERSION) {
            throw new SourceMapException("SOURCE_MAP_VERSION", "Unsupported source-map version: "
                    + version, 4);
        }
        int flags = input.getShort() & 0xFFFF;
        if (flags != 0) {
            throw new SourceMapException("SOURCE_MAP_FLAGS", "Unsupported source-map flags: "
                    + flags, 6);
        }
        long entryCount = input.getInt() & 0xFFFFFFFFL;
        if (entryCount > limits.maxEntries()) {
            throw new SourceMapException("SOURCE_MAP_LIMIT", "Source-map entry count exceeds the "
                    + "configured limit", 8);
        }
        String sourceId = readString(input, bytes.length, "module");
        if (entryCount > input.remaining() / ENTRY_FIXED_SIZE) {
            throw new SourceMapException("SOURCE_MAP_TRUNCATED", "Source-map entries exceed the remaining payload",
                    input.position());
        }
        List<SourceMapEntry> entries = new ArrayList<>();
        for (long index = 0; index < entryCount; index++) {
            int entryOffset = input.position();
            if (bytes.length - input.position() < ENTRY_FIXED_SIZE) {
                throw new SourceMapException("SOURCE_MAP_TRUNCATED", "Source-map entry is "
                        + "truncated", entryOffset);
            }
            try {
                int functionId = input.getInt();
                long startOffset = input.getLong();
                long endOffset = input.getLong();
                int entryFlags = input.get() & 0xFF;
                if ((entryFlags & ~FLAG_SYNTHETIC) != 0) {
                    throw new SourceMapException("SOURCE_MAP_FLAGS", "Unsupported entry flags: "
                            + entryFlags, entryOffset + 20);
                }
                int spanFunctionId = input.getInt();
                int spanStart = input.getInt();
                int spanEnd = input.getInt();
                int startLine = input.getInt();
                int startColumn = input.getInt();
                int endLine = input.getInt();
                int endColumn = input.getInt();
                String spanSourceId = readString(input, bytes.length, "span");
                SourceSpan span = new SourceSpan(spanSourceId, spanFunctionId, spanStart, spanEnd,
                        startLine, startColumn, endLine, endColumn,
                        (entryFlags & FLAG_SYNTHETIC) != 0);
                entries.add(new SourceMapEntry(functionId, startOffset, endOffset, span));
            } catch (SourceMapException exception) {
                throw exception;
            } catch (IllegalArgumentException exception) {
                throw new SourceMapException("SOURCE_MAP_INVALID", "Invalid source-map entry: "
                        + exception.getMessage(), entryOffset);
            }
        }
        if (input.hasRemaining()) {
            throw new SourceMapException("SOURCE_MAP_TRAILING", "Trailing bytes after source-map "
                    + "entries", input.position());
        }
        try {
            return new SourceMap(version, sourceId, entries);
        } catch (SourceMapException exception) {
            throw exception;
        } catch (IllegalArgumentException exception) {
            throw new SourceMapException("SOURCE_MAP_INVALID", exception.getMessage(), -1);
        }
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void putString(ByteBuffer output, byte[] value) {
        if (value.length > 0xFFFF) {
            throw new SourceMapException("SOURCE_MAP_LIMIT", "Source identifier is too long", -1);
        }
        output.putShort((short) value.length);
        output.put(value);
    }

    private static String readString(ByteBuffer input, int totalLength, String what) {
        int position = input.position();
        if (totalLength - position < 2) {
            throw new SourceMapException("SOURCE_MAP_TRUNCATED", "Missing " + what
                    + " identifier length", position);
        }
        int length = input.getShort() & 0xFFFF;
        if (totalLength - input.position() < length) {
            throw new SourceMapException("SOURCE_MAP_TRUNCATED", "Truncated " + what
                    + " identifier", position);
        }
        byte[] bytes = new byte[length];
        input.get(bytes);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException exception) {
            throw new SourceMapException("SOURCE_MAP_UTF8", "Invalid UTF-8 in " + what
                    + " identifier", position);
        }
    }
}
