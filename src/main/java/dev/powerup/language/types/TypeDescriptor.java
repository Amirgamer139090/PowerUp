package dev.powerup.language.types;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable type descriptor for the Power Up! type system.
 *
 * Types are dynamically typed by default. Annotations are optional and
 * provide static analysis and runtime enforcement where possible.
 */
public sealed interface TypeDescriptor permits TypeDescriptor.Primitive, TypeDescriptor.Union,
        TypeDescriptor.Collection, TypeDescriptor.ClassRef, TypeDescriptor.Function, TypeDescriptor.Unknown {

    int MAX_NESTING_DEPTH = 16;
    int MAX_UNION_MEMBERS = 8;

    String displayName();

    boolean isUnknown();

    default boolean isAssignableFrom(TypeDescriptor other) {
        return equals(other) || other.isUnknown() || this.isUnknown();
    }

    record Primitive(PrimitiveKind kind) implements TypeDescriptor {
        public Primitive {
            Objects.requireNonNull(kind, "kind");
        }

        @Override
        public String displayName() {
            return kind.displayName;
        }

        @Override
        public boolean isUnknown() {
            return false;
        }

        @Override
        public boolean isAssignableFrom(TypeDescriptor other) {
            if (other.isUnknown()) {
                return true;
            }
            if (other instanceof Primitive p) {
                return p.kind == kind || (kind == PrimitiveKind.FLOAT && p.kind == PrimitiveKind.INT);
            }
            if (kind == PrimitiveKind.NONE && other instanceof Primitive p && p.kind == PrimitiveKind.NONE) {
                return true;
            }
            return false;
        }
    }

    enum PrimitiveKind {
        INT("int"), FLOAT("float"), BOOL("bool"), STR("str"), NONE("None");

        final String displayName;

        PrimitiveKind(String displayName) {
            this.displayName = displayName;
        }

        public static Optional<PrimitiveKind> fromName(String name) {
            for (PrimitiveKind kind : values()) {
                if (kind.displayName.equals(name)) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }
    }

    record Union(List<TypeDescriptor> members) implements TypeDescriptor {
        public Union {
            members = List.copyOf(Objects.requireNonNull(members, "members"));
            if (members.isEmpty() || members.size() > MAX_UNION_MEMBERS) {
                throw new IllegalArgumentException("Union must have 1 to " + MAX_UNION_MEMBERS + " members");
            }
        }

        public static TypeDescriptor of(TypeDescriptor... types) {
            if (types.length == 1) {
                return types[0];
            }
            return new Union(List.of(types));
        }

        @Override
        public String displayName() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < members.size(); i++) {
                if (i > 0) {
                    sb.append(" | ");
                }
                sb.append(members.get(i).displayName());
            }
            return sb.toString();
        }

        @Override
        public boolean isUnknown() {
            return false;
        }

        @Override
        public boolean isAssignableFrom(TypeDescriptor other) {
            if (other.isUnknown()) {
                return true;
            }
            if (other instanceof Union u) {
                return u.members.stream().allMatch(m -> isAssignableFrom(m));
            }
            return members.stream().anyMatch(m -> m.isAssignableFrom(other));
        }
    }

    record Collection(CollectionKind kind, List<TypeDescriptor> elementTypes) implements TypeDescriptor {
        public Collection {
            kind = Objects.requireNonNull(kind, "kind");
            elementTypes = List.copyOf(Objects.requireNonNull(elementTypes, "elementTypes"));
        }

        @Override
        public String displayName() {
            return switch (kind) {
                case LIST -> "list[" + elementTypes.get(0).displayName() + "]";
                case DICT -> "dict[" + elementTypes.get(0).displayName() + ", "
                        + elementTypes.get(1).displayName() + "]";
            };
        }

        @Override
        public boolean isUnknown() {
            return false;
        }

        @Override
        public boolean isAssignableFrom(TypeDescriptor other) {
            if (other.isUnknown()) {
                return true;
            }
            if (other instanceof Collection c && c.kind == kind) {
                if (elementTypes.size() != c.elementTypes.size()) {
                    return false;
                }
                for (int i = 0; i < elementTypes.size(); i++) {
                    if (!elementTypes.get(i).isAssignableFrom(c.elementTypes.get(i))) {
                        return false;
                    }
                }
                return true;
            }
            return false;
        }
    }

    enum CollectionKind {
        LIST, DICT
    }

    record ClassRef(String className, Optional<String> moduleName) implements TypeDescriptor {
        public ClassRef {
            className = Objects.requireNonNull(className, "className");
            moduleName = Objects.requireNonNull(moduleName, "moduleName");
        }

        public ClassRef(String className) {
            this(className, Optional.empty());
        }

        @Override
        public String displayName() {
            return moduleName.map(m -> m + "." + className).orElse(className);
        }

        @Override
        public boolean isUnknown() {
            return false;
        }
    }

    record Function(List<TypeDescriptor> parameterTypes, TypeDescriptor returnType) implements TypeDescriptor {
        public Function {
            parameterTypes = List.copyOf(Objects.requireNonNull(parameterTypes, "parameterTypes"));
            returnType = Objects.requireNonNull(returnType, "returnType");
        }

        @Override
        public String displayName() {
            StringBuilder sb = new StringBuilder("(");
            for (int i = 0; i < parameterTypes.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(parameterTypes.get(i).displayName());
            }
            sb.append(") -> ").append(returnType.displayName());
            return sb.toString();
        }

        @Override
        public boolean isUnknown() {
            return false;
        }
    }

    record Unknown(String reason) implements TypeDescriptor {
        public Unknown {
            reason = Objects.requireNonNull(reason, "reason");
        }

        public Unknown() {
            this("unknown");
        }

        @Override
        public String displayName() {
            return "Unknown";
        }

        @Override
        public boolean isUnknown() {
            return true;
        }

        @Override
        public boolean isAssignableFrom(TypeDescriptor other) {
            return true;
        }
    }

    static TypeDescriptor primitive(PrimitiveKind kind) {
        return new Primitive(kind);
    }

    static TypeDescriptor intType() {
        return new Primitive(PrimitiveKind.INT);
    }

    static TypeDescriptor floatType() {
        return new Primitive(PrimitiveKind.FLOAT);
    }

    static TypeDescriptor boolType() {
        return new Primitive(PrimitiveKind.BOOL);
    }

    static TypeDescriptor strType() {
        return new Primitive(PrimitiveKind.STR);
    }

    static TypeDescriptor noneType() {
        return new Primitive(PrimitiveKind.NONE);
    }

    static TypeDescriptor listOf(TypeDescriptor element) {
        return new Collection(CollectionKind.LIST, List.of(element));
    }

    static TypeDescriptor dictOf(TypeDescriptor key, TypeDescriptor value) {
        return new Collection(CollectionKind.DICT, List.of(key, value));
    }

    static TypeDescriptor union(TypeDescriptor... types) {
        return Union.of(types);
    }

    static TypeDescriptor nullable(TypeDescriptor type) {
        return Union.of(type, noneType());
    }

    static TypeDescriptor unknown() {
        return new Unknown();
    }
}
