package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.pkg.SemanticVersion;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;

/**
 * Strict, versioned, deterministic boot-catalog codec.
 *
 * <p>Format (version 1, all integers big-endian unless noted):
 * <pre>
 *   magic "BTC1" | version u8 | flags u8 (must be 0) | entryCount u16 | generation u64
 *   defaultEntryId string (u16 length; length 0 means explicit no-default)
 *   entries... (in catalog order)
 *   sha256: 32 bytes over every preceding byte
 *   crc32: 4 bytes little-endian over every preceding byte (including sha256)
 * </pre>
 *
 * <p>Strings are u16 length-prefixed strict UTF-8. Sets are encoded sorted for
 * deterministic output. Decoding rejects unsupported versions, invalid flags,
 * truncation, trailing data, invalid UTF-8, duplicate identifiers, unknown enum
 * values, hash/CRC mismatches, and records larger than
 * {@link BootCatalog#MAX_CATALOG_BYTES}. A corrupt record is never decoded into
 * an empty valid catalog.
 */
public final class BootCatalogCodec {
    public static final int FORMAT_VERSION = 1;
    private static final byte[] MAGIC = {'B', 'T', 'C', '1'};
    private static final int SHA256_BYTES = 32;
    private static final int CRC_BYTES = 4;
    private static final int HEADER_BYTES = 4 + 1 + 1 + 2 + 8;

    private BootCatalogCodec() {
    }

