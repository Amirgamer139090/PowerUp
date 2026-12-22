package dev.powerup.runtime.robot;

import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.ProgramId;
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
import java.util.Set;
import java.util.zip.CRC32;

public final class RobotProgramAssignmentCodec {
    private static final int MAGIC = 0x52505231;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_STRING_BYTES = 256;
    private static final int MAX_RECORD_BYTES = RobotProgramAssignment.MAX_PROGRAM_BYTES + 1_024;
    private static final int MAX_BASE64_CHARS = 1_400_000;

    private RobotProgramAssignmentCodec() {
    }

    public static byte[] encode(RobotProgramAssignment assignment) {
        if (assignment == null) {
            throw new NullPointerException("assignment");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            writeString(output, assignment.programId().value());
            writeString(output, assignment.entrypoint());
            output.writeLong(assignment.fingerprint());
            byte[] program = assignment.encodedModule();
            output.writeInt(program.length);
            output.write(program);
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Robot program assignment exceeds its record limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            writeInt(record, payload.length, (int) crc(payload));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode robot program assignment", error);
        }
    }

    public static RobotProgramAssignment decode(byte[] record, Set<Capability> supportedCapabilities) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid robot program assignment length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Robot program assignment CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported robot program assignment version");
            }
            String programId = readString(input);
            String entrypoint = readString(input);
            long fingerprint = input.readLong();
            int programLength = input.readInt();
            if (programLength <= 0 || programLength > RobotProgramAssignment.MAX_PROGRAM_BYTES
                    || programLength != input.available()) {
                throw new IllegalArgumentException("Invalid robot program assignment payload length");
            }
            byte[] program = input.readNBytes(programLength);
            ComputerProgramReference reference = new ComputerProgramReference(ProgramId.of(programId), entrypoint);
            return RobotProgramAssignment.fromEncoded(reference, program, fingerprint, supportedCapabilities);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode robot program assignment", error);
        }
    }

    public static String encodeBase64(RobotProgramAssignment assignment) {
        String encoded = Base64.getEncoder().encodeToString(encode(assignment));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded robot program assignment is too large");
        }
        return encoded;
    }

    public static RobotProgramAssignment decodeBase64(String encoded, Set<Capability> supportedCapabilities) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded robot program assignment");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded), supportedCapabilities);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded robot program assignment", error);
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_STRING_BYTES) {
            throw new IOException("Robot program assignment string is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > MAX_STRING_BYTES || length > input.available()) {
            throw new IOException("Invalid robot program assignment string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical robot program assignment string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid robot program assignment string", error);
        }
    }

    private static long crc(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length);
        return crc.getValue();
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
