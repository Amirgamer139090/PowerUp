package dev.powerup.runtime;

public final class IdentityAllocator {
    private static final IdentityAllocator GLOBAL = new IdentityAllocator(1);

    private long nextId;

    public IdentityAllocator(long firstId) {
        if (firstId <= 0) {
            throw new IllegalArgumentException("firstId must be positive");
        }
        this.nextId = firstId;
    }

    public static IdentityAllocator global() {
        return GLOBAL;
    }

    public synchronized ObjectIdentity next(ValueKind kind) {
        if (nextId <= 0) {
            throw new OverflowError("Object identity space exhausted");
        }
        long id = nextId;
        nextId = nextId == Long.MAX_VALUE ? 0 : nextId + 1;
        return ObjectIdentity.reference(kind, id);
    }
}