    public static byte[] encode(BootCatalog catalog) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeBytes(out, MAGIC);
        out.write(FORMAT_VERSION);
        out.write(0);
        writeU16(out, catalog.entries().size());
        writeU64(out, catalog.generation());
        if (catalog.defaultEntryId().isPresent()) {
            writeString(out, catalog.defaultEntryId().orElseThrow().value());
        } else {
            writeU16(out, 0);
        }
        for (BootEntry entry : catalog.entries()) {
            writeEntry(out, entry);
        }
        byte[] body = out.toByteArray();
        byte[] hash = sha256(body);
        out.writeBytes(hash);
        CRC32 crc = new CRC32();
        crc.update(body);
        crc.update(hash);
        writeU32LE(out, crc.getValue());
        byte[] encoded = out.toByteArray();
        if (encoded.length > BootCatalog.MAX_CATALOG_BYTES) {
            throw new IllegalArgumentException("Encoded catalog exceeds maximum size");
        }
        return encoded;
    }

    public static BootCatalog decode(byte[] record) {
        if (record == null) {
            throw new IllegalArgumentException("Catalog record is null");
        }
        if (record.length > BootCatalog.MAX_CATALOG_BYTES) {
            throw new IllegalArgumentException("Catalog record exceeds maximum size");
        }
        if (record.length < HEADER_BYTES + 2 + SHA256_BYTES + CRC_BYTES) {
            throw new IllegalArgumentException("Catalog record is truncated");
        }
        int bodyLength = record.length - SHA256_BYTES - CRC_BYTES;
        byte[] body = new byte[bodyLength];
        System.arraycopy(record, 0, body, 0, bodyLength);
        byte[] expectedHash = new byte[SHA256_BYTES];
        System.arraycopy(record, bodyLength, expectedHash, 0, SHA256_BYTES);
        if (!MessageDigest.isEqual(expectedHash, sha256(body))) {
            throw new IllegalArgumentException("Catalog SHA-256 mismatch");
        }
        long expectedCrc = readU32LE(record, record.length - CRC_BYTES);
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - CRC_BYTES);
        if (crc.getValue() != expectedCrc) {
            throw new IllegalArgumentException("Catalog CRC mismatch");
        }

        Reader reader = new Reader(body);
        reader.expectMagic();
        int version = reader.u8();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported catalog version: " + version);
        }
        int flags = reader.u8();
        if (flags != 0) {
            throw new IllegalArgumentException("Unsupported catalog flags");
        }
        int entryCount = reader.u16();
        if (entryCount > BootCatalog.MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many boot entries");
        }
        long generation = reader.u64();
        String defaultId = reader.string();
        List<BootEntry> entries = new ArrayList<>(entryCount);
        for (int i = 0; i < entryCount; i++) {
            entries.add(readEntry(reader));
        }
        reader.requireEnd();
        Optional<BootEntryId> defaultEntryId = defaultId.isEmpty()
                ? Optional.empty() : Optional.of(BootEntryId.of(defaultId));
        try {
            return new BootCatalog(generation, entries, defaultEntryId);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid catalog content: " + error.getMessage());
        }
    }

    /** Validates a record without throwing on content problems. */
    public static BootCatalogValidationResult validate(byte[] record) {
        try {
            BootCatalog catalog = decode(record);
            return catalog.validate();
        } catch (IllegalArgumentException error) {
            return BootCatalogValidationResult.invalid(List.of(
                    BootFailureDiagnostic.of("CATALOG_INVALID", error.getMessage())));
        }
    }

    private static void writeEntry(ByteArrayOutputStream out, BootEntry entry) {
        writeString(out, entry.id().value());
        writeString(out, entry.osId());
        writeU64(out, entry.osVersion().major());
        writeU64(out, entry.osVersion().minor());
        writeU64(out, entry.osVersion().patch());
        writeString(out, entry.osVersion().prerelease());
        writeString(out, entry.osVersion().build());
        writeString(out, entry.volumeId());
        writeString(out, entry.loaderEntry());
        writeString(out, entry.kernelEntry());
        writeU32(out, entry.priority());
        int flags = (entry.defaultEntry() ? 1 : 0) | (entry.recoveryEntry() ? 2 : 0);
        out.write(flags);
        writeU32(out, entry.timeoutTicks());
        writeStringSet(out, entry.requiredPlatformFamilies());
        writeStringSet(out, entry.requiredArchitectures());
        writeU64(out, entry.minRamBytes());
        writeU64(out, entry.minStorageBytes());
        writeStringSet(out, entry.requiredCapabilities());
        out.write(entry.recoveryFallback().ordinal());
        writeString(out, entry.contentHash());
        writeU64(out, entry.revision());
    }

    private static BootEntry readEntry(Reader reader) {
        BootEntryId id = BootEntryId.of(reader.string());
        String osId = reader.string();
        long major = reader.u64();
        long minor = reader.u64();
        long patch = reader.u64();
        String prerelease = reader.string();
        String build = reader.string();
        String volumeId = reader.string();
        String loaderEntry = reader.string();
        String kernelEntry = reader.string();
        long priority = reader.u32();
        int flags = reader.u8();
        if ((flags & ~0x03) != 0) {
            throw new IllegalArgumentException("Invalid entry flags");
        }
        boolean defaultEntry = (flags & 1) != 0;
        boolean recoveryEntry = (flags & 2) != 0;
        long timeoutTicks = reader.u32();
        Set<String> families = reader.stringSet();
        Set<String> architectures = reader.stringSet();
        long minRam = reader.u64();
        long minStorage = reader.u64();
        Set<String> capabilities = reader.stringSet();
        int fallbackOrdinal = reader.u8();
        BootRecoveryFallback[] fallbacks = BootRecoveryFallback.values();
        if (fallbackOrdinal >= fallbacks.length) {
            throw new IllegalArgumentException("Unknown recovery fallback");
        }
        BootRecoveryFallback fallback = fallbacks[fallbackOrdinal];
        String contentHash = reader.string();
        long revision = reader.u64();
        try {
            return new BootEntry(id, osId, new SemanticVersion(major, minor, patch, prerelease, build),
                    volumeId, loaderEntry, kernelEntry, Math.toIntExact(priority), defaultEntry,
                    Math.toIntExact(timeoutTicks), families, architectures, minRam, minStorage,
                    capabilities, recoveryEntry, fallback, contentHash, revision);
        } catch (IllegalArgumentException | ArithmeticException error) {
            throw new IllegalArgumentException("Invalid boot entry content: " + error.getMessage());
        }
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 0xFFFF) {
            throw new IllegalArgumentException("String too long");
        }
        writeU16(out, bytes.length);
        writeBytes(out, bytes);
    }

    private static void writeStringSet(ByteArrayOutputStream out, Set<String> values) {
        Set<String> sorted = new TreeSet<>(values);
        if (sorted.size() > 0xFF) {
            throw new IllegalArgumentException("Too many set values");
        }
        out.write(sorted.size());
        for (String value : sorted) {
            writeString(out, value);
        }
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeU32(ByteArrayOutputStream out, long value) {
        out.write((int) (value >>> 24) & 0xFF);
        out.write((int) (value >>> 16) & 0xFF);
        out.write((int) (value >>> 8) & 0xFF);
        out.write((int) value & 0xFF);
    }

    private static void writeU32LE(ByteArrayOutputStream out, long value) {
        out.write((int) value & 0xFF);
        out.write((int) (value >>> 8) & 0xFF);
        out.write((int) (value >>> 16) & 0xFF);
        out.write((int) (value >>> 24) & 0xFF);
    }

    private static void writeU64(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift) & 0xFF);
        }
    }

    private static void writeBytes(ByteArrayOutputStream out, byte[] bytes) {
        out.writeBytes(bytes);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    private static long readU32LE(byte[] data, int offset) {
        long value = 0;
        for (int i = 3; i >= 0; i--) {
            value = (value << 8) | (data[offset + i] & 0xFFL);
        }
        return value;
    }

    /** Bounds-checked big-endian reader over the catalog body. */
    private static final class Reader {
        private final byte[] data;
        private int offset;

        private Reader(byte[] data) {
            this.data = data;
        }

        private void expectMagic() {
            for (byte expected : MAGIC) {
                if (offset >= data.length || data[offset] != expected) {
                    throw new IllegalArgumentException("Invalid catalog magic");
                }
                offset++;
            }
        }

        private int u8() {
            require(1);
            return data[offset++] & 0xFF;
        }

        private int u16() {
            require(2);
            int value = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            offset += 2;
            return value;
        }

        private long u32() {
            require(4);
            long value = ((long) (data[offset] & 0xFF) << 24) | ((long) (data[offset + 1] & 0xFF) << 16)
                    | ((long) (data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
            offset += 4;
            return value;
        }

        private long u64() {
            require(8);
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (data[offset + i] & 0xFFL);
            }
            offset += 8;
            return value;
        }

        private String string() {
            int length = u16();
            require(length);
            try {
                String value = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(data, offset, length)).toString();
                offset += length;
                return value;
            } catch (CharacterCodingException error) {
                throw new IllegalArgumentException("Invalid UTF-8 in catalog string");
            }
        }

        private Set<String> stringSet() {
            int count = u8();
            Set<String> values = new TreeSet<>();
            for (int i = 0; i < count; i++) {
                if (!values.add(string())) {
                    throw new IllegalArgumentException("Duplicate set value in catalog");
                }
            }
            return values;
        }

        private void requireEnd() {
            if (offset != data.length) {
                throw new IllegalArgumentException("Trailing data in catalog record");
            }
        }

        private void require(int count) {
            if (count < 0 || offset + count > data.length) {
                throw new IllegalArgumentException("Truncated catalog record");
            }
        }
    }
}
