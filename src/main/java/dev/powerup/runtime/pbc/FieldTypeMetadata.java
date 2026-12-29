package dev.powerup.runtime.pbc;

import dev.powerup.language.types.TypeDescriptor;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes and deserializes typed instance field metadata for PBC modules.
 * Stored as an optional section (SECTION_FIELD_TYPES = 0x0105).
 *
 * Binary layout:
 *   u32: entry count
 *   For each entry:
 *     u32: classNameIndex (into module names table)
 *     u32: fieldNameIndex (into module names table)
 *     type descriptor (same encoding as TypeMetadata)
 */
public final class FieldTypeMetadata {
    private FieldTypeMetadata() {
    }

    public record Key(String className, String fieldName) {
    }

    public static byte[] encode(Map<Key, TypeDescriptor> fieldTypes,
            List<PbcModule.Text> names) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeU32(out, fieldTypes.size());
        for (Map.Entry<Key, TypeDescriptor> entry : fieldTypes.entrySet()) {
            writeU32(out, findNameIndex(entry.getKey().className(), names));
            writeU32(out, findNameIndex(entry.getKey().fieldName(), names));
            TypeMetadata.writeTypeDescriptor(out, entry.getValue(), names);
        }
        return out.toByteArray();
    }

    public static Map<Key, TypeDescriptor> decode(byte[] data, List<PbcModule.Text> names) {
        Map<Key, TypeDescriptor> result = new HashMap<>();
        int[] pos = {0};
        long count = readU32(data, pos);
        if (count > 0xFFFF) {
            throw new IllegalArgumentException("Too many field type entries: " + count);
        }
        for (long i = 0; i < count; i++) {
            long classIdx = readU32(data, pos);
            long fieldIdx = readU32(data, pos);
            if (classIdx >= names.size() || fieldIdx >= names.size()) {
                throw new IllegalArgumentException("Field type name index out of bounds");
            }
            String className = new String(names.get((int) classIdx).utf8(), StandardCharsets.UTF_8);
            String fieldName = new String(names.get((int) fieldIdx).utf8(), StandardCharsets.UTF_8);
            TypeDescriptor type = TypeMetadata.readTypeDescriptor(data, pos, names);
            result.put(new Key(className, fieldName), type);
        }
        return Map.copyOf(result);
    }

    private static int findNameIndex(String name, List<PbcModule.Text> names) {
        for (int i = 0; i < names.size(); i++) {
            String existing = new String(names.get(i).utf8(), StandardCharsets.UTF_8);
            if (existing.equals(name)) {
                return i;
            }
        }
        throw new IllegalArgumentException("Name '" + name + "' is not present in the PBC names table");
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
