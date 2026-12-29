package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageDependency;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.pkg.VersionConstraint;
import java.io.ByteArrayOutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.CRC32;

/**
 * Strict, versioned, deterministic OS release package codec.
 *
 * <p>Format (version 1, all integers big-endian unless noted):
 * <pre>
 *   magic "PUPR" | version u8 | flags u8 (must be 0)
 *   packageId string | name string | version string
 *   metadata: formatVersion u16 | releaseKind string | osId string
 *             targetFamilies stringSet | architectures stringSet
 *             requiredKernelAbiVersion u16 | requiredCapabilities stringSet
 *             loaderEntry string | kernelEntry string
 *             minRamBytes u64 | minStorageBytes u64 | dependencies (count + id/constraint strings)
 *   fileCount u16 | files... (path string | contentLength u32 | content bytes | sha256 32 bytes)
 *   contentHash string (64 hex)
 *   sha256: 32 bytes over every preceding byte
 *   crc32: 4 bytes little-endian over every preceding byte (including sha256)
 * </pre>
 *
 * <p>Strings are u16 length-prefixed strict UTF-8; string sets are sorted for deterministic output.
 * Decoding rejects unsupported versions, invalid flags, truncation, trailing data, invalid UTF-8,
 * duplicate file paths, per-file hash mismatches, content-hash mismatches, and oversized input. A
 * corrupt record is never decoded into a valid package.
 */
public final class OsReleaseCodec {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_ENCODED_BYTES = 18_000_000;
    private static final byte[] MAGIC = {'P', 'U', 'P', 'R'};
    private static final int SHA256_BYTES = 32;
    private static final int CRC_BYTES = 4;
    private static final int MAX_TEXT_BYTES = 4096;

    private OsReleaseCodec() {
    }

