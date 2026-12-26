package dev.powerup.hardware.runtime;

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
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.zip.CRC32;

public final class HardwareRuntimeStateCodec {
    private static final int MAGIC = 0x48575331;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 4_096;
    private static final int MAX_TEXT_BYTES = 128;

    private HardwareRuntimeStateCodec() {
    }

    public static byte[] encode(HardwareRuntimeState state) {
        if (state == null) {
            throw new IllegalArgumentException("Hardware runtime state is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeLong(state.computerId().getMostSignificantBits());
            output.writeLong(state.computerId().getLeastSignificantBits());
            writeString(output, state.profileFingerprint());
            output.writeShort(state.state().ordinal());
            output.writeBoolean(state.batteryChargeWattHours().isPresent());
            if (state.batteryChargeWattHours().isPresent()) {
                output.writeDouble(state.batteryChargeWattHours().getAsDouble());
            }
            output.writeLong(state.tickCount());
            output.writeShort(state.programIds().size());
            for (String programId : state.programIds()) {
                writeString(output, programId);
            }
            output.flush();
            return footer(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode hardware runtime state", error);
        }
    }

    public static String encodeBase64(HardwareRuntimeState state) {
        return Base64.getEncoder().encodeToString(encode(state));
    }

    public static HardwareRuntimeState decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES + 16 || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid hardware runtime state record length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Hardware runtime state CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported hardware runtime state version");
            }
            UUID id = new UUID(input.readLong(), input.readLong());
            String fingerprint = readString(input);
            if (!fingerprint.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid hardware profile fingerprint");
            }
            int stateOrdinal = input.readUnsignedShort();
            HardwareExecutionState[] states = HardwareExecutionState.values();
            if (stateOrdinal >= states.length) {
                throw new IllegalArgumentException("Invalid hardware execution state");
            }
            boolean battery = input.readBoolean();
            double charge = battery ? input.readDouble() : 0;
            if (battery && (!Double.isFinite(charge) || charge < 0)) {
                throw new IllegalArgumentException("Invalid battery charge");
            }
            long ticks = input.readLong();
            if (ticks < 0) {
                throw new IllegalArgumentException("Invalid hardware tick count");
            }
            int count = input.readUnsignedShort();
            if (count > 64) {
                throw new IllegalArgumentException("Too many hardware program identifiers");
            }
            List<String> programs = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                String program = readString(input);
                ProgramId.of(program);
                if (programs.contains(program)) {
                    throw new IllegalArgumentException("Duplicate hardware program identifier");
                }
                programs.add(program);
            }
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing hardware runtime state data");
            }
            return new HardwareRuntimeState(id, fingerprint, states[stateOrdinal],
                    battery ? OptionalDouble.of(charge) : OptionalDouble.empty(), ticks, programs);
        } catch (IOException | IllegalArgumentException error) {
            throw new IllegalArgumentException("Malformed hardware runtime state record", error);
        }
    }

    public static HardwareRuntimeState decodeBase64(String encoded) {
        if (encoded == null) {
            throw new IllegalArgumentException("Hardware runtime state is missing");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded));
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid hardware runtime state Base64", error);
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_TEXT_BYTES || encoded.length > 0xFFFF) {
            throw new IllegalArgumentException("Hardware runtime state text is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException, CharacterCodingException {
        int length = input.readUnsignedShort();
        if (length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("Hardware runtime state text is too long");
        }
        byte[] encoded = input.readNBytes(length);
        if (encoded.length != length) {
            throw new IOException("Truncated hardware runtime state text");
        }
        String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
        if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
            throw new CharacterCodingException();
        }
        return value;
    }

    private static byte[] footer(byte[] payload) {
        long value = crc(payload, 0, payload.length);
        byte[] result = java.util.Arrays.copyOf(payload, payload.length + FOOTER_BYTES);
        for (int index = 0; index < FOOTER_BYTES; index++) {
            result[payload.length + index] = (byte) (value >>> (24 - index * 8));
        }
        return result;
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static int readInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) << 24 | (bytes[offset + 1] & 0xFF) << 16
                | (bytes[offset + 2] & 0xFF) << 8 | bytes[offset + 3] & 0xFF;
    }
}
