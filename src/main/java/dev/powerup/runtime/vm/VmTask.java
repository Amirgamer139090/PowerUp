package dev.powerup.runtime.vm;

import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

final class VmTask implements ReferenceValue {
    static final long BYTES = 80;

    enum State {
        CREATED,
        RUNNABLE,
        RUNNING,
        SUSPENDED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    private final VmExecutionContext context;
    private final ObjectIdentity identity;
    private final boolean root;
    private final ArrayDeque<VmFrame> frames = new ArrayDeque<>();
    private final ArrayDeque<VmTask> waiters = new ArrayDeque<>();
    private VmClosure closure;
    private List<Value> boundArguments;
    private final int retainedReferences;
    private State state;
    private Value result;
    private GuestExceptionValue failure;
    private VmTask dependency;
    private Value awaitResult;
    private GuestExceptionValue awaitFailure;
    private VmExceptionOrigin awaitOrigin;
    private int awaitInstructionIndex = -1;
    private GuestExceptionValue cancellationPending;
    private boolean cancellationRequested;
    private boolean started;
    private long instructions;
    private long instructionsSinceSwitch;
    private long resourceBytes;
    private boolean referencesReleased;

    private VmTask(VmExecutionContext context, VmClosure closure, List<Value> boundArguments,
                   ObjectIdentity identity, boolean root) {
        this.context = Objects.requireNonNull(context, "context");
        this.closure = closure;
        this.boundArguments = List.copyOf(Objects.requireNonNull(boundArguments, "boundArguments"));
        this.identity = Objects.requireNonNull(identity, "identity");
        this.root = root;
        this.retainedReferences = root ? 0 : 1 + this.boundArguments.size();
        this.resourceBytes = root ? 0 : BYTES + (long) this.retainedReferences * ResourceAccounting.REFERENCE_BYTES;
        this.state = root ? State.RUNNING : State.CREATED;
    }

    static VmTask root(VmExecutionContext context, ObjectIdentity identity) {
        return new VmTask(context, null, List.of(), identity, true);
    }

    static VmTask guest(VmExecutionContext context, VmClosure closure, List<Value> boundArguments,
                        ObjectIdentity identity) {
        return new VmTask(context, Objects.requireNonNull(closure, "closure"), boundArguments, identity, false);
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
        return resourceBytes;
    }

    VmExecutionContext context() {
        return context;
    }

    boolean root() {
        return root;
    }

    State state() {
        return state;
    }

    void state(State state) {
        Objects.requireNonNull(state, "state");
        if (this.state != state && !canTransition(this.state, state)) {
            throw new IllegalStateException("Invalid task state transition: " + this.state + " -> " + state);
        }
        this.state = state;
    }

    private static boolean canTransition(State from, State to) {
        return switch (from) {
            case CREATED -> to == State.RUNNABLE || to == State.FAILED || to == State.CANCELLED;
            case RUNNABLE -> to == State.RUNNING || to == State.FAILED || to == State.CANCELLED;
            case RUNNING -> to == State.RUNNABLE || to == State.SUSPENDED || to == State.COMPLETED
                    || to == State.FAILED || to == State.CANCELLED;
            case SUSPENDED -> to == State.RUNNABLE || to == State.FAILED || to == State.CANCELLED;
            case COMPLETED, FAILED, CANCELLED -> false;
        };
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

    ArrayDeque<VmTask> waiters() {
        return waiters;
    }

    Value result() {
        return result;
    }

    void result(Value result) {
        this.result = result;
    }

    GuestExceptionValue failure() {
        return failure;
    }

    void failure(GuestExceptionValue failure) {
        this.failure = failure;
    }

    VmTask dependency() {
        return dependency;
    }

    void dependency(VmTask dependency) {
        this.dependency = dependency;
    }

    Value awaitResult() {
        return awaitResult;
    }

    void awaitResult(Value awaitResult) {
        this.awaitResult = awaitResult;
    }

    GuestExceptionValue awaitFailure() {
        return awaitFailure;
    }

    void awaitFailure(GuestExceptionValue awaitFailure) {
        this.awaitFailure = awaitFailure;
    }

    VmExceptionOrigin awaitOrigin() {
        return awaitOrigin;
    }

    void awaitOrigin(VmExceptionOrigin awaitOrigin) {
        this.awaitOrigin = awaitOrigin;
    }

    int awaitInstructionIndex() {
        return awaitInstructionIndex;
    }

    void awaitInstructionIndex(int awaitInstructionIndex) {
        this.awaitInstructionIndex = awaitInstructionIndex;
    }

    GuestExceptionValue cancellationPending() {
        return cancellationPending;
    }

    void cancellationPending(GuestExceptionValue cancellationPending) {
        this.cancellationPending = cancellationPending;
    }

    boolean cancellationRequested() {
        return cancellationRequested;
    }

    void cancellationRequested(boolean cancellationRequested) {
        this.cancellationRequested = cancellationRequested;
    }

    boolean started() {
        return started;
    }

    void started(boolean started) {
        this.started = started;
    }

    long instructions() {
        return instructions;
    }

    void instructions(long instructions) {
        this.instructions = instructions;
    }

    long instructionsSinceSwitch() {
        return instructionsSinceSwitch;
    }

    void instructionsSinceSwitch(long instructionsSinceSwitch) {
        this.instructionsSinceSwitch = instructionsSinceSwitch;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(closure);
        for (Value argument : boundArguments) {
            sink.accept(argument);
        }
        for (VmFrame frame : frames) {
            sink.accept(frame);
        }
        sink.accept(result);
        sink.accept(failure);
        sink.accept(dependency);
        sink.accept(awaitResult);
        sink.accept(awaitFailure);
        sink.accept(cancellationPending);
    }

    void cleanupForSweep() {
        context.taskCollectedForSweep(this);
    }

    void releaseInvocationReferences() {
        if (referencesReleased || root) {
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
