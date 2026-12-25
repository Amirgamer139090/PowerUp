package dev.powerup.hardware.desktop;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;

final class DesktopCodecIO {
    private DesktopCodecIO() {
    }

    static void writeString(DataOutputStream output, String value, int maximumBytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > maximumBytes || encoded.length > 65_535) {
            throw new IOException("Desktop string exceeds its byte limit");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    static String readString(DataInputStream input, int maximumBytes) throws IOException {
        int length = input.readUnsignedShort();
        if (length > maximumBytes || length > input.available()) {
            throw new IOException("Invalid desktop string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical desktop string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid desktop string encoding", error);
        }
    }

    static void writeUuid(DataOutputStream output, UUID value) throws IOException {
        output.writeLong(value.getMostSignificantBits());
        output.writeLong(value.getLeastSignificantBits());
    }

    static UUID readUuid(DataInputStream input) throws IOException {
        return new UUID(input.readLong(), input.readLong());
    }

    static void writeOptionalUuid(DataOutputStream output, java.util.Optional<UUID> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            writeUuid(output, value.orElseThrow());
        }
    }

    static java.util.Optional<UUID> readOptionalUuid(DataInputStream input) throws IOException {
        return input.readBoolean() ? java.util.Optional.of(readUuid(input)) : java.util.Optional.empty();
    }

    static void writeOptionalString(DataOutputStream output, java.util.Optional<String> value, int maximumBytes)
            throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            writeString(output, value.orElseThrow(), maximumBytes);
        }
    }

    static java.util.Optional<String> readOptionalString(DataInputStream input, int maximumBytes) throws IOException {
        return input.readBoolean() ? java.util.Optional.of(readString(input, maximumBytes)) : java.util.Optional.empty();
    }

    static void writeOptionalDouble(DataOutputStream output, OptionalDouble value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeDouble(value.getAsDouble());
        }
    }

    static OptionalDouble readOptionalDouble(DataInputStream input) throws IOException {
        return input.readBoolean() ? OptionalDouble.of(input.readDouble()) : OptionalDouble.empty();
    }

    static void writeOptionalInt(DataOutputStream output, java.util.OptionalInt value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeInt(value.getAsInt());
        }
    }

    static java.util.OptionalInt readOptionalInt(DataInputStream input) throws IOException {
        return input.readBoolean() ? java.util.OptionalInt.of(input.readInt()) : java.util.OptionalInt.empty();
    }

    static <E extends Enum<E>> void writeEnum(DataOutputStream output, E value) throws IOException {
        writeString(output, value.name(), 64);
    }

    static <E extends Enum<E>> E readEnum(DataInputStream input, Class<E> type) throws IOException {
        String value = readString(input, 64);
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException error) {
            throw new IOException("Unknown desktop enum value", error);
        }
    }

    static <E extends Enum<E>> void writeEnumSet(DataOutputStream output, Set<E> values) throws IOException {
        if (values.size() > 64) {
            throw new IOException("Desktop enum set exceeds its bound");
        }
        output.writeByte(values.size());
        java.util.List<E> sorted = values.stream().sorted((left, right) -> Integer.compare(left.ordinal(), right.ordinal())).toList();
        for (E value : sorted) {
            writeEnum(output, value);
        }
    }

    static <E extends Enum<E>> Set<E> readEnumSet(DataInputStream input, Class<E> type) throws IOException {
        int count = input.readUnsignedByte();
        if (count > 64 || count > input.available()) {
            throw new IOException("Invalid desktop enum set count");
        }
        EnumSet<E> result = EnumSet.noneOf(type);
        for (int index = 0; index < count; index++) {
            if (!result.add(readEnum(input, type))) {
                throw new IOException("Duplicate desktop enum value");
            }
        }
        return java.util.Collections.unmodifiableSet(result);
    }

    static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    static int readInt(byte[] source, int offset) {
        return (source[offset] & 0xFF) << 24 | (source[offset + 1] & 0xFF) << 16
                | (source[offset + 2] & 0xFF) << 8 | source[offset + 3] & 0xFF;
    }

}
