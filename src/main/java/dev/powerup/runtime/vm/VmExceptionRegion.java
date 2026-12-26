package dev.powerup.runtime.vm;

import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;

final class VmExceptionRegion {
    static final long BYTES = 64;

    enum State {
        PROTECTED,
        FINALLY_RUNNING
    }

    enum Pending {
        NONE,
        NORMAL,
        EXCEPTION,
        RETURN,
        JUMP
    }

    private final int recordIndex;
    private final PbcModule.ExceptionRecord record;
    private final int entryStackHeight;
    private State state = State.PROTECTED;
    private Pending pending = Pending.NONE;
    private GuestExceptionValue pendingException;
    private VmExceptionOrigin pendingOrigin;
    private Value pendingReturn;
    private int pendingTarget = -1;
    private boolean released;

    VmExceptionRegion(int recordIndex, PbcModule.ExceptionRecord record, int entryStackHeight) {
        this.recordIndex = recordIndex;
        this.record = record;
        this.entryStackHeight = entryStackHeight;
    }

    int recordIndex() {
        return recordIndex;
    }

    PbcModule.ExceptionRecord record() {
        return record;
    }

    int entryStackHeight() {
        return entryStackHeight;
    }

    State state() {
        return state;
    }

    void state(State state) {
        this.state = state;
    }

    Pending pending() {
        return pending;
    }

    void pending(Pending pending) {
        this.pending = pending;
    }

    GuestExceptionValue pendingException() {
        return pendingException;
    }

    void pendingException(GuestExceptionValue pendingException) {
        this.pendingException = pendingException;
    }

    VmExceptionOrigin pendingOrigin() {
        return pendingOrigin;
    }

    void pendingOrigin(VmExceptionOrigin pendingOrigin) {
        this.pendingOrigin = pendingOrigin;
    }

    Value pendingReturn() {
        return pendingReturn;
    }

    void pendingReturn(Value pendingReturn) {
        this.pendingReturn = pendingReturn;
    }

    int pendingTarget() {
        return pendingTarget;
    }

    void pendingTarget(int pendingTarget) {
        this.pendingTarget = pendingTarget;
    }

    boolean released() {
        return released;
    }

    void markReleased() {
        released = true;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(pendingException);
        sink.accept(pendingReturn);
    }
}
