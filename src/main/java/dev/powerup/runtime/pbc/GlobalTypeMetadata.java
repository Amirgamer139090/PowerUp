package dev.powerup.runtime.pbc;

import dev.powerup.language.types.TypeDescriptor;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes and deserializes global variable type annotations for PBC modules.
 * Stored as an optional section (SECTION_GLOBAL_TYPES = 0x0104).
 *
 * Binary layout:
 *   u32: entry count
 *   For each entry:
 *     u32: globalSlot
 *     type descriptor (same encoding as TypeMetadata)
 */
public final class GlobalTypeMetadata {
    private GlobalTypeMetadata() {
    }

    public record Entry(int globalSlot, TypeDescriptor type) {
    }

    public static byte[] encode(Map<Integer, TypeDescriptor> slotTypes,
            List<PbcModule.Text> names) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeU32(out, slotTypes.size());
        for (Map.Entry<Integer, TypeDescriptor> entry : slotTypes.entrySet()) {
            writeU32(out, entry.getKey());
            TypeMetadata.writeTypeDescriptor(out, entry.getValue(), names);
        }
        return out.toByteArray();
    }

    public static Map<Integer, TypeDescriptor> decode(byte[] data, List<PbcModule.Text> names) {
        Map<Integer, TypeDescriptor> result = new HashMap<>();
        int[] pos = {0};
        long count = readU32(data, pos);
        if (count > 0xFFFF) {
            throw new IllegalArgumentException("Too many global type entries: " + count);
        }
        for (long i = 0; i < count; i++) {
            long slot = readU32(data, pos);
            if (slot > 0xFFFF) {
                throw new IllegalArgumentException("Global slot out of range: " + slot);
            }
            TypeDescriptor type = TypeMetadata.readTypeDescriptor(data, pos, names);
            result.put((int) slot, type);
        }
        return Map.copyOf(result);
    }

    private static void writeU32(ByteArrayOutputStream out, long value) {
        out.write((int) ((value >>> 24) & 0xFF));
        out.write((int) ((value >>> 16) & 0xFF));
        out.write((int) ((value >>> 8) & 0xFF));
        out.write((int) (value & 0xFF));
    }

    private static long readU32(byte[] data, int[] pos) {
        if (pos[0] + 4 > data.length) {
            throw new IllegalArgumentException("Truncated u32");
        }
        long result = ((long) (data[pos[0]] & 0xFF) << 24)
                | ((long) (data[pos[0] + 1] & 0xFF) << 16)
                | ((long) (data[pos[0] + 2] & 0xFF) << 8)
                | ((long) (data[pos[0] + 3] & 0xFF));
        pos[0] += 4;
        return result;
    }
}
