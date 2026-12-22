package dev.powerup.runtime.robot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.CRC32;

public final class RobotAssemblySnapshotCodec {
    private static final int MAGIC = 0x41534231;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 2_048;
    private static final int MAX_STRING_BYTES = 256;
    private static final int MAX_BASE64_CHARS = 2_800;

    private RobotAssemblySnapshotCodec() {
    }

    public static byte[] encode(RobotAssemblySnapshot snapshot) {
        if (snapshot == null) {
            throw new NullPointerException("snapshot");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            writeString(output, snapshot.chassisId());
            writeStrings(output, snapshot.moduleIds());
            writeStrings(output, snapshot.toolIds());
            output.writeLong(snapshot.energyStored());
            output.writeByte(snapshot.state().ordinal());
            output.writeInt(snapshot.progress());
            writeString(output, snapshot.robotId());
            output.writeInt(snapshot.durationTicks());
            output.writeLong(snapshot.energyPerTick());
            writeString(output, snapshot.diagnostic());
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Robot assembly snapshot exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            writeInt(record, payload.length, (int) crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode robot assembly snapshot", error);
        }
    }

    public static RobotAssemblySnapshot decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid robot assembly snapshot length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Robot assembly snapshot CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported robot assembly snapshot version");
            }
            String chassisId = readString(input);
            List<String> moduleIds = readStrings(input, 16);
            List<String> toolIds = readStrings(input, 2);
            long energyStored = input.readLong();
            RobotAssemblyState state = enumValue(RobotAssemblyState.class, input.readUnsignedByte());
            int progress = input.readInt();
            String robotId = readString(input);
            int durationTicks = input.readInt();
            long energyPerTick = input.readLong();
            String diagnostic = readString(input);
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing robot assembly snapshot data");
            }
            return new RobotAssemblySnapshot(chassisId, moduleIds, toolIds, energyStored, state, progress, robotId,
                    durationTicks, energyPerTick, diagnostic);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode robot assembly snapshot", error);
        }
    }

    public static String encodeBase64(RobotAssemblySnapshot snapshot) {
        String encoded = Base64.getEncoder().encodeToString(encode(snapshot));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded robot assembly snapshot is too large");
        }
        return encoded;
    }

    public static RobotAssemblySnapshot decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded robot assembly snapshot");
        }
        return decode(Base64.getDecoder().decode(encoded));
    }

    private static void writeStrings(DataOutputStream output, List<String> values) throws IOException {
        output.writeByte(values.size());
        for (String value : values) {
            writeString(output, value);
        }
    }

    private static List<String> readStrings(DataInputStream input, int maximum) throws IOException {
        int count = input.readUnsignedByte();
        if (count > maximum) {
            throw new IllegalArgumentException("Too many robot assembly components");
        }
        List<String> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add(readString(input));
        }
        return List.copyOf(result);
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_STRING_BYTES) {
            throw new IOException("Robot assembly snapshot string is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > MAX_STRING_BYTES || length > input.available()) {
            throw new IOException("Invalid robot assembly snapshot string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical robot assembly snapshot string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid robot assembly snapshot string", error);
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) {
        E[] values = type.getEnumConstants();
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("Invalid robot assembly state");
        }
        return values[ordinal];
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static void writeInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static int readInt(byte[] source, int offset) {
        return (source[offset] & 0xFF) << 24 | (source[offset + 1] & 0xFF) << 16
                | (source[offset + 2] & 0xFF) << 8 | source[offset + 3] & 0xFF;
    }
}
