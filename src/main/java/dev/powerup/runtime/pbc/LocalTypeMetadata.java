package dev.powerup.runtime.pbc;

import dev.powerup.language.types.TypeDescriptor;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes and deserializes per-instruction local variable type annotations
 * for PBC modules. Stored as an optional section (SECTION_LOCAL_TYPES = 0x0106).
 *
 * Each entry maps a (functionId, bytecodeOffset) pair to a TypeDescriptor.
 * The bytecodeOffset identifies the specific STORE_LOCAL instruction that
 * stores to an annotated local variable. This design remains correct when
 * VM local slots are reused because the type is tied to the instruction,
 * not the slot.
 *
 * Binary layout:
 *   u32: entry count
 *   For each entry:
 *     u32: functionId
 *     u32: bytecodeOffset
 *     type descriptor (same encoding as TypeMetadata)
 */
public final class LocalTypeMetadata {
    private LocalTypeMetadata() {
    }

    public record Key(int functionId, int bytecodeOffset) {
    }

    public static byte[] encode(Map<Key, TypeDescriptor> storeTypes,
            List<PbcModule.Text> names) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeU32(out, storeTypes.size());
        for (Map.Entry<Key, TypeDescriptor> entry : storeTypes.entrySet()) {
            writeU32(out, entry.getKey().functionId());
            writeU32(out, entry.getKey().bytecodeOffset());
            TypeMetadata.writeTypeDescriptor(out, entry.getValue(), names);
        }
        return out.toByteArray();
    }

    public static Map<Key, TypeDescriptor> decode(byte[] data, List<PbcModule.Text> names) {
        Map<Key, TypeDescriptor> result = new HashMap<>();
        int[] pos = {0};
        long count = readU32(data, pos);
        if (count > 0xFFFF) {
            throw new IllegalArgumentException("Too many local type entries: " + count);
        }
        for (long i = 0; i < count; i++) {
            long functionId = readU32(data, pos);
            long offset = readU32(data, pos);
            if (functionId > 0xFFFF || offset > 0xFFFFFF) {
                throw new IllegalArgumentException("Local type key out of range");
            }
            TypeDescriptor type = TypeMetadata.readTypeDescriptor(data, pos, names);
            result.put(new Key((int) functionId, (int) offset), type);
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
