package dev.powerup.runtime.pbc;

import dev.powerup.language.types.TypeDescriptor;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Serializes and deserializes type metadata for PBC modules.
 * Stored as an optional section (SECTION_TYPES = 0x0103).
 *
 * Binary layout:
 *   u32: record count
 *   For each record:
 *     u32: functionId
 *     u32: parameterTypeCount (0xFFFFFFFF if no annotations)
 *     For each parameter type: type descriptor
 *     type descriptor: return type (or unknown if no annotation)
 *
 * Type descriptor encoding:
 *   u8: kind (0=primitive, 1=union, 2=collection, 3=classRef, 4=function, 5=unknown)
 *   primitive: u8 primitiveKind (0=int, 1=float, 2=bool, 3=str, 4=none)
 *   union: u8 memberCount, then memberCount type descriptors
 *   collection: u8 collectionKind (0=list, 1=dict), then element type descriptors
 *   classRef: u32 nameIndex (into module names table)
 *   function: u32 paramCount, paramCount type descriptors, return type descriptor
 *   unknown: (no additional data)
 */
public final class TypeMetadata {
    private TypeMetadata() {
    }

    public record FunctionTypes(int functionId, List<TypeDescriptor> parameterTypes,
                                TypeDescriptor returnType, boolean hasAnnotations) {
    }

