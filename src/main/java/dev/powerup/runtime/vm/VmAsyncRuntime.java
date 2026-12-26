package dev.powerup.runtime.vm;

import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

final class VmAsyncRuntime {
    static final int MAX_TASKS = 64;
    static final int MAX_SUSPENDED_TASKS = 64;
    static final int MAX_RUNNABLE_TASKS = MAX_TASKS + 1;
    static final int MAX_WAITERS = 64;
    static final long INSTRUCTIONS_PER_QUANTUM = 32;

    private final VmExecutionContext context;
    private final Set<VmTask> tasks = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ArrayDeque<VmTask> runnable = new ArrayDeque<>();
    private VmTask root;
    private VmTask current;

    VmAsyncRuntime(VmExecutionContext context) {
        this.context = context;
    }

    void initializeRoot(ArrayDeque<VmFrame> initialFrames) {
        if (root != null) {
            return;
        }
        root = VmTask.root(context, context.newIdentity(ValueKind.REFERENCE));
        root.frames().addAll(initialFrames);
        current = root;
    }

    void restoreRoot(ArrayDeque<VmFrame> restoredFrames) {
        if (root == null) {
            initializeRoot(restoredFrames);
        }
    }

    VmTask current() {
        return current;
    }

    List<VmTask> tasks() {
        return List.copyOf(tasks);
    }

    VmTask create(VmClosure closure, List<Value> boundArguments) {
        if (tasks.size() >= context.profile().maxTasks()) {
            throw taskLimit("Active task limit is exhausted");
        }
        long bytes = VmTask.BYTES + (long) (1 + boundArguments.size()) * ResourceAccounting.REFERENCE_BYTES;
        context.accounting().checkAllocation(bytes);
        ObjectIdentity identity = context.newIdentity(ValueKind.REFERENCE);
        context.accounting().objectAllocated(bytes);
        VmTask task = null;
        try {
            task = VmTask.guest(context, closure, boundArguments, identity);
            context.heap().registerAllocated(task, bytes, true, task::collectReferences, task::cleanupForSweep);
            tasks.add(task);
            return task;
        } catch (RuntimeException | Error error) {
            if (task != null) {
                context.heap().unregister(task);
            }
            context.accounting().objectReleased(bytes);
            throw error;
        }
    }

