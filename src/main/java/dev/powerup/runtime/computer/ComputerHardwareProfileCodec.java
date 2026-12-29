package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.Capability;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

public final class ComputerHardwareProfileCodec {
    private static final int MAGIC = 0x50434857;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 2_048;
    private static final int MAX_CAPABILITIES = 8;

    private ComputerHardwareProfileCodec() {
    }

    public static byte[] encode(ComputerHardwareProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("Computer hardware profile is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeLong(profile.cpuInstructionBudget());
            output.writeLong(profile.ramCapacityBytes());
            output.writeLong(profile.storageCapacityBytes());
            output.writeInt(profile.maxActiveTasks());
            output.writeInt(profile.schedulerQuantumInstructions());
            output.writeLong(profile.maxInstructionsPerTick());
            output.writeLong(profile.energyCapacity());
            output.writeLong(profile.maxEnergyTransfer());
            output.writeShort(profile.supportedCapabilities().size());
            for (Capability capability : profile.supportedCapabilities()) {
                writeString(output, capability.id());
            }
            output.flush();
            byte[] payload = bytes.toByteArray();
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            putInt(record, payload.length, (int) crc(record, 0, payload.length));
            if (record.length > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Computer hardware profile exceeds its byte limit");
            }
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode computer hardware profile", error);
        }
    }

    public static ComputerHardwareProfile decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid computer hardware profile record");
        }
        int expectedCrc = readInt(record, record.length - FOOTER_BYTES);
        if (expectedCrc != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Computer hardware profile CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported computer hardware profile version");
            }
            long cpu = input.readLong();
            long ram = input.readLong();
            long storage = input.readLong();
            int tasks = input.readInt();
            int quantum = input.readInt();
            long tick = input.readLong();
            long energy = input.readLong();
            long transfer = input.readLong();
            int capabilityCount = input.readUnsignedShort();
            if (capabilityCount > MAX_CAPABILITIES) {
                throw new IllegalArgumentException("Too many computer capabilities");
            }
            List<Capability> capabilities = new ArrayList<>();
            for (int index = 0; index < capabilityCount; index++) {
                Capability capability = Capability.fromId(readString(input));
                if (capability == null || capabilities.contains(capability)) {
                    throw new IllegalArgumentException("Invalid computer capability");
                }
                capabilities.add(capability);
            }
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing computer hardware profile data");
            }
            return new ComputerHardwareProfile(cpu, ram, storage, tasks, quantum, tick, energy, transfer,
                    Set.copyOf(capabilities));
        } catch (IOException | RuntimeException error) {
            if (error instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException("Invalid computer hardware profile record", error);
        }
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > 64) {
            throw new IOException("Capability identifier is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > 64 || length > input.available()) {
            throw new IOException("Invalid capability identifier length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical capability identifier");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid capability identifier", error);
        }
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static void putInt(byte[] target, int offset, int value) {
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
