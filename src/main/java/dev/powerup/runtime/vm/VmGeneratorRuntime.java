package dev.powerup.runtime.vm;

import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.RuntimeError;
import dev.powerup.runtime.StopIteration;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

final class VmGeneratorRuntime {
    static final int MAX_SUSPENDED_GENERATORS = 64;
    static final int MAX_GENERATOR_DEPTH = 64;

    private enum Mode {
        NEXT,
        FOR_ITER,
        CLOSE
    }

    record GeneratorUnwind(boolean closed, GuestExceptionValue exception, VmExceptionOrigin origin) {
    }

    private static final class GeneratorDriver {
        private final VmGenerator generator;
        private final int callerDepth;
        private final VmInstruction callerInstruction;
        private final int callerNextIndex;
        private final Mode mode;
        private final int exitTarget;
        private GuestExceptionValue closeException;
        private VmExceptionOrigin closeOrigin;

        private GeneratorDriver(VmGenerator generator, int callerDepth, VmInstruction callerInstruction,
                                int callerNextIndex, Mode mode, int exitTarget) {
            this.generator = generator;
            this.callerDepth = callerDepth;
            this.callerInstruction = callerInstruction;
            this.callerNextIndex = callerNextIndex;
            this.mode = mode;
            this.exitTarget = exitTarget;
        }
    }

    private final VmExecutionContext context;
    private final ArrayDeque<GeneratorDriver> drivers = new ArrayDeque<>();
    private final Set<VmGenerator> generators = Collections.newSetFromMap(new IdentityHashMap<>());
    private int suspendedGenerators;

    VmGeneratorRuntime(VmExecutionContext context) {
        this.context = context;
    }

    VmGenerator create(VmClosure closure, List<Value> boundArguments) {
        long bytes = VmGenerator.BYTES + (long) (1 + boundArguments.size()) * ResourceAccounting.REFERENCE_BYTES;
        context.accounting().checkAllocation(bytes);
        ObjectIdentity identity = context.newIdentity(ValueKind.ITERATOR);
        context.accounting().objectAllocated(bytes);
        VmGenerator generator = null;
        try {
            generator = new VmGenerator(context, closure, boundArguments, identity);
            context.heap().registerAllocated(generator, generator.resourceBytes(), true,
                    generator::collectReferences, generator::cleanupForSweep);
            generators.add(generator);
            return generator;
        } catch (RuntimeException | Error error) {
            if (generator != null) {
                context.heap().unregister(generator);
            }
            context.accounting().objectReleased(bytes);
            throw error;
        }
    }

    Value nextFromGenerator(VmGenerator generator) {
        if (!context.executingInstruction() || context.callStack().isEmpty()) {
            throw new RuntimeError("Generator resume requires an active VM caller");
        }
        return request(generator, context.callStack().peek(), context.currentInstruction(),
                context.currentNextIndex(), Mode.NEXT, -1);
    }

    Value closeFromGenerator(VmGenerator generator) {
        if (!context.executingInstruction() || context.callStack().isEmpty()) {
            throw new RuntimeError("Generator close requires an active VM caller");
        }
        return request(generator, context.callStack().peek(), context.currentInstruction(),
                context.currentNextIndex(), Mode.CLOSE, -1);
    }

    void requestForInstruction(VmGenerator generator, VmFrame caller, VmInstruction instruction, int nextIndex,
                               boolean forIter) {
        request(generator, caller, instruction, nextIndex, forIter ? Mode.FOR_ITER : Mode.NEXT,
                forIter ? instruction.targetIndex() : -1);
    }

    private Value request(VmGenerator generator, VmFrame caller, VmInstruction instruction, int nextIndex,
                          Mode mode, int exitTarget) {
        if (generator.context() != context || caller == null) {
            throw new RuntimeError("Generator belongs to a different execution context");
        }
        if (generator.state() == VmGenerator.State.RUNNING) {
            throw new RuntimeError("Generator is already running");
        }
        if (mode == Mode.CLOSE) {
            if (generator.state() == VmGenerator.State.CREATED) {
                generator.state(VmGenerator.State.CLOSED);
                generator.releaseInvocationReferences();
                return context.runtime().none();
            }
            if (generator.state() == VmGenerator.State.COMPLETED
                    || generator.state() == VmGenerator.State.FAILED
                    || generator.state() == VmGenerator.State.CLOSED) {
                return context.runtime().none();
            }
        } else {
            if (generator.state() == VmGenerator.State.COMPLETED
                    || generator.state() == VmGenerator.State.CLOSED) {
                throw new StopIteration();
            }
            if (generator.state() == VmGenerator.State.FAILED) {
                throw new RuntimeError("Generator is in FAILED state");
            }
        }
        if (drivers.size() >= MAX_GENERATOR_DEPTH) {
            throw generatorLimit("Generator nesting limit is exhausted");
        }

        boolean resuming = generator.state() == VmGenerator.State.SUSPENDED;
        VmClosure closure = generator.closure();
        if (closure == null) {
            generator.state(VmGenerator.State.FAILED);
            throw new RuntimeError("Generator is in FAILED state");
        }
        VmFunction function = closure.moduleView().function(closure.functionId());
        context.checkGeneratorCallDepth();
        context.checkGeneratorRecursion(closure);
        GuestExceptionValue closeException = null;
        if (mode == Mode.CLOSE) {
            if (generator.suspendedOrigin() == null) {
                throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                        "Suspended generator has no yield origin");
            }
            closeException = context.runtime().controlException(GuestExceptionType.GENERATOR_EXIT, "Generator closed");
        }

