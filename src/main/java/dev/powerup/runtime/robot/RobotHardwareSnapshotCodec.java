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

public final class RobotHardwareSnapshotCodec {
    private static final int MAGIC = 0x52425031;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 4_096;
    private static final int MAX_STRING_BYTES = 256;
    private static final int MAX_BASE64_CHARS = 5_500;

    private RobotHardwareSnapshotCodec() {
    }

    public static byte[] encode(RobotHardwareSnapshot snapshot) {
        if (snapshot == null) {
            throw new NullPointerException("snapshot");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            writeString(output, snapshot.id());
            writeString(output, snapshot.chassisId());
            output.writeByte(snapshot.moduleIds().size());
            for (String moduleId : snapshot.moduleIds()) {
                writeString(output, moduleId);
            }
            output.writeLong(snapshot.energyStored());
            output.writeLong(snapshot.energyCapacity());
            output.writeLong(snapshot.maxEnergyInput());
            output.writeLong(snapshot.maxEnergyOutput());
            output.writeInt(snapshot.durability());
            output.writeInt(snapshot.maxDurability());
            output.writeShort(snapshot.hardwareVersion());
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Robot hardware snapshot exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            writeInt(record, payload.length, (int) crc(payload));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode robot hardware snapshot", error);
        }
    }

    public static RobotHardwareSnapshot decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid robot hardware snapshot length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Robot hardware snapshot CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported robot hardware snapshot version");
            }
            String id = readString(input);
            String chassisId = readString(input);
            int moduleCount = input.readUnsignedByte();
            if (moduleCount > 16) {
                throw new IllegalArgumentException("Too many robot modules");
            }
            List<String> moduleIds = new ArrayList<>(moduleCount);
            for (int index = 0; index < moduleCount; index++) {
                moduleIds.add(readString(input));
            }
            long stored = input.readLong();
            long capacity = input.readLong();
            long maxInput = input.readLong();
            long maxOutput = input.readLong();
            int durability = input.readInt();
            int maxDurability = input.readInt();
            int hardwareVersion = input.readUnsignedShort();
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing robot hardware snapshot data");
            }
            return new RobotHardwareSnapshot(id, chassisId, moduleIds, stored, capacity, maxInput, maxOutput,
                    durability, maxDurability, hardwareVersion);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode robot hardware snapshot", error);
        }
    }

    public static String encodeBase64(RobotHardwareSnapshot snapshot) {
        String encoded = Base64.getEncoder().encodeToString(encode(snapshot));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded robot hardware snapshot is too large");
        }
        return encoded;
    }

    public static RobotHardwareSnapshot decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded robot hardware snapshot");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded));
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded robot hardware snapshot", error);
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_STRING_BYTES) {
            throw new IOException("Robot hardware snapshot string is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > MAX_STRING_BYTES || length > input.available()) {
            throw new IOException("Invalid robot hardware snapshot string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical robot hardware snapshot string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid robot hardware snapshot string", error);
        }
    }

    private static long crc(byte[] bytes) {
        return crc(bytes, 0, bytes.length);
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
