package dev.powerup.runtime.vm;

import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

final class VmGenerator implements IteratorValue {
    static final long BYTES = 64;

    enum State {
        CREATED,
        RUNNING,
        SUSPENDED,
        COMPLETED,
        FAILED,
        CLOSED
    }

    private final VmExecutionContext context;
    private final ObjectIdentity identity;
    private final int retainedReferences;
    private final ArrayDeque<VmFrame> frames = new ArrayDeque<>();
    private VmClosure closure;
    private List<Value> boundArguments;
    private State state = State.CREATED;
    private VmExceptionOrigin suspendedOrigin;
    private long resourceBytes;
    private boolean referencesReleased;

    VmGenerator(VmExecutionContext context, VmClosure closure, List<Value> boundArguments,
                ObjectIdentity identity) {
        this.context = Objects.requireNonNull(context, "context");
        this.closure = Objects.requireNonNull(closure, "closure");
        this.boundArguments = List.copyOf(Objects.requireNonNull(boundArguments, "boundArguments"));
        this.identity = Objects.requireNonNull(identity, "identity");
        this.retainedReferences = 1 + this.boundArguments.size();
        this.resourceBytes = BYTES + (long) retainedReferences * ResourceAccounting.REFERENCE_BYTES;
    }

    @Override
    public Value next() {
        return context.nextFromGenerator(this);
    }

    @Override
    public boolean hasNext() {
        return state == State.CREATED || state == State.RUNNING || state == State.SUSPENDED;
    }

    Value close() {
        return context.closeFromGenerator(this);
    }

    @Override
    public ValueKind kind() {
        return ValueKind.ITERATOR;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    VmExecutionContext context() {
        return context;
    }

    State state() {
        return state;
    }

    void state(State state) {
        this.state = Objects.requireNonNull(state, "state");
    }

    VmClosure closure() {
        return closure;
    }

    List<Value> boundArguments() {
        return boundArguments;
    }

    ArrayDeque<VmFrame> frames() {
        return frames;
    }

    VmExceptionOrigin suspendedOrigin() {
        return suspendedOrigin;
    }

    void suspendedOrigin(VmExceptionOrigin suspendedOrigin) {
        this.suspendedOrigin = suspendedOrigin;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(closure);
        for (Value argument : boundArguments) {
            sink.accept(argument);
        }
        for (VmFrame frame : frames) {
            sink.accept(frame);
        }
    }

    void cleanupForSweep() {
        context.generatorCollectedForSweep(this);
    }

    void releaseInvocationReferences() {
        if (referencesReleased) {
            return;
        }
        long bytes = (long) retainedReferences * ResourceAccounting.REFERENCE_BYTES;
        context.accounting().objectReleased(bytes);
        resourceBytes -= bytes;
        closure = null;
        boundArguments = List.of();
        referencesReleased = true;
    }
}
