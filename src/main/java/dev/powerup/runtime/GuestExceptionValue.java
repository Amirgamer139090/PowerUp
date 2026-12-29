package dev.powerup.runtime;

import java.util.Objects;
import java.util.Optional;

public final class GuestExceptionValue implements ReferenceValue {
    public static final long HEADER_BYTES = 64;

    private final GuestExceptionType type;
    private final StringValue message;
    private GuestExceptionValue context;
    private final ObjectIdentity identity;

    GuestExceptionValue(GuestExceptionType type, StringValue message, GuestExceptionValue context,
                        ObjectIdentity identity) {
        this.type = Objects.requireNonNull(type, "type");
        this.message = Objects.requireNonNull(message, "message");
        this.context = context;
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    public GuestExceptionType type() {
        return type;
    }

    public String message() {
        return message.value();
    }

    StringValue messageValue() {
        return message;
    }

    public Optional<GuestExceptionValue> context() {
        return Optional.ofNullable(context);
    }

    void attachContext(GuestExceptionValue context) {
        if (this.context == null && context != null && context != this) {
            this.context = context;
        }
    }

    @Override
    public ValueKind kind() {
        return ValueKind.REFERENCE;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return HEADER_BYTES + message.resourceBytes();
    }

    @Override
    public String toString() {
        return type.languageName() + (message.isEmpty() ? "" : ": " + message.value());
    }
}