    Value spawn(Value value) {
        VmTask task = requireTask(value, "spawn");
        if (task.state() == VmTask.State.CREATED) {
            if (task.cancellationRequested()) {
                cancelCreated(task);
            } else {
                ensureRunnableCapacity();
                task.state(VmTask.State.RUNNABLE);
                enqueue(task);
            }
        } else if (task.state() == VmTask.State.SUSPENDED) {
            throw context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "A suspended task cannot be spawned again");
        }
        return task;
    }

    Value cancel(Value value) {
        VmTask task = requireTask(value, "cancel");
        if (task.state() == VmTask.State.COMPLETED || task.state() == VmTask.State.FAILED
                || task.state() == VmTask.State.CANCELLED) {
            return context.runtime().none();
        }
        task.cancellationRequested(true);
        GuestExceptionValue cancellation = context.runtime().controlException(GuestExceptionType.CANCELLED_ERROR,
                "Task cancelled");
        if (task.state() == VmTask.State.CREATED) {
            cancelCreated(task);
            return context.runtime().none();
        }
        if (task == current) {
            task.cancellationPending(cancellation);
            return context.runtime().none();
        }
        if (task.state() == VmTask.State.SUSPENDED) {
            VmTask dependency = task.dependency();
            if (dependency != null) {
                dependency.waiters().remove(task);
            }
            task.dependency(null);
            task.awaitFailure(cancellation);
            task.state(VmTask.State.RUNNABLE);
            enqueue(task);
        } else if (task.state() == VmTask.State.RUNNABLE && !task.started()) {
            cancelCreated(task);
        } else {
            task.cancellationPending(cancellation);
        }
        return context.runtime().none();
    }

    void await(VmFrame frame) {
        Value value = frame.stack().pop();
        VmTask task = requireTask(value, "await");
        VmTask waiter = current;
        if (waiter == null) {
            throw context.failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Await has no active task");
        }
        if (task.state() == VmTask.State.COMPLETED) {
            frame.stack().push(task.result());
            return;
        }
        if (task.state() == VmTask.State.FAILED || task.state() == VmTask.State.CANCELLED) {
            throw new VmExecutionContext.AwaitFailure(task.failure(), context.origin(frame));
        }
        if (wouldCycle(waiter, task)) {
            throw new VmExecutionContext.AwaitFailure(
                    context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                            "Task dependency cycle detected"), context.origin(frame));
        }
        if (task.waiters().size() >= context.profile().maxTaskWaiters()) {
            throw new VmExecutionContext.AwaitFailure(
                    context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                            "Task waiter limit is exhausted"), context.origin(frame));
        }
        if (!waiter.root() && suspendedCount() >= context.profile().maxSuspendedTasks()) {
            throw new VmExecutionContext.AwaitFailure(
                    context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                            "Suspended task limit is exhausted"), context.origin(frame));
        }
        if (task.state() == VmTask.State.CREATED) {
            ensureRunnableCapacity();
            task.state(VmTask.State.RUNNABLE);
            enqueue(task);
        }
        waiter.awaitOrigin(context.origin(frame));
        waiter.awaitInstructionIndex(Math.max(0, context.currentNextIndex() - 1));
        waiter.awaitResult(null);
        waiter.awaitFailure(null);
        waiter.dependency(task);
        task.waiters().add(waiter);
        waiter.state(VmTask.State.SUSPENDED);
        detachCurrent();
        dispatchNext();
    }

    void awaitRequested(VmTask task) {
        VmTask waiter = current;
        if (waiter == null || !waiter.root()) {
            throw context.failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                    "Requested async function requires a root waiter");
        }
        if (task.state() == VmTask.State.COMPLETED) {
            context.completeRequestedAsync(task.result());
            return;
        }
        if (task.state() == VmTask.State.FAILED || task.state() == VmTask.State.CANCELLED) {
            context.failRequestedAsync(task.failure(), null);
            return;
        }
        if (task.waiters().size() >= context.profile().maxTaskWaiters()) {
            context.failRequestedAsync(context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                    "Task waiter limit is exhausted"), null);
            return;
        }
        if (task.state() == VmTask.State.CREATED) {
            ensureRunnableCapacity();
            task.state(VmTask.State.RUNNABLE);
            enqueue(task);
        }
        waiter.awaitOrigin(null);
        waiter.awaitInstructionIndex(-1);
        waiter.awaitResult(null);
        waiter.awaitFailure(null);
        waiter.dependency(task);
        task.waiters().add(waiter);
        waiter.state(VmTask.State.SUSPENDED);
        detachCurrent();
        dispatchNext();
    }

    boolean isCurrentTaskFrame(VmFrame frame) {
        return current != null && !current.root() && context.callStack().contains(frame);
    }

    boolean currentIsGuestTask() {
        return current != null && !current.root();
    }

    void completeReturn(VmFrame frame, Value result) {
        if (!isCurrentTaskFrame(frame)) {
            throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Async return frame is not active");
        }
        VmTask task = current;
        context.callStack().pop();
        context.deactivateFrame(frame);
        frame.close();
        task.frames().remove(frame);
        if (!context.callStack().isEmpty()) {
            if (!frame.discardResult()) {
                context.callStack().peek().stack().push(result);
            }
            context.reconcileNormal(context.callStack().peek(), null, -1);
            return;
        }
        finish(task, VmTask.State.COMPLETED, result, null);
        dispatchNext();
    }

    void failCurrentTask(GuestExceptionValue exception, VmExceptionOrigin origin) {
        if (current == null || current.root()) {
            throw new IllegalStateException("Root task failures must be handled by the VM");
        }
        VmTask task = current;
        VmTask.State state = exception.type() == GuestExceptionType.CANCELLED_ERROR
                ? VmTask.State.CANCELLED : VmTask.State.FAILED;
        finish(task, state, null, exception);
        dispatchNext();
    }

    boolean injectResume() {
        if (current == null || context.callStack().isEmpty()) {
            return false;
        }
        if (current == root && context.requestedAsyncAwait()) {
            if (current.awaitFailure() != null) {
                GuestExceptionValue exception = current.awaitFailure();
                current.awaitFailure(null);
                current.awaitResult(null);
                current.awaitOrigin(null);
                context.failRequestedAsync(exception, null);
            }
            if (current.awaitResult() != null) {
                Value result = current.awaitResult();
                current.awaitResult(null);
                current.awaitOrigin(null);
                context.completeRequestedAsync(result);
                return true;
            }
        }
        if (current.awaitFailure() != null) {
            GuestExceptionValue exception = current.awaitFailure();
            VmExceptionOrigin origin = current.awaitOrigin();
            int instructionIndex = current.awaitInstructionIndex();
            current.awaitFailure(null);
            current.awaitResult(null);
            current.awaitOrigin(null);
            current.awaitInstructionIndex(-1);
            VmFrame frame = context.callStack().peek();
            if (instructionIndex >= 0 && instructionIndex <= frame.function().instructionCount()) {
                frame.ip(instructionIndex);
            }
            context.dispatchException(exception, origin != null ? origin : context.origin(frame));
            return true;
        }
        if (current.awaitResult() != null) {
            Value result = current.awaitResult();
            current.awaitResult(null);
            current.awaitOrigin(null);
            current.awaitInstructionIndex(-1);
            VmFrame frame = context.callStack().peek();
            frame.stack().push(result);
            context.reconcileNormal(frame, null, -1);
            return true;
        }
        return false;
    }

    boolean injectCancellation() {
        if (current == null || current.cancellationPending() == null || context.callStack().isEmpty()) {
            return false;
        }
        GuestExceptionValue exception = current.cancellationPending();
        current.cancellationPending(null);
        VmFrame frame = context.callStack().peek();
        context.dispatchException(exception, context.origin(frame));
        return true;
    }

    boolean needsDispatch() {
        return current == null || current.state() != VmTask.State.RUNNING || context.callStack().isEmpty();
    }

    boolean dispatchNext() {
        if (current != null && current.state() == VmTask.State.RUNNING && !context.callStack().isEmpty()) {
            return true;
        }
        while (true) {
            VmTask next = runnable.pollFirst();
            if (next != null) {
                if (next.state() == VmTask.State.RUNNABLE) {
                    attach(next);
                    return true;
                }
                continue;
            }
            if (root != null && root.state() == VmTask.State.RUNNABLE) {
                attach(root);
                return true;
            }
            if (failDeadlockedTasks()) {
                continue;
            }
            return false;
        }
    }

    void yieldCurrent() {
        if (current == null || current.root() || current.state() != VmTask.State.RUNNING
                || context.callStack().isEmpty()) {
            return;
        }
        VmTask departing = current;
        detachCurrent();
        departing.state(VmTask.State.RUNNABLE);
        departing.instructionsSinceSwitch(0);
        enqueue(departing);
        dispatchNext();
    }

    void completeRoot() {
        if (root == null || current != root) {
            return;
        }
        detachCurrent();
        root.state(VmTask.State.COMPLETED);
        dispatchNext();
    }

    boolean hasOutstandingWork() {
        for (VmTask task : tasks) {
            if (task.state() == VmTask.State.RUNNABLE || task.state() == VmTask.State.RUNNING
                    || task.state() == VmTask.State.SUSPENDED) {
                return true;
            }
        }
        return !runnable.isEmpty() || root != null
                && (root.state() == VmTask.State.RUNNABLE || root.state() == VmTask.State.SUSPENDED);
    }

    boolean isIdle() {
        return !hasOutstandingWork();
    }

    void cancelAll() {
        for (VmTask task : new ArrayList<>(tasks)) {
            cancel(task);
        }
    }

    void cancelAllExceptCurrent() {
        for (VmTask task : new ArrayList<>(tasks)) {
            if (task != current) {
                cancel(task);
            }
        }
    }

    int taskCount() {
        int count = 0;
        for (VmTask task : tasks) {
            if (task.state() != VmTask.State.CREATED) {
                count++;
            }
        }
        return count;
    }

    void collectRoots(ManagedHeap.ReferenceSink sink) {
        if (root != null) {
            sink.accept(root);
            for (VmFrame frame : root.frames()) {
                sink.accept(frame);
            }
            sink.accept(root.result());
            sink.accept(root.failure());
            sink.accept(root.dependency());
            sink.accept(root.awaitResult());
            sink.accept(root.awaitFailure());
            sink.accept(root.cancellationPending());
        }
        for (VmTask task : tasks) {
            if (task.state() != VmTask.State.CREATED) {
                sink.accept(task);
            }
        }
    }

    void abortForFailure() {
        boolean rootActive = current != null && current.root();
        Set<VmFrame> frames = Collections.newSetFromMap(new IdentityHashMap<>());
        if (current != null && !current.root()) {
            frames.addAll(context.callStack());
        }
        for (VmTask task : tasks) {
            frames.addAll(task.frames());
        }
        for (VmFrame frame : frames) {
            context.deactivateFrame(frame);
            frame.close();
        }
        if (!rootActive) {
            context.callStack().clear();
        }
        for (VmTask task : tasks) {
            task.frames().clear();
            task.state(VmTask.State.CANCELLED);
            task.releaseInvocationReferences();
        }
        tasks.clear();
        runnable.clear();
        current = rootActive ? root : null;
    }

    void releaseAll() {
        abortForFailure();
        if (root != null) {
            for (VmFrame frame : new ArrayList<>(root.frames())) {
                context.deactivateFrame(frame);
                frame.close();
            }
            root.frames().clear();
        }
        root = null;
    }

    void taskCollectedForSweep(VmTask task) {
        if (task.root() || task == current) {
            throw new IllegalStateException("Active task cannot be collected");
        }
        tasks.remove(task);
        runnable.remove(task);
        for (VmTask candidate : tasks) {
            candidate.waiters().remove(task);
            if (candidate.dependency() == task) {
                candidate.dependency(null);
            }
        }
        for (VmFrame frame : new ArrayList<>(task.frames())) {
            context.deactivateFrame(frame);
            frame.cleanupForSweep();
        }
        task.frames().clear();
        task.releaseInvocationReferences();
    }

    private VmTask requireTask(Value value, String operation) {
        if (!(value instanceof VmTask task) || task.root() || task.context() != context) {
            throw context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    operation + " expects a task from the current execution context");
        }
        return task;
    }

    private boolean wouldCycle(VmTask waiter, VmTask dependency) {
        Set<VmTask> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        VmTask cursor = dependency;
        while (cursor != null && seen.add(cursor)) {
            if (cursor == waiter) {
                return true;
            }
            cursor = cursor.dependency();
        }
        return false;
    }

    private int suspendedCount() {
        int count = 0;
        for (VmTask task : tasks) {
            if (task.state() == VmTask.State.SUSPENDED) {
                count++;
            }
        }
        return count;
    }

    private void attach(VmTask task) {
        if (!task.root() && !task.started()) {
            start(task);
        }
        if (task.state() != VmTask.State.RUNNABLE && task.state() != VmTask.State.CREATED) {
            throw new IllegalStateException("Only runnable tasks can be attached");
        }
        current = task;
        context.callStack().clear();
        context.callStack().addAll(task.frames());
        for (VmFrame frame : context.callStack()) {
            if (!frame.callCounted()) {
                context.activeCallStarted(frame);
            }
        }
        task.state(VmTask.State.RUNNING);
        task.instructionsSinceSwitch(0);
    }

    private void start(VmTask task) {
        VmClosure closure = task.closure();
        if (closure == null) {
            throw context.failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Task has no function closure");
        }
        VmFunction function = closure.moduleView().function(closure.functionId());
        VmFrame frame = context.createFrame(function, closure.moduleView(), closure.environment());
        try {
            List<Value> bound = task.boundArguments();
            for (int index = 0; index < bound.size(); index++) {
                frame.bindParameter(index, bound.get(index), bound.size());
            }
            frame.classContext(closure.classContext(), closure.directMethod());
        } catch (RuntimeException | Error error) {
            frame.close();
            throw error;
        }
        task.frames().add(frame);
        task.started(true);
        context.activeCallStarted(frame);
        task.state(VmTask.State.RUNNABLE);
    }

    private void detachCurrent() {
        if (current == null) {
            return;
        }
        VmTask departing = current;
        departing.frames().clear();
        departing.frames().addAll(context.callStack());
        for (VmFrame frame : context.callStack()) {
            context.deactivateFrame(frame);
        }
        context.callStack().clear();
        current = null;
    }

    private void ensureRunnableCapacity() {
        if (runnable.size() >= context.profile().maxRunnableTasks()) {
            throw taskLimit("Runnable task queue limit is exhausted");
        }
    }

    private void enqueue(VmTask task) {
        ensureRunnableCapacity();
        runnable.addLast(task);
    }

    private void finish(VmTask task, VmTask.State state, Value result, GuestExceptionValue failure) {
        boolean wasSuspended = task.state() == VmTask.State.SUSPENDED;
        if (task == current) {
            Set<VmFrame> frames = Collections.newSetFromMap(new IdentityHashMap<>());
            frames.addAll(context.callStack());
            for (VmFrame frame : frames) {
                context.deactivateFrame(frame);
                frame.close();
            }
            context.callStack().clear();
            current = null;
        } else {
            for (VmFrame frame : new ArrayList<>(task.frames())) {
                context.deactivateFrame(frame);
                frame.close();
            }
        }
        task.frames().clear();
        task.state(state);
        task.result(result);
        task.failure(failure);
        tasks.remove(task);
        runnable.remove(task);
        task.releaseInvocationReferences();
        List<VmTask> waiting = new ArrayList<>(task.waiters());
        task.waiters().clear();
        for (VmTask waiter : waiting) {
            if (waiter.state() != VmTask.State.SUSPENDED) {
                continue;
            }
            waiter.dependency(null);
            waiter.awaitResult(state == VmTask.State.COMPLETED ? result : null);
            waiter.awaitFailure(state == VmTask.State.COMPLETED ? null : failure);
            waiter.state(VmTask.State.RUNNABLE);
            enqueue(waiter);
        }
        task.dependency(null);
        task.awaitResult(null);
        task.awaitFailure(null);
        task.cancellationPending(null);
        if (wasSuspended) {
            task.awaitOrigin(null);
            task.awaitInstructionIndex(-1);
        }
    }

    private boolean failDeadlockedTasks() {
        List<VmTask> stuck = new ArrayList<>();
        for (VmTask task : tasks) {
            if (task.state() == VmTask.State.SUSPENDED) {
                stuck.add(task);
            }
        }
        if (stuck.isEmpty()) {
            if (root != null && root.state() == VmTask.State.SUSPENDED) {
                GuestExceptionValue error = context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                        "Task dependency cycle or deadlock");
                root.awaitFailure(error);
                root.state(VmTask.State.RUNNABLE);
                enqueue(root);
                return true;
            }
            return false;
        }
        GuestExceptionValue error = context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                "Task dependency cycle or deadlock");
        for (VmTask task : stuck) {
            if (task.state() != VmTask.State.SUSPENDED) {
                continue;
            }
            VmTask dependency = task.dependency();
            if (dependency != null) {
                dependency.waiters().remove(task);
            }
            finish(task, VmTask.State.FAILED, null, error);
        }
        if (root != null && root.state() == VmTask.State.SUSPENDED) {
            root.awaitFailure(error);
            root.state(VmTask.State.RUNNABLE);
            enqueue(root);
        }
        return true;
    }

    private void cancelCreated(VmTask task) {
        GuestExceptionValue cancellation = context.runtime().controlException(GuestExceptionType.CANCELLED_ERROR,
                "Task cancelled");
        finish(task, VmTask.State.CANCELLED, null, cancellation);
    }

    private VmFailure taskLimit(String message) {
        return context.failure(VmExecutionStatus.FAILED, "TASK_LIMIT_EXCEEDED", message);
    }
}
