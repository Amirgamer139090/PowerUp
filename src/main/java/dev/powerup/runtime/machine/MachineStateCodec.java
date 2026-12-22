package dev.powerup.runtime.machine;

import dev.powerup.runtime.device.MachineState;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32;

public final class MachineStateCodec {
    private static final int MAGIC = 0x504D3147;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_STRING_BYTES = 256;

    private MachineStateCodec() {
    }

    public static byte[] encode(MachineData data) {
        if (data == null) {
            throw new NullPointerException("data");
        }
        if (data.rules().size() > MachineLimits.MAX_CONFIG_ENTRIES || data.destinations().size() > 2) {
            throw new IllegalArgumentException("Machine state exceeds collection limits");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            writeString(output, data.id());
            output.writeByte(data.kind().ordinal());
            output.writeByte(data.state().ordinal());
            output.writeLong(data.energyStored());
            output.writeLong(data.energyCapacity());
            output.writeLong(data.maxEnergyInput());
            output.writeLong(data.maxEnergyOutput());
            writeInventory(output, data.input());
            output.writeBoolean(data.output() != null);
            if (data.output() != null) {
                writeInventory(output, data.output());
            }
            output.writeByte(data.destinations().size());
            for (MachineInventory destination : data.destinations()) {
                writeInventory(output, destination);
            }
            writeString(output, data.selectedRecipe());
            output.writeByte(data.speed());
            output.writeShort(data.rules().size());
            for (Map.Entry<String, String> rule : new TreeMap<>(data.rules()).entrySet()) {
                writeString(output, rule.getKey());
                writeString(output, rule.getValue());
            }
            writeString(output, data.defaultDestination());
            output.writeBoolean(data.operation() != null);
            if (data.operation() != null) {
                writeOperation(output, data.operation());
            }
            output.writeShort(data.lastProgress());
            writeString(output, data.diagnostic());
            output.flush();
            byte[] payload = bytes.toByteArray();
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            writeInt(record, payload.length, (int) crc(payload, 0, payload.length));
            if (record.length > MachineLimits.MAX_STATE_BYTES) {
                throw new IllegalArgumentException("Machine state exceeds its byte limit");
            }
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode machine state", error);
        }
    }

    public static MachineData decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MachineLimits.MAX_STATE_BYTES) {
            throw new IllegalArgumentException("Invalid machine state length");
        }
        int expected = readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Machine state CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported machine state version");
            }
            String id = readString(input);
            MachineKind kind = enumValue(MachineKind.class, input.readUnsignedByte());
            MachineState state = enumValue(MachineState.class, input.readUnsignedByte());
            long stored = input.readLong();
            long capacity = input.readLong();
            long maxInput = input.readLong();
            long maxOutput = input.readLong();
            MachineInventory inputInventory = readInventory(input);
            MachineInventory output = input.readBoolean() ? readInventory(input) : null;
            int destinationCount = input.readUnsignedByte();
            if (destinationCount > 2) {
                throw new IllegalArgumentException("Too many machine destinations");
            }
            List<MachineInventory> destinations = new ArrayList<>(destinationCount);
            for (int index = 0; index < destinationCount; index++) {
                destinations.add(readInventory(input));
            }
            String selectedRecipe = readString(input);
            int speed = input.readUnsignedByte();
            int ruleCount = input.readUnsignedShort();
            if (ruleCount > MachineLimits.MAX_CONFIG_ENTRIES) {
                throw new IllegalArgumentException("Too many machine routes");
            }
            TreeMap<String, String> rules = new TreeMap<>();
            for (int index = 0; index < ruleCount; index++) {
                String item = readString(input);
                String destination = readString(input);
                if (rules.putIfAbsent(item, destination) != null) {
                    throw new IllegalArgumentException("Duplicate machine route");
                }
            }
            String defaultDestination = readString(input);
            MachineOperation operation = input.readBoolean() ? readOperation(input) : null;
            int lastProgress = input.readUnsignedShort();
            String diagnostic = readString(input);
            if (input.available() != 0) {
                throw new IllegalArgumentException("Trailing machine state data");
            }
            return new MachineData(id, kind, state, stored, capacity, maxInput, maxOutput, inputInventory, output,
                    destinations, selectedRecipe, speed, rules, defaultDestination, operation, lastProgress, diagnostic);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode machine state", error);
        }
    }

    private static void writeOperation(DataOutputStream output, MachineOperation operation) throws IOException {
        writeString(output, operation.recipeId());
        writeItems(output, operation.reservedInputs());
        writeItems(output, operation.outputs());
        output.writeLong(operation.durationTicks());
        output.writeLong(operation.energyPerTick());
        output.writeLong(operation.progress());
    }

    private static MachineOperation readOperation(DataInputStream input) throws IOException {
        String recipe = readString(input);
        List<MachineItem> reserved = readItems(input);
        List<MachineItem> outputs = readItems(input);
        long duration = input.readLong();
        long energy = input.readLong();
        long progress = input.readLong();
        return new MachineOperation(recipe, reserved, outputs, duration, energy, progress);
    }

    private static void writeInventory(DataOutputStream output, MachineInventory inventory) throws IOException {
        output.writeByte(inventory.slots());
        output.writeInt(inventory.maxCount());
        output.writeShort(inventory.size());
        for (Map.Entry<String, Long> entry : inventory.contents().entrySet()) {
            writeString(output, entry.getKey());
            output.writeLong(entry.getValue());
        }
    }

    private static MachineInventory readInventory(DataInputStream input) throws IOException {
        int slots = input.readUnsignedByte();
        int maxCount = input.readInt();
        int count = input.readUnsignedShort();
        if (count > MachineLimits.MAX_INVENTORY_SLOTS) {
            throw new IllegalArgumentException("Too many inventory entries");
        }
        MachineInventory inventory = new MachineInventory(slots, maxCount);
        for (int index = 0; index < count; index++) {
            String itemId = readString(input);
            long amount = input.readLong();
            MachineItem item = new MachineItem(itemId, amount);
            if (inventory.get(itemId) != 0 || !inventory.insertExact(item.itemId(), item.count())) {
                throw new IllegalArgumentException("Invalid or duplicate inventory entry");
            }
        }
        return inventory;
    }

    private static void writeItems(DataOutputStream output, List<MachineItem> items) throws IOException {
        output.writeByte(items.size());
        for (MachineItem item : items) {
            writeString(output, item.itemId());
            output.writeLong(item.count());
        }
    }

    private static List<MachineItem> readItems(DataInputStream input) throws IOException {
        int count = input.readUnsignedByte();
        if (count > MachineLimits.MAX_RECIPE_ITEMS) {
            throw new IllegalArgumentException("Too many recipe items");
        }
        List<MachineItem> items = new ArrayList<>(count);
        Set<String> itemIds = new HashSet<>();
        for (int index = 0; index < count; index++) {
            MachineItem item = new MachineItem(readString(input), input.readLong());
            if (!itemIds.add(item.itemId())) {
                throw new IllegalArgumentException("Duplicate machine operation item");
            }
            items.add(item);
        }
        return List.copyOf(items);
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        if (value == null) {
            throw new IOException("Null machine state string");
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_STRING_BYTES) {
            throw new IOException("Machine state string is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input) throws IOException {
        int length = input.readUnsignedShort();
        if (length > MAX_STRING_BYTES || length > input.available()) {
            throw new IOException("Invalid machine state string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical machine state string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid machine state string", error);
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) {
        E[] values = type.getEnumConstants();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IllegalArgumentException("Invalid machine state enum");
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
