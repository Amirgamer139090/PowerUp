package dev.powerup.runtime.scheduler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.CRC32;

public record SchedulerCheckpoint(long taskId, TaskStatus status, long deadline, long instructionsExecuted,
                                  long schedulerTime, byte[] vmCheckpoint) {
    private static final byte[] MAGIC = new byte[]{'V', 'M', 'S', 'C', 'H', 'C', 'K', '1'};
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 62;
    private static final int FOOTER_SIZE = 4;
    private static final int OVERHEAD = HEADER_SIZE + FOOTER_SIZE;

    public SchedulerCheckpoint {
        status = Objects.requireNonNull(status, "status");
        vmCheckpoint = Objects.requireNonNull(vmCheckpoint, "vmCheckpoint").clone();
        if (taskId <= 0 || instructionsExecuted < 0 || schedulerTime < 0 || deadline < -1
                || (status != TaskStatus.READY && status != TaskStatus.WAITING)
                || (status == TaskStatus.READY && deadline != -1)
                || (status == TaskStatus.WAITING && deadline < 0)) {
            throw new IllegalArgumentException("Invalid scheduler checkpoint metadata");
        }
    }

    public static int overhead() {
        return OVERHEAD;
    }

    @Override
    public byte[] vmCheckpoint() {
        return vmCheckpoint.clone();
    }

    public byte[] toBytes() {
        if (vmCheckpoint.length > Integer.MAX_VALUE - OVERHEAD) {
            throw new IllegalArgumentException("Scheduler checkpoint is too large");
        }
        byte[] record = new byte[OVERHEAD + vmCheckpoint.length];
        ByteBuffer output = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN);
        output.put(MAGIC);
        output.putShort((short) VERSION);
        output.putInt(HEADER_SIZE);
        output.putInt(vmCheckpoint.length);
        output.putLong(taskId);
        output.put((byte) status.ordinal());
        output.put(new byte[3]);
        output.putLong(deadline);
        output.putLong(instructionsExecuted);
        output.putLong(schedulerTime);
        output.putInt(0);
        output.putInt((int) crc(vmCheckpoint));
        output.put(vmCheckpoint);
        output.putInt((int) crc(record, 0, record.length - FOOTER_SIZE));
        return record;
    }

    public static SchedulerCheckpoint fromBytes(byte[] record, long maximumBytes) {
        Objects.requireNonNull(record, "record");
        if (record.length < OVERHEAD) {
            throw new IllegalArgumentException("Truncated scheduler checkpoint");
        }
        if (record.length > maximumBytes) {
            throw new IllegalArgumentException("Scheduler checkpoint exceeds its byte limit");
        }
        ByteBuffer input = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN);
        byte[] magic = new byte[MAGIC.length];
        input.get(magic);
        if (!Arrays.equals(MAGIC, magic) || Short.toUnsignedInt(input.getShort()) != VERSION
                || input.getInt() != HEADER_SIZE) {
            throw new IllegalArgumentException("Unsupported scheduler checkpoint header");
        }
        long payloadLength = Integer.toUnsignedLong(input.getInt());
        if (payloadLength != record.length - OVERHEAD || payloadLength > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Scheduler checkpoint payload length is inconsistent");
        }
        long taskId = input.getLong();
        int statusOrdinal = Byte.toUnsignedInt(input.get());
        input.get(new byte[3]);
        long deadline = input.getLong();
        long instructions = input.getLong();
        long schedulerTime = input.getLong();
        int flags = input.getInt();
        int payloadCrc = input.getInt();
        if (flags != 0 || statusOrdinal >= TaskStatus.values().length) {
            throw new IllegalArgumentException("Invalid scheduler checkpoint metadata");
        }
        byte[] payload = new byte[(int) payloadLength];
        input.get(payload);
        int footer = input.getInt();
        if (footer != (int) crc(record, 0, record.length - FOOTER_SIZE) || payloadCrc != (int) crc(payload)) {
            throw new IllegalArgumentException("Scheduler checkpoint integrity check failed");
        }
        return new SchedulerCheckpoint(taskId, TaskStatus.values()[statusOrdinal], deadline, instructions, schedulerTime,
                payload);
    }

    private static long crc(byte[] bytes) {
        return crc(bytes, 0, bytes.length);
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }
}
