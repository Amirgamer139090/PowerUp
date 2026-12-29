package dev.powerup.runtime;

import java.util.Objects;

public record ObjectIdentity(ValueKind kind, long id, String text) {
    public ObjectIdentity {
        kind = Objects.requireNonNull(kind, "kind");
        if (kind == ValueKind.STRING) {
            Objects.requireNonNull(text, "text");
        } else if (text != null) {
            throw new IllegalArgumentException("text is only valid for string identities");
        }
    }

    static ObjectIdentity none() {
        return new ObjectIdentity(ValueKind.NONE, 0, null);
    }

    static ObjectIdentity bool(boolean value) {
        return new ObjectIdentity(ValueKind.BOOL, value ? 1 : 0, null);
    }

    static ObjectIdentity integer(long value) {
        return new ObjectIdentity(ValueKind.INT, value, null);
    }

    static ObjectIdentity floating(double value) {
        return new ObjectIdentity(ValueKind.FLOAT, Double.doubleToRawLongBits(value), null);
    }

    static ObjectIdentity string(String value) {
        return new ObjectIdentity(ValueKind.STRING, 0, value);
    }

    static ObjectIdentity reference(ValueKind kind, long id) {
        if (kind == ValueKind.NONE || kind == ValueKind.BOOL || kind == ValueKind.INT
                || kind == ValueKind.FLOAT || kind == ValueKind.STRING) {
            throw new IllegalArgumentException("Primitive values use canonical identities");
        }
        return new ObjectIdentity(kind, id, null);
    }
}