    public static byte[] encode(OsReleasePackage pkg) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(FORMAT_VERSION);
        out.write(0);
        writeString(out, pkg.id().value());
        writeString(out, pkg.name());
        writeString(out, pkg.version().toString());
        OsReleaseMetadata m = pkg.metadata();
        writeU16(out, m.formatVersion());
        writeString(out, m.releaseKind());
        writeString(out, m.osId());
        writeStringSet(out, m.targetFamilies());
        writeStringSet(out, m.architectures());
        writeU16(out, m.requiredKernelAbiVersion());
        writeStringSet(out, m.requiredCapabilities());
        writeString(out, m.loaderEntry());
        writeString(out, m.kernelEntry());
        writeU64(out, m.minRamBytes());
        writeU64(out, m.minStorageBytes());
        writeU16(out, m.dependencies().size());
        for (PackageDependency dependency : m.dependencies()) {
            writeString(out, dependency.id().value());
            writeString(out, dependency.constraint().toString());
        }
        writeU16(out, pkg.files().size());
        for (PackageArchive.Entry entry : pkg.files()) {
            byte[] content = entry.content();
            writeString(out, entry.path());
            writeU32(out, content.length);
            out.writeBytes(content);
            out.writeBytes(sha256(content));
        }
        writeString(out, pkg.contentHash());
        byte[] body = out.toByteArray();
        byte[] hash = sha256(body);
        out.writeBytes(hash);
        CRC32 crc = new CRC32();
        crc.update(body);
        crc.update(hash);
        writeU32LE(out, crc.getValue());
        byte[] encoded = out.toByteArray();
        if (encoded.length > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("Encoded OS release package exceeds maximum size");
        }
        return encoded;
    }

    public static OsReleasePackage decode(byte[] record) {
        if (record == null || record.length > MAX_ENCODED_BYTES
                || record.length < 4 + 2 + SHA256_BYTES + CRC_BYTES) {
            throw new IllegalArgumentException("OS release record is null, oversized, or truncated");
        }
        int bodyLength = record.length - SHA256_BYTES - CRC_BYTES;
        byte[] body = new byte[bodyLength];
        System.arraycopy(record, 0, body, 0, bodyLength);
        byte[] expectedHash = new byte[SHA256_BYTES];
        System.arraycopy(record, bodyLength, expectedHash, 0, SHA256_BYTES);
        if (!MessageDigest.isEqual(expectedHash, sha256(body))) {
            throw new IllegalArgumentException("OS release SHA-256 mismatch");
        }
        long expectedCrc = readU32LE(record, record.length - CRC_BYTES);
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - CRC_BYTES);
        if (crc.getValue() != expectedCrc) {
            throw new IllegalArgumentException("OS release CRC mismatch");
        }
        Cursor cursor = new Cursor(body);
        for (byte expected : MAGIC) {
            if (cursor.u8() != (expected & 0xFF)) {
                throw new IllegalArgumentException("Invalid OS release magic");
            }
        }
        int version = cursor.u8();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported OS release version: " + version);
        }
        if (cursor.u8() != 0) {
            throw new IllegalArgumentException("Invalid OS release flags");
        }
        PackageId id = PackageId.of(cursor.string());
        String name = cursor.string();
        SemanticVersion semanticVersion = SemanticVersion.parse(cursor.string());
        OsReleaseMetadata metadata = readMetadata(cursor);
        int fileCount = cursor.u16();
        if (fileCount == 0 || fileCount > OsReleasePackage.MAX_FILES) {
            throw new IllegalArgumentException("Invalid OS release file count");
        }
        List<PackageArchive.Entry> files = new ArrayList<>();
        for (int i = 0; i < fileCount; i++) {
            String path = cursor.string();
            long contentLength = cursor.u32();
            if (contentLength > OsReleasePackage.MAX_FILE_BYTES) {
                throw new IllegalArgumentException("OS release entry exceeds size limit");
            }
            byte[] content = cursor.bytes((int) contentLength);
            byte[] expectedFileHash = cursor.bytes(SHA256_BYTES);
            if (!MessageDigest.isEqual(expectedFileHash, sha256(content))) {
                throw new IllegalArgumentException("OS release entry hash mismatch: " + path);
            }
            files.add(new PackageArchive.Entry(path, content));
        }
        String contentHash = cursor.string();
        cursor.expectEnd();
        OsReleasePackage pkg = new OsReleasePackage(id, name, semanticVersion, metadata, files);
        if (!pkg.contentHash().equals(contentHash)) {
            throw new IllegalArgumentException("OS release content hash mismatch");
        }
        return pkg;
    }

    private static OsReleaseMetadata readMetadata(Cursor cursor) {
        int formatVersion = cursor.u16();
        String releaseKind = cursor.string();
        String osId = cursor.string();
        Set<String> targetFamilies = readStringSet(cursor);
        Set<String> architectures = readStringSet(cursor);
        int requiredAbi = cursor.u16();
        Set<String> requiredCapabilities = readStringSet(cursor);
        String loaderEntry = cursor.string();
        String kernelEntry = cursor.string();
        long minRam = cursor.u64();
        long minStorage = cursor.u64();
        int dependencyCount = cursor.u16();
        if (dependencyCount > 64) {
            throw new IllegalArgumentException("Too many OS release dependencies");
        }
        List<PackageDependency> dependencies = new ArrayList<>();
        for (int i = 0; i < dependencyCount; i++) {
            dependencies.add(PackageDependency.of(cursor.string(), cursor.string()));
        }
        return new OsReleaseMetadata(formatVersion, releaseKind, osId, targetFamilies, architectures,
                requiredAbi, requiredCapabilities, loaderEntry, kernelEntry, minRam, minStorage,
                dependencies);
    }

    private static void writeStringSet(ByteArrayOutputStream out, Set<String> values) {
        TreeSet<String> sorted = new TreeSet<>(values);
        writeU16(out, sorted.size());
        for (String value : sorted) {
            writeString(out, value);
        }
    }

    private static Set<String> readStringSet(Cursor cursor) {
        int count = cursor.u16();
        if (count > OsReleaseMetadata.MAX_SET_ENTRIES) {
            throw new IllegalArgumentException("Too many string set entries");
        }
        TreeSet<String> values = new TreeSet<>();
        for (int i = 0; i < count; i++) {
            if (!values.add(cursor.string())) {
                throw new IllegalArgumentException("Duplicate string set entry");
            }
        }
        return Set.copyOf(values);
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = strictUtf8(value);
        if (bytes.length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("OS release string too long");
        }
        writeU16(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static byte[] strictUtf8(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    throw new IllegalArgumentException("OS release string has an unpaired surrogate");
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("OS release string has an unpaired surrogate");
            }
        }
        return value.getBytes(StandardCharsets.UTF_8);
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

    private static void writeU64(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift) & 0xFF);
        }
    }

    private static void writeU32LE(ByteArrayOutputStream out, long value) {
        out.write((int) value & 0xFF);
        out.write((int) (value >>> 8) & 0xFF);
        out.write((int) (value >>> 16) & 0xFF);
        out.write((int) (value >>> 24) & 0xFF);
    }

    private static long readU32LE(byte[] data, int offset) {
        return ((long) data[offset] & 0xFF)
                | (((long) data[offset + 1] & 0xFF) << 8)
                | (((long) data[offset + 2] & 0xFF) << 16)
                | (((long) data[offset + 3] & 0xFF) << 24);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    /** Bounds-checked cursor over the record body. */
    private static final class Cursor {
        private final byte[] data;
        private int offset;

        Cursor(byte[] data) {
            this.data = data;
        }

        int u8() {
            require(1);
            return data[offset++] & 0xFF;
        }

        int u16() {
            require(2);
            int value = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            offset += 2;
            return value;
        }

        long u32() {
            require(4);
            long value = ((long) (data[offset] & 0xFF) << 24)
                    | ((long) (data[offset + 1] & 0xFF) << 16)
                    | ((long) (data[offset + 2] & 0xFF) << 8)
                    | (long) (data[offset + 3] & 0xFF);
            offset += 4;
            return value;
        }

        long u64() {
            require(8);
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (data[offset + i] & 0xFF);
            }
            offset += 8;
            return value;
        }

        byte[] bytes(int length) {
            require(length);
            byte[] value = new byte[length];
            System.arraycopy(data, offset, value, 0, length);
            offset += length;
            return value;
        }

        String string() {
            int length = u16();
            require(length);
            try {
                String value = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(data, offset, length)).toString();
                offset += length;
                return value;
            } catch (CharacterCodingException error) {
                throw new IllegalArgumentException("OS release contains invalid UTF-8", error);
            }
        }

        void expectEnd() {
            if (offset != data.length) {
                throw new IllegalArgumentException("OS release has trailing data");
            }
        }

        private void require(int bytes) {
            if (offset + bytes > data.length) {
                throw new IllegalArgumentException("OS release is truncated");
            }
        }
    }
}