    public static byte[] encode(List<FunctionTypes> records, List<PbcModule.Text> names) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeU32(out, records.size());
        for (FunctionTypes record : records) {
            writeU32(out, record.functionId());
            if (!record.hasAnnotations()) {
                writeU32(out, 0xFFFFFFFFL);
                writeTypeDescriptor(out, TypeDescriptor.unknown(), names);
                continue;
            }
            writeU32(out, record.parameterTypes().size());
            for (TypeDescriptor paramType : record.parameterTypes()) {
                writeTypeDescriptor(out, paramType, names);
            }
            writeTypeDescriptor(out, record.returnType(), names);
        }
        return out.toByteArray();
    }

    public static List<FunctionTypes> decode(byte[] data, List<PbcModule.Text> names) {
        List<FunctionTypes> records = new ArrayList<>();
        int[] pos = {0};
        long count = readU32(data, pos);
        if (count > 0xFFFF) {
            throw new IllegalArgumentException("Too many type records: " + count);
        }
        for (long i = 0; i < count; i++) {
            int functionId = (int) readU32(data, pos);
            long paramCount = readU32(data, pos);
            if (paramCount == 0xFFFFFFFFL) {
                TypeDescriptor returnType = readTypeDescriptor(data, pos, names);
                records.add(new FunctionTypes(functionId, List.of(), returnType, false));
                continue;
            }
            if (paramCount > 0xFFFF) {
                throw new IllegalArgumentException("Too many parameter types: " + paramCount);
            }
            List<TypeDescriptor> params = new ArrayList<>();
            for (long p = 0; p < paramCount; p++) {
                params.add(readTypeDescriptor(data, pos, names));
            }
            TypeDescriptor returnType = readTypeDescriptor(data, pos, names);
            records.add(new FunctionTypes(functionId, List.copyOf(params), returnType, true));
        }
        return List.copyOf(records);
    }

    static void writeTypeDescriptor(ByteArrayOutputStream out, TypeDescriptor type,
            List<PbcModule.Text> names) {
        if (type instanceof TypeDescriptor.Primitive p) {
            out.write(0);
            out.write(switch (p.kind()) {
                case INT -> 0;
                case FLOAT -> 1;
                case BOOL -> 2;
                case STR -> 3;
                case NONE -> 4;
            });
        } else if (type instanceof TypeDescriptor.Union u) {
            out.write(1);
            out.write(u.members().size());
            for (TypeDescriptor member : u.members()) {
                writeTypeDescriptor(out, member, names);
            }
        } else if (type instanceof TypeDescriptor.Collection c) {
            out.write(2);
            out.write(c.kind() == TypeDescriptor.CollectionKind.LIST ? 0 : 1);
            for (TypeDescriptor element : c.elementTypes()) {
                writeTypeDescriptor(out, element, names);
            }
        } else if (type instanceof TypeDescriptor.ClassRef cr) {
            if (cr.moduleName().isPresent()) {
                out.write(6);
                writeU32(out, findNameIndexString(cr.moduleName().orElseThrow(), names));
                writeU32(out, findNameIndexString(cr.className(), names));
            } else {
                out.write(3);
                int nameIndex = findNameIndex(cr, names);
                writeU32(out, nameIndex);
            }
        } else if (type instanceof TypeDescriptor.Function f) {
            out.write(4);
            writeU32(out, f.parameterTypes().size());
            for (TypeDescriptor param : f.parameterTypes()) {
                writeTypeDescriptor(out, param, names);
            }
            writeTypeDescriptor(out, f.returnType(), names);
        } else {
            out.write(5);
        }
    }

    private static int findNameIndex(TypeDescriptor.ClassRef classRef, List<PbcModule.Text> names) {
        String fullName = classRef.displayName();
        for (int i = 0; i < names.size(); i++) {
            String name = new String(names.get(i).utf8(), StandardCharsets.UTF_8);
            if (name.equals(fullName) || name.equals(classRef.className())) {
                return i;
            }
        }
        throw new IllegalArgumentException(
                "Class name '" + fullName + "' is not present in the PBC names table");
    }

    private static int findNameIndexString(String name, List<PbcModule.Text> names) {
        for (int i = 0; i < names.size(); i++) {
            String existing = new String(names.get(i).utf8(), StandardCharsets.UTF_8);
            if (existing.equals(name)) {
                return i;
            }
        }
        throw new IllegalArgumentException(
                "Name '" + name + "' is not present in the PBC names table");
    }

    static TypeDescriptor readTypeDescriptor(byte[] data, int[] pos, List<PbcModule.Text> names) {
        if (pos[0] >= data.length) {
            throw new IllegalArgumentException("Truncated type descriptor");
        }
        int kind = data[pos[0]++] & 0xFF;
        return switch (kind) {
            case 0 -> {
                int pk = data[pos[0]++] & 0xFF;
                yield switch (pk) {
                    case 0 -> TypeDescriptor.intType();
                    case 1 -> TypeDescriptor.floatType();
                    case 2 -> TypeDescriptor.boolType();
                    case 3 -> TypeDescriptor.strType();
                    case 4 -> TypeDescriptor.noneType();
                    default -> throw new IllegalArgumentException("Invalid primitive kind: " + pk);
                };
            }
            case 1 -> {
                int memberCount = data[pos[0]++] & 0xFF;
                if (memberCount == 0 || memberCount > TypeDescriptor.MAX_UNION_MEMBERS) {
                    throw new IllegalArgumentException("Invalid union member count: " + memberCount);
                }
                List<TypeDescriptor> members = new ArrayList<>();
                for (int i = 0; i < memberCount; i++) {
                    members.add(readTypeDescriptor(data, pos, names));
                }
                yield new TypeDescriptor.Union(members);
            }
            case 2 -> {
                int ck = data[pos[0]++] & 0xFF;
                TypeDescriptor.CollectionKind collectionKind =
                        ck == 0 ? TypeDescriptor.CollectionKind.LIST : TypeDescriptor.CollectionKind.DICT;
                int elementCount = collectionKind == TypeDescriptor.CollectionKind.LIST ? 1 : 2;
                List<TypeDescriptor> elements = new ArrayList<>();
                for (int i = 0; i < elementCount; i++) {
                    elements.add(readTypeDescriptor(data, pos, names));
                }
                yield new TypeDescriptor.Collection(collectionKind, elements);
            }
            case 3 -> {
                long nameIndex = readU32(data, pos);
                if (nameIndex == 0xFFFFFFFFL) {
                    throw new IllegalArgumentException(
                            "ClassRef contains unresolved name index sentinel");
                }
                if (nameIndex >= names.size()) {
                    throw new IllegalArgumentException("Class name index out of bounds: " + nameIndex);
                }
                String className = new String(names.get((int) nameIndex).utf8(), StandardCharsets.UTF_8);
                yield new TypeDescriptor.ClassRef(className);
            }
            case 6 -> {
                long moduleIndex = readU32(data, pos);
                long classIndex = readU32(data, pos);
                if (moduleIndex == 0xFFFFFFFFL || classIndex == 0xFFFFFFFFL) {
                    throw new IllegalArgumentException(
                            "Module-qualified ClassRef contains unresolved name index sentinel");
                }
                if (moduleIndex >= names.size() || classIndex >= names.size()) {
                    throw new IllegalArgumentException(
                            "Module-qualified ClassRef name index out of bounds");
                }
                String moduleName = new String(names.get((int) moduleIndex).utf8(),
                        StandardCharsets.UTF_8);
                String className = new String(names.get((int) classIndex).utf8(),
                        StandardCharsets.UTF_8);
                yield new TypeDescriptor.ClassRef(className, Optional.of(moduleName));
            }
            case 4 -> {
                long paramCount = readU32(data, pos);
                if (paramCount > 0xFFFF) {
                    throw new IllegalArgumentException("Too many function parameter types");
                }
                List<TypeDescriptor> params = new ArrayList<>();
                for (long i = 0; i < paramCount; i++) {
                    params.add(readTypeDescriptor(data, pos, names));
                }
                TypeDescriptor returnType = readTypeDescriptor(data, pos, names);
                yield new TypeDescriptor.Function(params, returnType);
            }
            case 5 -> TypeDescriptor.unknown();
            default -> throw new IllegalArgumentException("Invalid type descriptor kind: " + kind);
        };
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
