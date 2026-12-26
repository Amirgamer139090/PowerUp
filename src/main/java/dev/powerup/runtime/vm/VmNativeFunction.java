package dev.powerup.runtime.vm;

import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.List;
import java.util.Objects;

/**
 * A guest-callable native function implemented in Java.
 * Integrates with the existing call machinery via VmExecutionContext.invokeCallable.
 * Never exposes raw Java objects to guest code.
 */
public final class VmNativeFunction implements ReferenceValue {
    static final long BYTES = 48;

    /**
     * A source of values for a lazily-evaluated native iterator.
     * Implementations must be safe for repeated hasNext()/next() calls
     * within a single guest iteration step.
     *
     * Sources that hold guest Value references must override
     * collectReferences so the GC can keep those values alive.
     */
    public interface NativeIteratorSource {
        boolean hasNext();

        Value next();

        /**
         * Registers guest Value references held by this source with
         * the GC. Default is a no-op for sources holding only primitives.
         */
        default void collectReferences(ManagedHeap.ReferenceSink sink) {
        }
    }

    /**
     * Context passed to native implementations, providing safe access to
     * VM services (allocation, budgets, value creation) without exposing
     * internal VM state.
     */
    public interface NativeCallContext {
        Value none();

        Value bool(boolean value);

        Value integer(long value);

        Value floating(double value);

        Value string(String value);

        Value list(List<Value> elements);

        Value dict(java.util.Map<Value, Value> entries);

        /**
         * Returns an iterator over an iterable guest value.
         * The returned iterator is a guest-managed value; native code
         * may call hasNext()/next() on it but must not retain it
         * beyond the native call.
         */
        IteratorValue iterate(Value value);

        /**
         * Creates a managed iterator value from a native source.
         * The iterator is registered with the GC and charged to the
         * memory budget. The source is called only from guest
         * iteration opcodes (ITER_NEXT / FOR_ITER), never during
         * the native call itself.
         */
        Value iterator(NativeIteratorSource source);

        VmFailure typeError(String message);

        VmFailure valueError(String message);

        VmFailure runtimeError(String message);

        VmFailure memoryError(String message);

        VmFailure keyError(String message);

        VmFailure indexError(String message);

        VmFailure overflowError(String message);

        /**
         * Consumes bounded work units from the VM execution budget.
         * Native implementations must call this periodically during
         * long-running computations. Host CPU execution is NOT
         * automatically preemptible — native code must cooperate by
         * consuming work units.
         *
         * @param units Number of work units to consume (must be positive)
         * @throws VmFailure if the execution budget is exhausted
         */
        void consumeWork(long units) throws VmFailure;

        /**
         * Creates a native function value with proper VM identity allocation.
         */
        VmNativeFunction nativeFunction(String name, NativeImpl impl, int minArgs, int maxArgs);
    }

    @FunctionalInterface
    public interface NativeImpl {
        Value invoke(NativeCallContext ctx, List<Value> args) throws VmFailure;
    }

    private final String name;
    private final ObjectIdentity identity;
    private final NativeImpl impl;
    private final int minArgs;
    private final int maxArgs;

    public VmNativeFunction(String name, ObjectIdentity identity, NativeImpl impl,
            int minArgs, int maxArgs) {
        this.name = Objects.requireNonNull(name, "name");
        this.identity = Objects.requireNonNull(identity, "identity");
        this.impl = Objects.requireNonNull(impl, "impl");
        if (minArgs < 0 || maxArgs < minArgs) {
            throw new IllegalArgumentException("Invalid argument count range");
        }
        this.minArgs = minArgs;
        this.maxArgs = maxArgs;
    }

    public String name() {
        return name;
    }

    public int minArgs() {
        return minArgs;
    }

    public int maxArgs() {
        return maxArgs;
    }

    Value invoke(NativeCallContext ctx, List<Value> args) throws VmFailure {
        if (args.size() < minArgs || args.size() > maxArgs) {
            throw ctx.typeError(name + " expects " + minArgs + " to " + maxArgs
                    + " arguments, got " + args.size());
        }
        return impl.invoke(ctx, args);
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
        return BYTES;
    }
}
