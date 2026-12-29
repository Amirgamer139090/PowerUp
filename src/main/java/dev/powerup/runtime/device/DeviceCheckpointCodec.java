package dev.powerup.runtime.device;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

public final class DeviceCheckpointCodec {
    private static final byte[] MAGIC = new byte[]{'D', 'V', 'C', 'K', 'P', 'T', '1', 0};
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 24;
    private static final int FOOTER_SIZE = 4;
    private static final int OVERHEAD = HEADER_SIZE + FOOTER_SIZE;
    private static final int MAX_CAPABILITIES = 8;

    private DeviceCheckpointCodec() {
    }

    public static byte[] encode(DeviceCheckpoint checkpoint, long maximumBytes) throws DeviceCheckpointException {
        if (checkpoint == null) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Checkpoint is missing");
        }
        if (checkpoint.pendingOperation()) {
            throw new DeviceCheckpointException("CHECKPOINT_PENDING_OPERATION",
                    "A pending device operation cannot be checkpointed");
        }
        byte[] program = utf8(checkpoint.programId().value());
        byte[] device = utf8(checkpoint.deviceId().value());
        byte[] scheduler = checkpoint.schedulerCheckpoint();
        long payloadSize = 64L + 12L + program.length + device.length + scheduler.length;
        for (Capability capability : checkpoint.capabilities()) {
            payloadSize += 4L + utf8(capability.id()).length;
        }
        long recordSize = OVERHEAD + payloadSize;
        if (recordSize > maximumBytes || recordSize > Integer.MAX_VALUE) {
            throw new DeviceCheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Device checkpoint exceeds its byte limit");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) payloadSize);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeLong(checkpoint.taskId());
            output.writeLong(checkpoint.schedulerTime());
            output.writeShort(checkpoint.apiVersion().major());
            output.writeShort(checkpoint.apiVersion().minor());
            output.writeLong(checkpoint.usage().operationCount());
            output.writeLong(checkpoint.usage().work());
            output.writeLong(checkpoint.usage().payloadBytes());
            output.writeLong(checkpoint.usage().messages());
            output.writeLong(checkpoint.usage().storageBytes());
            output.writeInt(checkpoint.capabilities().size());
            for (Capability capability : checkpoint.capabilities()) {
                writeString(output, capability.id());
            }
            writeString(output, checkpoint.programId().value());
            writeString(output, checkpoint.deviceId().value());
            output.writeInt(scheduler.length);
            output.write(scheduler);
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length != payloadSize) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Device checkpoint size mismatch");
            }
            byte[] record = new byte[OVERHEAD + payload.length];
            System.arraycopy(MAGIC, 0, record, 0, MAGIC.length);
            int position = MAGIC.length;
            position = putShort(record, position, VERSION);
            position = putShort(record, position, HEADER_SIZE);
            position = putInt(record, position, payload.length);
            position = putInt(record, position, 0);
            position = putInt(record, position, (int) crc(payload));
            System.arraycopy(payload, 0, record, position, payload.length);
            position += payload.length;
            putInt(record, position, (int) crc(record, 0, record.length - FOOTER_SIZE));
            return record;
        } catch (IOException error) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Cannot encode device checkpoint");
        }
    }

    public static DeviceCheckpoint decode(byte[] record, long maximumBytes) throws DeviceCheckpointException {
        if (record == null || record.length < OVERHEAD) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Truncated device checkpoint");
        }
        if (record.length > maximumBytes || record.length > Integer.MAX_VALUE) {
            throw new DeviceCheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Device checkpoint exceeds its byte limit");
        }
        Reader input = new Reader(record);
        byte[] magic = input.bytes(MAGIC.length);
        if (!Arrays.equals(MAGIC, magic)) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid device checkpoint magic");
        }
        int version = input.u16();
        int headerSize = input.u16();
        long payloadLength = input.u32();
        long flags = input.u32();
        long payloadCrc = input.u32();
        if (version != VERSION || headerSize != HEADER_SIZE) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Unsupported device checkpoint version");
        }
        if (flags != 0) {
            if (flags == 1) {
                throw new DeviceCheckpointException("CHECKPOINT_PENDING_OPERATION",
                        "A pending device operation cannot be restored");
            }
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid device checkpoint flags");
        }
        if (payloadLength != record.length - OVERHEAD || payloadLength > Integer.MAX_VALUE) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Device checkpoint payload length is invalid");
        }
        byte[] payload = input.bytes(payloadLength);
        long footer = input.u32();
        if (input.remaining() != 0 || footer != crc(record, 0, record.length - FOOTER_SIZE)
                || payloadCrc != crc(payload)) {
            throw new DeviceCheckpointException("CHECKPOINT_CRC_MISMATCH", "Device checkpoint integrity check failed");
        }
        Reader data = new Reader(payload);
        try {
            long taskId = data.i64();
            long schedulerTime = data.i64();
            int major = data.u16();
            int minor = data.u16();
            long operationCount = data.i64();
            long work = data.i64();
            long payloadBytes = data.i64();
            long messages = data.i64();
            long storageBytes = data.i64();
            long capabilityCount = data.u32();
            if (capabilityCount > MAX_CAPABILITIES) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Too many checkpoint capabilities");
            }
            List<Capability> capabilities = new ArrayList<>();
            for (long index = 0; index < capabilityCount; index++) {
                String id = data.string(32);
                Capability capability = Capability.fromId(id);
                if (capability == null || capabilities.contains(capability)) {
                    throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid checkpoint capability");
                }
                capabilities.add(capability);
            }
            ProgramId programId = new ProgramId(data.string(64));
            DeviceId deviceId = new DeviceId(data.string(64));
            long schedulerLength = data.u32();
            if (schedulerLength > data.remaining()) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid scheduler checkpoint length");
            }
            byte[] scheduler = data.bytes(schedulerLength);
            if (data.remaining() != 0) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Trailing device checkpoint data");
            }
            return new DeviceCheckpoint(taskId, programId, deviceId, new ApiVersion(major, minor), Set.copyOf(capabilities),
                    schedulerTime, new DeviceUsage(operationCount, work, payloadBytes, messages, storageBytes), scheduler,
                    false);
        } catch (DeviceCheckpointException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid device checkpoint metadata");
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = utf8(value);
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static int putShort(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 8);
        target[offset + 1] = (byte) value;
        return offset + 2;
    }

    private static int putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
        return offset + 4;
    }

    private static long crc(byte[] bytes) {
        return crc(bytes, 0, bytes.length);
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static final class Reader {
        private final byte[] bytes;
        private int position;

        private Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        private int remaining() {
            return bytes.length - position;
        }

        private void require(long amount) throws DeviceCheckpointException {
            if (amount < 0 || amount > remaining()) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Truncated device checkpoint");
            }
        }

        private int u16() throws DeviceCheckpointException {
            require(2);
            int value = (bytes[position] & 0xFF) << 8 | bytes[position + 1] & 0xFF;
            position += 2;
            return value;
        }

        private long u32() throws DeviceCheckpointException {
            require(4);
            long value = (long) (bytes[position] & 0xFF) << 24 | (long) (bytes[position + 1] & 0xFF) << 16
                    | (long) (bytes[position + 2] & 0xFF) << 8 | bytes[position + 3] & 0xFF;
            position += 4;
            return value;
        }

        private long i64() throws DeviceCheckpointException {
            require(8);
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = value << 8 | bytes[position + index] & 0xFFL;
            }
            position += 8;
            return value;
        }

        private byte[] bytes(long amount) throws DeviceCheckpointException {
            require(amount);
            if (amount > Integer.MAX_VALUE) {
                throw new DeviceCheckpointException("CHECKPOINT_LIMIT_EXCEEDED", "Device checkpoint field is too large");
            }
            byte[] result = Arrays.copyOfRange(bytes, position, position + (int) amount);
            position += (int) amount;
            return result;
        }

        private String string(long maximumBytes) throws DeviceCheckpointException {
            long length = u32();
            if (length > maximumBytes || length > remaining()) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid device checkpoint string length");
            }
            byte[] encoded = bytes(length);
            try {
                String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
                if (!Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                    throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Non-canonical device checkpoint UTF-8");
                }
                return value;
            } catch (CharacterCodingException error) {
                throw new DeviceCheckpointException("CHECKPOINT_INVALID", "Invalid device checkpoint UTF-8");
            }
        }
    }
}
