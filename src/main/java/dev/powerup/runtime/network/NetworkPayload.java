package dev.powerup.runtime.network;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record NetworkPayload(Type type, String text, long integer, boolean flag) {
    public static final int MAX_PAYLOAD_BYTES = 1_024;

    public enum Type {
        TEXT("text"), INT("int"), BOOL("bool");

        private final String id;

        Type(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }
    }

    public NetworkPayload {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(text, "text");
        if (type == Type.TEXT) {
            utf8(text);
            if (integer != 0 || flag) {
                throw new IllegalArgumentException("Text payload contains numeric fields");
            }
        } else {
            if (!text.isEmpty()) {
                throw new IllegalArgumentException("Non-text payload contains text");
            }
            if (type == Type.INT && flag || type == Type.BOOL && integer != 0) {
                throw new IllegalArgumentException("Payload fields do not match their type");
            }
        }
    }

    public static NetworkPayload text(String value) {
        return new NetworkPayload(Type.TEXT, value, 0, false);
    }

    public static NetworkPayload integer(long value) {
        return new NetworkPayload(Type.INT, "", value, false);
    }

    public static NetworkPayload bool(boolean value) {
        return new NetworkPayload(Type.BOOL, "", 0, value);
    }

    public static NetworkPayload fromGuest(Value value) {
        if (value instanceof StringValue string) {
            return text(string.value());
        }
        if (value instanceof IntValue integer) {
            return integer(integer.value());
        }
        if (value instanceof BooleanValue bool) {
            return bool(bool.value());
        }
        throw new IllegalArgumentException("Network payload must be text, an integer, or a boolean");
    }

    public Value toGuest(ValueRuntime values) {
        return switch (type) {
            case TEXT -> values.string(text);
            case INT -> values.integer(integer);
            case BOOL -> values.bool(flag);
        };
    }

    public int sizeBytes() {
        return switch (type) {
            case TEXT -> utf8(text).length;
            case INT -> Long.BYTES;
            case BOOL -> 1;
        };
    }

    public String typeId() {
        return type.id();
    }

    public boolean booleanValue() {
        return flag;
    }

    private static byte[] utf8(String value) {
        if (value.length() > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Network payload exceeds its protocol limit");
        }
        try {
            ByteBuffer buffer = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(value));
            byte[] encoded = new byte[buffer.remaining()];
            buffer.get(encoded);
            if (encoded.length > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("Network payload exceeds its protocol limit");
            }
            return encoded;
        } catch (CharacterCodingException error) {
            throw new IllegalArgumentException("Network text is not valid UTF-8", error);
        }
    }
}
