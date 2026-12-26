package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class VmExecutionSession {
    private final VmExecutionContext context;
    private VmExecutionResult terminalResult;
    private VmDebugger debugger;

    VmExecutionSession(VmExecutionContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    VmExecutionContext context() {
        return context;
    }

    void debugger(VmDebugger debugger) {
        this.debugger = debugger;
    }

    public VmExecutionSlice runSlice(int maxInstructions) {
        VmExecutionSlice slice = context.runSlice(maxInstructions);
        if (slice.isTerminal()) {
            terminalResult = slice.result().orElse(null);
        }
        return slice;
    }

    public Optional<VmExecutionResult> result() {
        return Optional.ofNullable(terminalResult);
    }

    public void requestCancellation() {
        context.requestCancellation();
    }

    public boolean cancellationRequested() {
        return context.cancellationRequested();
    }

    public int guestTaskCount() {
        return context.guestTaskCount();
    }

    public void cancelTask(Value task) {
        context.cancelTask(task);
    }

    public void cancelGuestTasks() {
        context.cancelGuestTasks();
    }

    public boolean isTerminated() {
        return context.isTerminated();
    }

    public Map<String, Value> globalsSnapshot() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(context.snapshotGlobals()));
    }

    public VmCheckpointResult checkpoint(VmCheckpointProfile profile) {
        return VmCheckpointCodec.encode(this, profile);
    }

    public long memoryUsageBytes() {
        return context.accounting().usedBytes();
    }

    public void collectGarbage() {
        context.collectGarbage();
    }

    public void release() {
        context.release();
        VmDebugger attached = debugger;
        if (attached != null) {
            attached.detach();
            debugger = null;
        }
    }
}