        if (resuming) {
            suspendedGenerators--;
            for (VmFrame frame : generator.frames()) {
                context.activeCallStarted(frame);
            }
        } else {
            VmFrame frame = context.createFrame(function, closure.moduleView(), closure.environment());
            try {
                List<Value> bound = generator.boundArguments();
                for (int index = 0; index < bound.size(); index++) {
                    frame.bindParameter(index, bound.get(index), bound.size());
                }
            } catch (RuntimeException | Error error) {
                frame.close();
                generator.state(VmGenerator.State.FAILED);
                generator.releaseInvocationReferences();
                throw error;
            }
            context.activeCallStarted(frame);
            generator.frames().add(frame);
        }

        generator.state(VmGenerator.State.RUNNING);
        GeneratorDriver driver = new GeneratorDriver(generator, context.callStack().size(), instruction,
                nextIndex, mode, exitTarget);
        List<VmFrame> frames = new ArrayList<>(generator.frames());
        for (int index = frames.size() - 1; index >= 0; index--) {
            context.callStack().push(frames.get(index));
        }
        drivers.push(driver);
        if (mode == Mode.CLOSE) {
            driver.closeException = closeException;
            driver.closeOrigin = generator.suspendedOrigin();
        }
        return null;
    }

    boolean yieldValue(VmFrame frame) {
        GeneratorDriver driver = currentDriver(frame);
        if (driver == null) {
            throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Generator yield has no active driver");
        }
        if (driver.mode == Mode.CLOSE) {
            throw context.hardFailure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Generator yielded during close");
        }
        if (suspendedGenerators >= MAX_SUSPENDED_GENERATORS) {
            throw generatorLimit("Suspended generator limit is exhausted");
        }
        validateAttachedFrames(driver);
        VmFrame caller = callerFrame(driver);
        if (caller == null) {
            throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Generator caller frame is missing");
        }
        caller.stack().checkPushCapacity();
        Value value = frame.stack().pop();
        VmExceptionOrigin origin = context.origin(frame);
        context.reconcileNormal(frame, context.currentInstruction(), context.currentNextIndex());
        driver.generator.suspendedOrigin(origin);
        for (VmFrame attached : driver.generator.frames()) {
            context.deactivateFrame(attached);
        }
        detachFrames(driver);
        driver.generator.state(VmGenerator.State.SUSPENDED);
        suspendedGenerators++;
        drivers.pop();
        caller.stack().push(value);
        context.reconcileNormal(caller, driver.callerInstruction, driver.callerNextIndex);
        context.markGeneratorTransition();
        return true;
    }

    void validateReturn(VmFrame frame, Value result) {
        GeneratorDriver driver = currentDriver(frame);
        if (driver != null && !(result instanceof NoneValue)) {
            throw context.hardFailure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                    "Generator return values must be None");
        }
    }

    boolean completeReturn(VmFrame frame, Value result) {
        GeneratorDriver driver = currentDriver(frame);
        if (driver == null) {
            return false;
        }
        validateReturn(frame, result);
        validateAttachedFrames(driver);
        context.callStack().pop();
        context.deactivateFrame(frame);
        frame.close();
        driver.generator.frames().remove(frame);
        drivers.pop();
        VmFrame caller = context.callStack().peek();
        if (driver.mode == Mode.FOR_ITER) {
            caller.stack().pop();
            caller.ip(driver.exitTarget);
            driver.generator.state(VmGenerator.State.COMPLETED);
            driver.generator.releaseInvocationReferences();
            context.reconcileNormal(caller, driver.callerInstruction, driver.callerNextIndex);
            return true;
        }
        if (driver.mode == Mode.CLOSE) {
            driver.generator.state(VmGenerator.State.CLOSED);
            driver.generator.releaseInvocationReferences();
            caller.stack().push(context.runtime().none());
            context.reconcileNormal(caller, driver.callerInstruction, driver.callerNextIndex);
            return true;
        }
        driver.generator.state(VmGenerator.State.COMPLETED);
        driver.generator.releaseInvocationReferences();
        throw new StopIteration();
    }

    GeneratorUnwind unwindFrame(VmFrame frame, GuestExceptionValue exception, VmExceptionOrigin origin) {
        GeneratorDriver driver = drivers.peek();
        if (driver == null || !driver.generator.frames().contains(frame)
                || context.callStack().size() != driver.callerDepth) {
            return null;
        }
        driver.generator.frames().remove(frame);
        releaseRemainingFrames(driver.generator);
        drivers.pop();
        boolean closed = driver.mode == Mode.CLOSE && exception.type() == GuestExceptionType.GENERATOR_EXIT;
        if (closed) {
            driver.generator.state(VmGenerator.State.CLOSED);
            driver.generator.releaseInvocationReferences();
            VmFrame caller = context.callStack().peek();
            caller.stack().push(context.runtime().none());
            context.reconcileNormal(caller, driver.callerInstruction, driver.callerNextIndex);
            return new GeneratorUnwind(true, null, null);
        }
        driver.generator.state(VmGenerator.State.FAILED);
        driver.generator.releaseInvocationReferences();
        if (exception.type() == GuestExceptionType.STOP_ITERATION) {
            exception = context.runtime().guestException(GuestExceptionType.RUNTIME_ERROR,
                    "Generator raised StopIteration");
        }
        return new GeneratorUnwind(false, exception, origin);
    }

    boolean injectClose() {
        GeneratorDriver driver = drivers.peek();
        if (driver == null || driver.mode != Mode.CLOSE || driver.closeException == null) {
            return false;
        }
        GuestExceptionValue exception = driver.closeException;
        VmExceptionOrigin origin = driver.closeOrigin;
        driver.closeException = null;
        driver.closeOrigin = null;
        context.dispatchException(exception, origin);
        return true;
    }

    void abortForFailure() {
        while (!drivers.isEmpty()) {
            GeneratorDriver driver = drivers.pop();
            VmGenerator generator = driver.generator;
            generator.state(VmGenerator.State.FAILED);
            while (context.callStack().size() > driver.callerDepth) {
                VmFrame frame = context.callStack().pop();
                context.deactivateFrame(frame);
                frame.close();
                generator.frames().remove(frame);
            }
            releaseRemainingFrames(generator);
            generator.releaseInvocationReferences();
        }
    }

    void releaseAll() {
        abortForFailure();
        for (VmGenerator generator : new ArrayList<>(generators)) {
            releaseRemainingFrames(generator);
            generator.releaseInvocationReferences();
            generator.state(VmGenerator.State.CLOSED);
        }
        generators.clear();
        suspendedGenerators = 0;
    }

    void generatorCollectedForSweep(VmGenerator generator) {
        if (isActive(generator)) {
            throw new IllegalStateException("Active generator cannot be collected");
        }
        if (generator.state() == VmGenerator.State.SUSPENDED) {
            suspendedGenerators--;
        }
        for (VmFrame frame : new ArrayList<>(generator.frames())) {
            context.deactivateFrame(frame);
            frame.cleanupForSweep();
        }
        generator.frames().clear();
        generator.releaseInvocationReferences();
        generator.state(VmGenerator.State.CLOSED);
        generators.remove(generator);
    }

    void collectRoots(ManagedHeap.ReferenceSink sink) {
        for (GeneratorDriver driver : drivers) {
            sink.accept(driver.generator);
            sink.accept(driver.closeException);
            for (VmFrame frame : driver.generator.frames()) {
                sink.accept(frame);
            }
        }
    }

    boolean isIdle() {
        return drivers.isEmpty() && suspendedGenerators == 0;
    }

    int suspendedGeneratorCount() {
        return suspendedGenerators;
    }

    int generatorDepth() {
        return drivers.size();
    }

    private GeneratorDriver currentDriver(VmFrame frame) {
        GeneratorDriver driver = drivers.peek();
        if (driver == null || context.callStack().peek() != frame
                || !driver.generator.frames().contains(frame)) {
            return null;
        }
        return driver;
    }

    private VmFrame callerFrame(GeneratorDriver driver) {
        int target = context.callStack().size() - driver.callerDepth;
        int index = 0;
        for (VmFrame frame : context.callStack()) {
            if (index == target) {
                return frame;
            }
            index++;
        }
        return null;
    }

    private void validateAttachedFrames(GeneratorDriver driver) {
        if (context.callStack().size() - driver.callerDepth != driver.generator.frames().size()) {
            throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Generator frame stack is inconsistent");
        }
        for (VmFrame frame : driver.generator.frames()) {
            if (!context.callStack().contains(frame)) {
                throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                        "Generator frame is not attached to its driver");
            }
        }
    }

    private void detachFrames(GeneratorDriver driver) {
        for (int index = 0; index < driver.generator.frames().size(); index++) {
            VmFrame frame = context.callStack().pop();
            if (!driver.generator.frames().contains(frame)) {
                throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                        "Generator frame ownership changed during suspension");
            }
        }
    }

    private void releaseRemainingFrames(VmGenerator generator) {
        for (VmFrame frame : new ArrayList<>(generator.frames())) {
            context.deactivateFrame(frame);
            frame.close();
            generator.frames().remove(frame);
        }
    }

    private boolean isActive(VmGenerator generator) {
        for (GeneratorDriver driver : drivers) {
            if (driver.generator == generator) {
                return true;
            }
        }
        return false;
    }

    private VmFailure generatorLimit(String message) {
        return context.failure(VmExecutionStatus.FAILED, "GENERATOR_LIMIT_EXCEEDED", message);
    }
}
