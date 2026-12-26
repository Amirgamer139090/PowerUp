package dev.powerup.hardware.firmware;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.CRC32;

final class FirmwareCodecIO {
    private FirmwareCodecIO() {
    }

    static void writeString(DataOutputStream output, String value, int maximumBytes) throws IOException {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw new IOException("Invalid firmware UTF-16 surrogate");
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                throw new IOException("Invalid firmware UTF-16 surrogate");
            }
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length == 0 || encoded.length > maximumBytes || encoded.length > 0xFFFF) {
            throw new IOException("Firmware text exceeds its bound");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    static String readString(DataInputStream input, int maximumBytes) throws IOException {
        int length = input.readUnsignedShort();
        if (length == 0 || length > maximumBytes || length > input.available()) {
            throw new IOException("Invalid firmware text length");
        }
        byte[] encoded = input.readNBytes(length);
        if (encoded.length != length) {
            throw new IOException("Truncated firmware text");
        }
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical firmware UTF-8");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid firmware UTF-8", error);
        }
    }

    static void writeUuid(DataOutputStream output, UUID value) throws IOException {
        output.writeLong(value.getMostSignificantBits());
        output.writeLong(value.getLeastSignificantBits());
    }

    static UUID readUuid(DataInputStream input) throws IOException {
        return new UUID(input.readLong(), input.readLong());
    }

    static byte[] withFooter(byte[] payload) {
        byte[] result = Arrays.copyOf(payload, payload.length + 4);
        long crc = crc32(payload, 0, payload.length);
        for (int index = 0; index < 4; index++) {
            result[payload.length + index] = (byte) (crc >>> (24 - index * 8));
        }
        return result;
    }

    static void verifyFooter(byte[] record) throws IOException {
        if (record.length < 4) {
            throw new IOException("Truncated firmware record");
        }
        int expected = readInt(record, record.length - 4);
        if (expected != (int) crc32(record, 0, record.length - 4)) {
            throw new IOException("Firmware record CRC mismatch");
        }
    }

    static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 24 | (bytes[offset + 1] & 0xFF) << 16
                | (bytes[offset + 2] & 0xFF) << 8 | bytes[offset + 3] & 0xFF;
    }

    static long crc32(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest) {
                result.append(String.format("%02x", value & 0xFF));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}
