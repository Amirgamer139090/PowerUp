package dev.powerup.runtime.vm;

import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.Objects;

public final class VmDebugSnapshotValue implements Value {
    private final ValueKind kind;
    private final ObjectIdentity identity;
    private final long resourceBytes;
    private final String summary;

    VmDebugSnapshotValue(Value value, String summary) {
        this.kind = Objects.requireNonNull(value.kind(), "kind");
        this.identity = Objects.requireNonNull(value.identity(), "identity");
        this.resourceBytes = value.resourceBytes();
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    public String summary() {
        return summary;
    }

    @Override
    public ValueKind kind() {
        return kind;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    @Override
    public String toString() {
        return summary;
    }
}
