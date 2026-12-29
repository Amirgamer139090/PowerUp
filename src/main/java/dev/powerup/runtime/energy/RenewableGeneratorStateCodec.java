package dev.powerup.runtime.energy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;

public final class RenewableGeneratorStateCodec {
    private static final byte[] MAGIC = new byte[]{'R', 'G', 'S', '1'};
    private static final int PAYLOAD_BYTES = 28;
    private static final int RECORD_BYTES = 32;

    private RenewableGeneratorStateCodec() {
    }

    public static byte[] encode(RenewableGeneratorState state) {
        if (state == null) {
            throw new NullPointerException("state");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(PAYLOAD_BYTES);
            DataOutputStream output = new DataOutputStream(bytes);
            output.write(MAGIC);
            output.writeLong(state.stored());
            output.writeLong(state.generationTick());
            output.writeLong(state.lastGeneration());
            output.flush();
            byte[] payload = bytes.toByteArray();
            byte[] record = Arrays.copyOf(payload, RECORD_BYTES);
            writeInt(record, PAYLOAD_BYTES, (int) crc(payload));
            return record;
        } catch (IOException error) {
            throw new IllegalStateException("Cannot encode renewable generator state", error);
        }
    }

    public static RenewableGeneratorState decode(byte[] record) {
        if (record == null || record.length != RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid renewable generator state length");
        }
        for (int index = 0; index < MAGIC.length; index++) {
            if (record[index] != MAGIC[index]) {
                throw new IllegalArgumentException("Invalid renewable generator state magic");
            }
        }
        int expected = readInt(record, PAYLOAD_BYTES);
        if (expected != (int) crc(record, 0, PAYLOAD_BYTES)) {
            throw new IllegalArgumentException("Renewable generator state CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, PAYLOAD_BYTES));
            input.skipNBytes(MAGIC.length);
            long stored = input.readLong();
            long generationTick = input.readLong();
            long lastGeneration = input.readLong();
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing renewable generator state data");
            }
            return new RenewableGeneratorState(stored, generationTick, lastGeneration);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode renewable generator state", error);
        }
    }

    private static int crc(byte[] bytes) {
        return (int) crc(bytes, 0, bytes.length);
    }

    private static int crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return (int) crc.getValue();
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
