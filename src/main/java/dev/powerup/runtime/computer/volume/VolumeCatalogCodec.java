package dev.powerup.runtime.computer.volume;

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
 * Strict, versioned, deterministic volume catalog codec.
 *
 * <p>Format (version 1, all integers big-endian unless noted):
 * <pre>
 *   magic "VLC1" | version u8 | flags u8 (must be 0) | volumeCount u16 | generation u64
 *   volume records... (in deterministic catalog order)
 *   sha256: 32 bytes over every preceding byte
 *   crc32: 4 bytes little-endian over every preceding byte (including sha256)
 * </pre>
 *
 * <p>Strings are u16 length-prefixed strict UTF-8; UUIDs are 16 raw bytes; the optional device
 * component id is a u16 length-prefixed string (length 0 = absent). Decoding rejects unsupported
 * versions, invalid flags, truncation, trailing data, invalid UTF-8, unknown enum tags, duplicate
 * identifiers or sequences, hash/CRC mismatches, and records larger than
 * {@link VolumeCatalog#MAX_CATALOG_BYTES}. A corrupt record is never decoded into an empty catalog.
 */
public final class VolumeCatalogCodec {
    public static final int FORMAT_VERSION = 1;
    private static final byte[] MAGIC = {'V', 'L', 'C', '1'};
    private static final int SHA256_BYTES = 32;
    private static final int CRC_BYTES = 4;
    private static final int MAX_TEXT_BYTES = 1024;

    private VolumeCatalogCodec() {
    }

    public static byte[] encode(VolumeCatalog catalog) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(FORMAT_VERSION);
        out.write(0);
        writeU16(out, catalog.volumes().size());
        writeU64(out, catalog.generation());
        for (VolumeRecord volume : catalog.volumes()) {
            writeVolume(out, volume);
        }
        byte[] body = out.toByteArray();
        byte[] hash = sha256(body);
        out.writeBytes(hash);
        CRC32 crc = new CRC32();
        crc.update(body);
        crc.update(hash);
        writeU32LE(out, crc.getValue());
        byte[] encoded = out.toByteArray();
        if (encoded.length > VolumeCatalog.MAX_CATALOG_BYTES) {
            throw new IllegalArgumentException("Encoded volume catalog exceeds maximum size");
        }
        return encoded;
    }

    public static VolumeCatalog decode(byte[] record) {
        if (record == null || record.length > VolumeCatalog.MAX_CATALOG_BYTES
                || record.length < 4 + 2 + 2 + 8 + SHA256_BYTES + CRC_BYTES) {
            throw new IllegalArgumentException("Volume catalog record is null, oversized, or truncated");
        }
        int bodyLength = record.length - SHA256_BYTES - CRC_BYTES;
        byte[] body = new byte[bodyLength];
        System.arraycopy(record, 0, body, 0, bodyLength);
        byte[] expectedHash = new byte[SHA256_BYTES];
        System.arraycopy(record, bodyLength, expectedHash, 0, SHA256_BYTES);
        if (!MessageDigest.isEqual(expectedHash, sha256(body))) {
            throw new IllegalArgumentException("Volume catalog SHA-256 mismatch");
        }
        long expectedCrc = readU32LE(record, record.length - CRC_BYTES);
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - CRC_BYTES);
        if (crc.getValue() != expectedCrc) {
            throw new IllegalArgumentException("Volume catalog CRC mismatch");
        }
        Cursor cursor = new Cursor(body);
        for (byte expected : MAGIC) {
            if (cursor.u8() != (expected & 0xFF)) {
                throw new IllegalArgumentException("Invalid volume catalog magic");
            }
        }
        int version = cursor.u8();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported volume catalog version: " + version);
        }
        if (cursor.u8() != 0) {
            throw new IllegalArgumentException("Invalid volume catalog flags");
        }
        int count = cursor.u16();
        if (count > VolumeCatalog.MAX_VOLUMES) {
            throw new IllegalArgumentException("Too many volume records");
        }
        long generation = cursor.u64();
        List<VolumeRecord> volumes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            volumes.add(readVolume(cursor));
        }
        cursor.expectEnd();
        return new VolumeCatalog(generation, volumes);
    }

    private static void writeVolume(ByteArrayOutputStream out, VolumeRecord volume) {
        writeString(out, volume.volumeId().value());
        out.write(kindTag(volume.kind()));
        writeUuid(out, volume.computerId());
        writeUuid(out, volume.ownerId());
        if (volume.deviceComponentId().isPresent()) {
            writeString(out, volume.deviceComponentId().orElseThrow());
        } else {
            writeU16(out, 0);
        }
        writeU16(out, volume.filesystemVersion());
        writeU64(out, volume.capacityBytes());
        writeU64(out, volume.quotaBytes());
        writeString(out, volume.mountPath());
        out.write(volume.readOnly() ? 1 : 0);
        out.write(volume.bootable() ? 1 : 0);
        writeString(out, volume.ownerPolicy());
        writeU64(out, volume.sequence());
        writeString(out, volume.contentHash());
        out.write(stateTag(volume.state()));
    }

    private static VolumeRecord readVolume(Cursor cursor) {
        VolumeId volumeId = VolumeId.of(cursor.string());
        VolumeKind kind = kindFromTag(cursor.u8());
        UUID computerId = cursor.uuid();
        UUID ownerId = cursor.uuid();
        String deviceComponent = cursor.string();
        Optional<String> deviceComponentId = deviceComponent.isEmpty()
                ? Optional.empty() : Optional.of(deviceComponent);
        int filesystemVersion = cursor.u16();
        long capacityBytes = cursor.u64();
        long quotaBytes = cursor.u64();
        String mountPath = cursor.string();
        boolean readOnly = cursor.u8() == 1;
        boolean bootable = cursor.u8() == 1;
        String ownerPolicy = cursor.string();
        long sequence = cursor.u64();
        String contentHash = cursor.string();
        VolumeState state = stateFromTag(cursor.u8());
        return new VolumeRecord(volumeId, kind, computerId, ownerId, deviceComponentId, filesystemVersion,
                capacityBytes, quotaBytes, mountPath, readOnly, bootable, ownerPolicy, sequence,
                contentHash, state);
    }

    private static int kindTag(VolumeKind kind) {
        return switch (kind) {
            case SYSTEM -> 1;
            case DATA -> 2;
            case RECOVERY -> 3;
        };
    }

    private static VolumeKind kindFromTag(int tag) {
        return switch (tag) {
            case 1 -> VolumeKind.SYSTEM;
            case 2 -> VolumeKind.DATA;
            case 3 -> VolumeKind.RECOVERY;
            default -> throw new IllegalArgumentException("Unknown volume kind tag: " + tag);
        };
    }

    private static int stateTag(VolumeState state) {
        return switch (state) {
            case ACTIVE -> 1;
            case REMOVED -> 2;
        };
    }

    private static VolumeState stateFromTag(int tag) {
        return switch (tag) {
            case 1 -> VolumeState.ACTIVE;
            case 2 -> VolumeState.REMOVED;
            default -> throw new IllegalArgumentException("Unknown volume state tag: " + tag);
        };
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = strictUtf8(value);
        if (bytes.length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("Volume catalog string too long");
        }
        writeU16(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static byte[] strictUtf8(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    throw new IllegalArgumentException("Volume catalog string has an unpaired surrogate");
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("Volume catalog string has an unpaired surrogate");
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
                throw new IllegalArgumentException("Volume catalog contains invalid UTF-8", error);
            }
        }

        UUID uuid() {
            long most = u64();
            long least = u64();
            return new UUID(most, least);
        }

        void expectEnd() {
            if (offset != data.length) {
                throw new IllegalArgumentException("Volume catalog has trailing data");
            }
        }

        private void require(int bytes) {
            if (offset + bytes > data.length) {
                throw new IllegalArgumentException("Volume catalog is truncated");
            }
        }
    }
}
