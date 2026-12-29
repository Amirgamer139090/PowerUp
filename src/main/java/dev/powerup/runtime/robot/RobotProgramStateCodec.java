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
import java.util.Base64;
import java.util.zip.CRC32;

public final class RobotProgramStateCodec {
    private static final int MAGIC = 0x52505331;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 600;
    private static final int MAX_BASE64_CHARS = 800;

    private RobotProgramStateCodec() {
    }

    public static byte[] encode(RobotProgramExecutionState state) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(32);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeByte(state.state().ordinal());
            writeString(output, state.diagnostic());
            output.flush();
            byte[] payload = bytes.toByteArray();
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            writeInt(record, payload.length, (int) crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode robot execution state", error);
        }
    }

    public static RobotProgramExecutionState decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid robot execution state length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Robot execution state CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported robot execution state version");
            }
            RobotExecutionState state = enumValue(RobotExecutionState.class, input.readUnsignedByte());
            String diagnostic = readString(input);
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing robot execution state data");
            }
            return new RobotProgramExecutionState(state, diagnostic);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode robot execution state", error);
        }
    }

    public static String encodeBase64(RobotProgramExecutionState state) {
        String encoded = Base64.getEncoder().encodeToString(encode(state));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded robot execution state is too large");
        }
        return encoded;
    }

    public static RobotProgramExecutionState decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded robot execution state");
        }
        return decode(Base64.getDecoder().decode(encoded));
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > 512) {
            throw new IOException("Robot execution diagnostic is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > 512 || length > input.available()) {
            throw new IOException("Invalid robot execution diagnostic length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical robot execution diagnostic");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid robot execution diagnostic", error);
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) {
        E[] values = type.getEnumConstants();
        if (ordinal >= values.length) {
            throw new IllegalArgumentException("Invalid robot execution state");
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
