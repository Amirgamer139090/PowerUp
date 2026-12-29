package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.computer.volume.VolumeId;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.io.ByteArrayOutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * Strict, versioned, deterministic installation catalog codec (format "INS1", version 1).
 * Strings are u16 length-prefixed strict UTF-8; UUIDs are 16 raw bytes. Decoding rejects unsupported
 * versions, invalid flags, truncation, trailing data, invalid UTF-8, unknown state tags, duplicate
 * installation ids, hash/CRC mismatches, and oversized records. A corrupt record is never decoded
 * into an empty catalog.
 */
public final class InstallationCatalogCodec {
    public static final int FORMAT_VERSION = 1;
    private static final byte[] MAGIC = {'I', 'N', 'S', '1'};
    private static final int SHA256_BYTES = 32;
    private static final int CRC_BYTES = 4;
    private static final int MAX_TEXT_BYTES = 1024;

    private InstallationCatalogCodec() {
    }

    public static byte[] encode(InstallationCatalog catalog) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(FORMAT_VERSION);
        out.write(0);
        writeU16(out, catalog.installations().size());
        writeU64(out, catalog.generation());
        if (catalog.selectedInstallationId().isPresent()) {
            writeString(out, catalog.selectedInstallationId().orElseThrow());
        } else {
            writeU16(out, 0);
        }
        for (InstalledOsPackage installation : catalog.installations()) {
            writeInstallation(out, installation);
        }
        byte[] body = out.toByteArray();
        byte[] hash = sha256(body);
        out.writeBytes(hash);
        CRC32 crc = new CRC32();
        crc.update(body);
        crc.update(hash);
        writeU32LE(out, crc.getValue());
        byte[] encoded = out.toByteArray();
        if (encoded.length > InstallationCatalog.MAX_CATALOG_BYTES) {
            throw new IllegalArgumentException("Encoded installation catalog exceeds maximum size");
        }
        return encoded;
    }

    public static InstallationCatalog decode(byte[] record) {
        if (record == null || record.length > InstallationCatalog.MAX_CATALOG_BYTES
                || record.length < 4 + 2 + 2 + 8 + 2 + SHA256_BYTES + CRC_BYTES) {
            throw new IllegalArgumentException("Installation catalog record is null, oversized, or truncated");
        }
        int bodyLength = record.length - SHA256_BYTES - CRC_BYTES;
        byte[] body = new byte[bodyLength];
        System.arraycopy(record, 0, body, 0, bodyLength);
        byte[] expectedHash = new byte[SHA256_BYTES];
        System.arraycopy(record, bodyLength, expectedHash, 0, SHA256_BYTES);
        if (!MessageDigest.isEqual(expectedHash, sha256(body))) {
            throw new IllegalArgumentException("Installation catalog SHA-256 mismatch");
        }
        long expectedCrc = readU32LE(record, record.length - CRC_BYTES);
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - CRC_BYTES);
        if (crc.getValue() != expectedCrc) {
            throw new IllegalArgumentException("Installation catalog CRC mismatch");
        }
        Cursor cursor = new Cursor(body);
        for (byte expected : MAGIC) {
            if (cursor.u8() != (expected & 0xFF)) {
                throw new IllegalArgumentException("Invalid installation catalog magic");
            }
        }
        int version = cursor.u8();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported installation catalog version: " + version);
        }
        if (cursor.u8() != 0) {
            throw new IllegalArgumentException("Invalid installation catalog flags");
        }
        int count = cursor.u16();
        if (count > InstallationCatalog.MAX_INSTALLATIONS) {
            throw new IllegalArgumentException("Too many installation records");
        }
        long generation = cursor.u64();
        String selected = cursor.string();
        Optional<String> selectedId = selected.isEmpty() ? Optional.empty() : Optional.of(selected);
        List<InstalledOsPackage> installations = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            installations.add(readInstallation(cursor));
        }
        cursor.expectEnd();
        return new InstallationCatalog(generation, installations, selectedId);
    }

    private static void writeInstallation(ByteArrayOutputStream out, InstalledOsPackage installation) {
        writeString(out, installation.installationId());
        writeString(out, installation.packageId().value());
        writeString(out, installation.version().toString());
        writeString(out, installation.volumeId().value());
        writeUuid(out, installation.computerId());
        writeUuid(out, installation.ownerId());
        writeU64(out, installation.generation());
        writeString(out, installation.contentHash());
        out.write(stateTag(installation.state()));
        writeString(out, installation.osId());
        writeString(out, installation.loaderEntry());
        writeString(out, installation.kernelEntry());
        writeU32(out, installation.priority());
        writeStringSet(out, installation.targetFamilies());
        writeStringSet(out, installation.architectures());
        writeStringSet(out, installation.requiredCapabilities());
        writeU64(out, installation.minRamBytes());
        writeU64(out, installation.minStorageBytes());
    }

    private static InstalledOsPackage readInstallation(Cursor cursor) {
        String installationId = cursor.string();
        PackageId packageId = PackageId.of(cursor.string());
        SemanticVersion version = SemanticVersion.parse(cursor.string());
        VolumeId volumeId = VolumeId.of(cursor.string());
        UUID computerId = cursor.uuid();
        UUID ownerId = cursor.uuid();
        long generation = cursor.u64();
        String contentHash = cursor.string();
        InstallationState state = stateFromTag(cursor.u8());
        String osId = cursor.string();
        String loaderEntry = cursor.string();
        String kernelEntry = cursor.string();
        int priority = (int) cursor.u32();
        java.util.Set<String> targetFamilies = readStringSet(cursor);
        java.util.Set<String> architectures = readStringSet(cursor);
        java.util.Set<String> requiredCapabilities = readStringSet(cursor);
        long minRamBytes = cursor.u64();
        long minStorageBytes = cursor.u64();
        return new InstalledOsPackage(installationId, packageId, version, volumeId, computerId, ownerId,
                generation, contentHash, state, osId, loaderEntry, kernelEntry, priority,
                targetFamilies, architectures, requiredCapabilities, minRamBytes, minStorageBytes);
    }

    private static void writeStringSet(ByteArrayOutputStream out, java.util.Set<String> values) {
        java.util.TreeSet<String> sorted = new java.util.TreeSet<>(values);
        writeU16(out, sorted.size());
        for (String value : sorted) {
            writeString(out, value);
        }
    }

    private static java.util.Set<String> readStringSet(Cursor cursor) {
        int count = cursor.u16();
        if (count > 64) {
            throw new IllegalArgumentException("Too many string set entries");
        }
        java.util.TreeSet<String> values = new java.util.TreeSet<>();
        for (int i = 0; i < count; i++) {
            if (!values.add(cursor.string())) {
                throw new IllegalArgumentException("Duplicate string set entry");
            }
        }
        return java.util.Set.copyOf(values);
    }

    private static int stateTag(InstallationState state) {
        return switch (state) {
            case STAGED -> 1;
            case COMMITTED -> 2;
            case FAILED -> 3;
            case REMOVED -> 4;
        };
    }

    private static InstallationState stateFromTag(int tag) {
        return switch (tag) {
            case 1 -> InstallationState.STAGED;
            case 2 -> InstallationState.COMMITTED;
            case 3 -> InstallationState.FAILED;
            case 4 -> InstallationState.REMOVED;
            default -> throw new IllegalArgumentException("Unknown installation state tag: " + tag);
        };
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = strictUtf8(value);
        if (bytes.length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("Installation catalog string too long");
        }
        writeU16(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static byte[] strictUtf8(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    throw new IllegalArgumentException("Installation catalog string has an unpaired surrogate");
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("Installation catalog string has an unpaired surrogate");
            }
        }
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void writeUuid(ByteArrayOutputStream out, UUID uuid) {
        writeU64(out, uuid.getMostSignificantBits());
        writeU64(out, uuid.getLeastSignificantBits());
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
                throw new IllegalArgumentException("Installation catalog contains invalid UTF-8", error);
            }
        }

        UUID uuid() {
            long most = u64();
            long least = u64();
            return new UUID(most, least);
        }

        void expectEnd() {
            if (offset != data.length) {
                throw new IllegalArgumentException("Installation catalog has trailing data");
            }
        }

        private void require(int bytes) {
            if (offset + bytes > data.length) {
                throw new IllegalArgumentException("Installation catalog is truncated");
            }
        }
    }
}
