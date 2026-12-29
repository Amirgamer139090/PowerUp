package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IdentityAllocator;
import dev.powerup.runtime.IndexError;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.KeyError;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.MemoryError;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.OverflowError;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.RuntimeError;
import dev.powerup.runtime.StopIteration;
import dev.powerup.runtime.TypeError;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ValueError;
import dev.powerup.runtime.Values;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.pbc.UnpackPattern;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class VmExecutionContext {
    private static final long NO_NAME = 0xFFFFFFFFL;

    private final VmExecutionProfile profile;
    private final VmModuleView moduleView;
    private final ResourceAccounting accounting;
    private final IdentityAllocator identities;
    private final ManagedHeap heap;
    private final ValueRuntime runtime;
    private final VmOperators operators;
    private final VmBuiltins builtins;
    private final VmArgumentBinder argumentBinder;
    private final VmGeneratorRuntime generators = new VmGeneratorRuntime(this);
    private final VmAsyncRuntime asyncRuntime = new VmAsyncRuntime(this);
    private Map<Integer, dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes> functionTypeMetadata = Map.of();
    private Map<Integer, dev.powerup.language.types.TypeDescriptor> globalTypeMetadata = Map.of();
    private Map<dev.powerup.runtime.pbc.FieldTypeMetadata.Key, dev.powerup.language.types.TypeDescriptor> fieldTypeMetadata = Map.of();
    private Map<dev.powerup.runtime.pbc.LocalTypeMetadata.Key, dev.powerup.language.types.TypeDescriptor> localTypeMetadata = Map.of();
    private final Set<VmObjectValue> pendingObjects = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ArrayDeque<VmFrame> callStack = new ArrayDeque<>();
    private final Map<VmModuleView, Optional<dev.powerup.runtime.pbc.SourceMap>> sourceMaps =
            new IdentityHashMap<>();
    private List<VmTraceFrame> dispatchFrames = List.of();
    private final Map<GuestExceptionValue, List<VmTraceFrame>> exceptionFrames = new LinkedHashMap<>();
    private final Map<Integer, Integer> activeCalls = new HashMap<>();
    private final Map<String, VmBuiltin> builtinCache = new LinkedHashMap<>();
    private VmCaptureEnvironment moduleEnvironment;
    private final VmGlobal[] globals;
    private final Value[] constants;
    private final boolean[] constantLoaded;
    private final List<UnpackPattern> unpackPatterns;
    private final Map<VmModuleView, VmModuleState> moduleStates = new IdentityHashMap<>();
    private VmModuleLoader moduleLoader;
    private NativeModuleRegistry nativeRegistry = NativeModuleRegistry.empty();
    private final Map<String, Map<String, Value>> nativeModuleExports = new HashMap<>();
    private final Map<String, VmModuleValue> nativeModuleValues = new HashMap<>();
    private VmFrame moduleFrame;
    private final String requestedFunction;
    private List<Value> requestedArguments;
    private VmFrame requestedFrame;
    private VmTask requestedAsyncTask;
    private Value requestedResult;
    private boolean requestedFunctionStarted;
    private boolean requestedFunctionCompleted;
    private boolean moduleHalted;
    private boolean terminated;
    private final boolean schedulerControlled;
    private boolean cancellationRequested;
    private GuestExceptionValue cancellationException;
    private boolean yieldRequested;
    private int currentFunctionId = -1;
    private long currentOffset = -1;
    private VmInstruction currentInstruction;
    private int currentNextIndex = -1;
    private boolean executingInstruction;
    private long executedInstructions;
    private boolean exceptionTransition;
    private final VmDeviceBridge deviceBridge;
    private final VmOutput output;

    VmExecutionContext(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                       List<Value> requestedArguments) {
        this(module, profile, requestedFunction, requestedArguments, false, null, null);
    }

    VmExecutionContext(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                       List<Value> requestedArguments, boolean schedulerControlled) {
        this(module, profile, requestedFunction, requestedArguments, schedulerControlled, null, null);
    }

    VmExecutionContext(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                       List<Value> requestedArguments, boolean schedulerControlled,
                       VmDeviceBridge deviceBridge) {
        this(module, profile, requestedFunction, requestedArguments, schedulerControlled, deviceBridge, null);
    }

    VmExecutionContext(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                       List<Value> requestedArguments, boolean schedulerControlled,
                       VmDeviceBridge deviceBridge, VmOutput output) {
        this.profile = profile;
        this.schedulerControlled = schedulerControlled;
        this.deviceBridge = deviceBridge;
        this.output = output;
        this.requestedFunction = requestedFunction;
        this.requestedArguments = requestedArguments == null ? null : List.copyOf(requestedArguments);
        this.moduleView = VmModuleView.decode(module);
        this.unpackPatterns = UnpackPattern.decodeSection(module);
        this.accounting = new ResourceAccounting(profile.maxMemoryBytes(), profile.maxCollectionElements());
        this.identities = new IdentityAllocator(1);
        this.heap = new ManagedHeap(accounting);
        this.runtime = new ValueRuntime(accounting, identities, heap);
        this.operators = new VmOperators(this);
        this.builtins = new VmBuiltins(this);
        this.argumentBinder = new VmArgumentBinder(this);
        this.moduleEnvironment = VmCaptureEnvironment.module();
        heap.registerAllocated(moduleEnvironment, 0, false, moduleEnvironment::collectReferences);
        this.globals = createGlobals();
        int constantCount = module.constants().size();
        accounting.checkAllocation((long) constantCount * (ResourceAccounting.REFERENCE_BYTES + 1));
        this.constants = new Value[constantCount];
        this.constantLoaded = new boolean[constantCount];
        loadTypeMetadata(module);
        VmModuleState primaryState = new VmModuleState(moduleView, globals, constants, constantLoaded);
        primaryState.requiredCaptures(computeRequiredCaptures(moduleView));
        primaryState.environment(moduleEnvironment);
        primaryState.initState(VmModuleState.InitState.INITIALIZING);
        moduleStates.put(moduleView, primaryState);
        this.moduleFrame = createFrame(moduleView.function(0), moduleView, moduleEnvironment);
        primaryState.moduleFrame(moduleFrame);
        callStack.push(moduleFrame);
        asyncRuntime.initializeRoot(callStack);
        heap.setRootProvider(this::collectRoots);
    }

    private VmExecutionContext(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                               List<Value> requestedArguments, VmCheckpointGraph.Graph graph, long maxGraphWork,
                               VmDeviceBridge deviceBridge, VmOutput output) {
        this.profile = profile;
        this.schedulerControlled = true;
        this.deviceBridge = deviceBridge;
        this.output = output;
        this.requestedFunction = requestedFunction;
        this.requestedArguments = requestedArguments;
        this.moduleView = VmModuleView.decode(module);
        this.unpackPatterns = UnpackPattern.decodeSection(module);
        this.accounting = new ResourceAccounting(profile.maxMemoryBytes(), profile.maxCollectionElements());
        this.identities = new IdentityAllocator(1);
        this.heap = new ManagedHeap(accounting);
        this.runtime = new ValueRuntime(accounting, identities, heap);
        this.operators = new VmOperators(this);
        this.builtins = new VmBuiltins(this);
        this.argumentBinder = new VmArgumentBinder(this);
        this.moduleEnvironment = null;
        this.globals = createGlobals();
        int constantCount = module.constants().size();
        accounting.checkAllocation((long) constantCount * (ResourceAccounting.REFERENCE_BYTES + 1));
        this.constants = new Value[constantCount];
        this.constantLoaded = new boolean[constantCount];
        VmModuleState primaryState = new VmModuleState(moduleView, globals, constants, constantLoaded);
        primaryState.requiredCaptures(computeRequiredCaptures(moduleView));
        primaryState.initState(VmModuleState.InitState.INITIALIZED);
        moduleStates.put(moduleView, primaryState);
        this.moduleFrame = null;
        VmCheckpointRestorer.restore(this, graph, maxGraphWork);
    }

    static VmExecutionContext restore(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                                      List<Value> requestedArguments, VmCheckpointGraph.Graph graph, long maxGraphWork,
                                      VmDeviceBridge deviceBridge) {
        return restore(module, profile, requestedFunction, requestedArguments, graph, maxGraphWork, deviceBridge, null);
    }

    static VmExecutionContext restore(PbcModule module, VmExecutionProfile profile, String requestedFunction,
                                      List<Value> requestedArguments, VmCheckpointGraph.Graph graph, long maxGraphWork,
                                      VmDeviceBridge deviceBridge, VmOutput output) {
        return new VmExecutionContext(module, profile, requestedFunction, requestedArguments, graph, maxGraphWork,
                deviceBridge, output);
    }

    VmOutput output() {
        return output;
    }

    void setModuleLoader(VmModuleLoader loader) {
        this.moduleLoader = loader;
    }

    public void setNativeRegistry(NativeModuleRegistry registry) {
        this.nativeRegistry = registry != null ? registry : NativeModuleRegistry.empty();
    }

    private VmNativeFunction.NativeCallContext nativeContext() {
        return new VmNativeFunction.NativeCallContext() {
            @Override
            public Value none() {
                return runtime.none();
            }

            @Override
            public Value bool(boolean value) {
                return runtime.bool(value);
            }

            @Override
            public Value integer(long value) {
                return runtime.integer(value);
            }

            @Override
            public Value floating(double value) {
                return runtime.floating(value);
            }

            @Override
            public Value string(String value) {
                return runtime.string(value);
            }

            @Override
            public Value list(List<Value> elements) {
                return runtime.list(elements.toArray(new Value[0]));
            }

            @Override
            public Value dict(Map<Value, Value> entries) {
                DictValue dict = runtime.dictionary();
                for (Map.Entry<Value, Value> entry : entries.entrySet()) {
                    dict.put(entry.getKey(), entry.getValue());
                }
                return dict;
            }

            @Override
            public dev.powerup.runtime.IteratorValue iterate(Value value) {
                return runtime.iterator(value);
            }

            @Override
            public Value iterator(VmNativeFunction.NativeIteratorSource source) {
                accounting.objectAllocated(ResourceAccounting.ITERATOR_BYTES);
                ObjectIdentity identity = identities.next(ValueKind.ITERATOR);
                NativeIteratorValue result = null;
                try {
                    result = new NativeIteratorValue(identity, source);
                    heap.registerAllocated(result, ResourceAccounting.ITERATOR_BYTES, true, null);
                    return result;
                } catch (RuntimeException | Error error) {
                    if (result != null) {
                        heap.unregister(result);
                    }
                    accounting.objectReleased(ResourceAccounting.ITERATOR_BYTES);
                    throw error;
                }
            }

            @Override
            public VmFailure typeError(String message) {
                return failure(VmExecutionStatus.FAILED, "TYPE_ERROR", message);
            }

            @Override
            public VmFailure valueError(String message) {
                return failure(VmExecutionStatus.FAILED, "VALUE_ERROR", message);
            }

            @Override
            public VmFailure runtimeError(String message) {
                return failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", message);
            }

            @Override
            public VmFailure memoryError(String message) {
                return failure(VmExecutionStatus.FAILED, "MEMORY_ERROR", message);
            }

            @Override
            public VmFailure keyError(String message) {
                return failure(VmExecutionStatus.FAILED, "KEY_ERROR", message);
            }

            @Override
            public VmFailure indexError(String message) {
                return failure(VmExecutionStatus.FAILED, "INDEX_ERROR", message);
            }

            @Override
            public VmFailure overflowError(String message) {
                return failure(VmExecutionStatus.FAILED, "OVERFLOW_ERROR", message);
            }

            @Override
            public void consumeWork(long units) throws VmFailure {
                if (units <= 0) {
                    throw new IllegalArgumentException("Work units must be positive");
                }
                executedInstructions += units;
                if (executedInstructions >= profile.maxInstructions()) {
                    throw failure(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED,
                            "INSTRUCTION_LIMIT_EXCEEDED",
                            "Executed instruction budget is exhausted");
                }
            }

            @Override
            public VmNativeFunction nativeFunction(String name,
                    VmNativeFunction.NativeImpl impl, int minArgs, int maxArgs) {
                accounting.checkAllocation(VmNativeFunction.BYTES);
                ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
                accounting.objectAllocated(VmNativeFunction.BYTES);
                VmNativeFunction func = null;
                try {
                    func = new VmNativeFunction(name, identity, impl, minArgs, maxArgs);
                    heap.registerAllocated(func, VmNativeFunction.BYTES, true, null);
                    return func;
                } catch (RuntimeException | Error error) {
                    if (func != null) {
                        heap.unregister(func);
                    }
                    accounting.objectReleased(VmNativeFunction.BYTES);
                    throw error;
                }
            }
        };
    }

    VmExecutionResult run() {
        try {
            while (advanceOne()) {
            }
            Value result = requestedFunction == null ? runtime.none() : requestedResult;
            return VmExecutionResult.success(result, snapshotGlobals());
        } catch (UnhandledGuestException signal) {
            return guestFailure(signal);
        } catch (VmFailure failure) {
            return VmExecutionResult.failure(failure.status(), failure.diagnostic(), snapshotGlobals());
        } catch (MemoryError error) {
            return VmExecutionResult.failure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED,
                    diagnostic(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, "MEMORY_LIMIT_EXCEEDED", error.getMessage()),
                    snapshotGlobals());
        } catch (RuntimeError error) {
            return runtimeFailure(error);
        } catch (ManagedHeap.CollectionException error) {
            String code = error.failure() == ManagedHeap.CollectionFailure.WORK_LIMIT_EXCEEDED
                    ? "GC_WORK_LIMIT_EXCEEDED" : "GC_COLLECTION_FAILED";
            return VmExecutionResult.failure(VmExecutionStatus.FAILED,
                    diagnostic(VmExecutionStatus.FAILED, code, error.getMessage()), snapshotGlobals());
        } catch (ArithmeticException error) {
            return VmExecutionResult.failure(VmExecutionStatus.FAILED,
                    diagnostic(VmExecutionStatus.FAILED, "OVERFLOW_ERROR", "Integer arithmetic overflow"),
                    snapshotGlobals());
        } catch (RuntimeException error) {
            return VmExecutionResult.failure(VmExecutionStatus.INTERNAL_ERROR,
                    diagnostic(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                            "Internal VM failure: " + error.getClass().getSimpleName()), snapshotGlobals());
        } finally {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
        }
    }

    VmExecutionSlice runSlice(int maxInstructions) {
        if (maxInstructions < 0) {
            throw new IllegalArgumentException("maxInstructions must be non-negative");
        }
        if (terminated) {
            throw new IllegalStateException("VM execution session is terminated");
        }
        long startingInstructions = executedInstructions;
        try {
            while (executedInstructions - startingInstructions < maxInstructions) {
                if (!advanceOne()) {
                    terminated = true;
                    Value result = requestedFunction == null ? runtime.none() : requestedResult;
                    return VmExecutionSlice.of(VmSliceStatus.COMPLETED,
                            Math.toIntExact(executedInstructions - startingInstructions),
                            Optional.of(VmExecutionResult.success(result, snapshotGlobals())));
                }
            }
            if (isComplete()) {
                terminated = true;
                Value result = requestedFunction == null ? runtime.none() : requestedResult;
                return VmExecutionSlice.of(VmSliceStatus.COMPLETED,
                        Math.toIntExact(executedInstructions - startingInstructions),
                        Optional.of(VmExecutionResult.success(result, snapshotGlobals())));
            }
            return VmExecutionSlice.of(VmSliceStatus.RUNNING,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.empty());
        } catch (YieldSignal signal) {
            return VmExecutionSlice.of(VmSliceStatus.YIELDED,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.empty());
        } catch (UnhandledGuestException signal) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            if (cancellationException != null) {
                return cancelledSlice(signal, startingInstructions);
            }
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.of(guestFailure(signal)));
        } catch (VmFailure failure) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(failure.status(), failure.diagnostic(), snapshotGlobals())));
        } catch (MemoryError error) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED,
                            diagnostic(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, "MEMORY_LIMIT_EXCEEDED",
                                    error.getMessage()), snapshotGlobals())));
        } catch (RuntimeError error) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.of(runtimeFailure(error)));
        } catch (ManagedHeap.CollectionException error) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            String code = error.failure() == ManagedHeap.CollectionFailure.WORK_LIMIT_EXCEEDED
                    ? "GC_WORK_LIMIT_EXCEEDED" : "GC_COLLECTION_FAILED";
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.FAILED,
                            diagnostic(VmExecutionStatus.FAILED, code, error.getMessage()), snapshotGlobals())));
        } catch (ArithmeticException error) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.FAILED,
                            diagnostic(VmExecutionStatus.FAILED, "OVERFLOW_ERROR", "Integer arithmetic overflow"),
                            snapshotGlobals())));
        } catch (RuntimeException error) {
            terminated = true;
            generators.abortForFailure();
            asyncRuntime.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.INTERNAL_ERROR,
                            diagnostic(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                                    "Internal VM failure: " + error.getClass().getSimpleName()), snapshotGlobals())));
        }
    }

    private VmExecutionSlice cancelledSlice(UnhandledGuestException signal, long startingInstructions) {
        GuestExceptionValue exception = signal.exception();
        String message = exception == null || exception.message().isBlank() ? "Task cancelled" : exception.message();
        VmExceptionOrigin origin = signal.origin();
        VmDiagnostic diagnostic = origin == null
                ? diagnostic(VmExecutionStatus.CANCELLED, "CANCELLED_ERROR", message)
                : new VmDiagnostic("CANCELLED_ERROR", message, origin.functionId(), origin.offset());
        return VmExecutionSlice.of(VmSliceStatus.CANCELLED,
                Math.toIntExact(executedInstructions - startingInstructions),
                Optional.of(VmExecutionResult.failure(VmExecutionStatus.CANCELLED, diagnostic,
                        snapshotGlobals(), buildTraceback(exception, signal.frames(), 0))));
    }

    void requestCancellation() {
        if (!terminated) {
            cancellationRequested = true;
            cancelOtherGuestTasks();
        }
    }

    boolean cancellationRequested() {
        return cancellationRequested;
    }

    boolean isTerminated() {
        return terminated;
    }

    void collectGarbage() {
        if (terminated) {
            throw new IllegalStateException("Cannot collect a terminated VM execution session");
        }
        heap.collect();
    }

    ResourceAccounting accounting() {
        return accounting;
    }

    ManagedHeap heap() {
        return heap;
    }

    ValueRuntime runtime() {
        return runtime;
    }

    Value nextFromGenerator(VmGenerator generator) {
        return generators.nextFromGenerator(generator);
    }

    Value closeFromGenerator(VmGenerator generator) {
        return generators.closeFromGenerator(generator);
    }

    boolean requestedAsyncAwait() {
        return requestedAsyncTask != null;
    }

    void completeRequestedAsync(Value result) {
        requestedAsyncTask = null;
        requestedResult = result;
        requestedFrame = null;
        requestedFunctionCompleted = true;
        if (moduleHalted) {
            asyncRuntime.completeRoot();
        }
    }

    void failRequestedAsync(GuestExceptionValue exception, VmExceptionOrigin origin) {
        requestedAsyncTask = null;
        requestedFrame = null;
        requestedFunctionCompleted = true;
        throw new UnhandledGuestException(exception, origin);
    }

    Value spawnTask(Value value) {
        return asyncRuntime.spawn(value);
    }

    Value cancelTask(Value value) {
        return asyncRuntime.cancel(value);
    }

    int guestTaskCount() {
        return asyncRuntime.taskCount();
    }

    void cancelGuestTasks() {
        asyncRuntime.cancelAll();
    }

    void cancelOtherGuestTasks() {
        asyncRuntime.cancelAllExceptCurrent();
    }

    void taskCollectedForSweep(VmTask task) {
        asyncRuntime.taskCollectedForSweep(task);
    }

    void generatorCollectedForSweep(VmGenerator generator) {
        generators.generatorCollectedForSweep(generator);
    }

    ArrayDeque<VmFrame> callStack() {
        return callStack;
    }

    boolean executingInstruction() {
        return executingInstruction;
    }

    VmInstruction currentInstruction() {
        return currentInstruction;
    }

    int currentNextIndex() {
        return currentNextIndex;
    }

    void checkGeneratorCallDepth() {
        if (callStack.size() - 1 >= profile.maxCallDepth()) {
            throw failure(VmExecutionStatus.CALL_DEPTH_EXCEEDED, "CALL_DEPTH_EXCEEDED",
                    "VM call-frame depth limit is exhausted");
        }
    }

    void checkGeneratorRecursion(VmClosure closure) {
        VmFunction function = closure.moduleView().function(closure.functionId());
        int recursionLimit = Math.toIntExact(function.metadata().recursionLimit());
        int active = activeCalls.getOrDefault(function.id(), 0);
        if (active >= recursionLimit) {
            throw failure(VmExecutionStatus.FAILED, "RECURSION_ERROR", "Function recursion limit is exhausted");
        }
    }

    void activeCallStarted(VmFrame frame) {
        if (frame.function().id() > 0) {
            activeCalls.merge(frame.function().id(), 1, Integer::sum);
            frame.markCallCounted();
        }
    }

    void deactivateFrame(VmFrame frame) {
        if (!frame.callCounted()) {
            return;
        }
        int functionId = frame.function().id();
        int active = activeCalls.getOrDefault(functionId, 0);
        if (active <= 1) {
            activeCalls.remove(functionId);
        } else {
            activeCalls.put(functionId, active - 1);
        }
        frame.clearCallCounted();
    }

    void markGeneratorTransition() {
        exceptionTransition = true;
    }

    int suspendedGeneratorCount() {
        return generators.suspendedGeneratorCount();
    }

    int generatorDepth() {
        return generators.generatorDepth();
    }

    static final class AwaitFailure extends RuntimeException {
        private final GuestExceptionValue exception;
        private final VmExceptionOrigin origin;

        AwaitFailure(GuestExceptionValue exception, VmExceptionOrigin origin) {
            this.exception = exception;
            this.origin = origin;
        }
    }

    VmFailure failure(VmExecutionStatus status, String code, String message) {
        return new VmFailure(status, diagnostic(status, code, message));
    }

    VmFailure hardFailure(VmExecutionStatus status, String code, String message) {
        return new VmFailure(status, diagnostic(status, code, message), false);
    }

    private boolean advanceOne() {
        while (true) {
            if (generators.injectClose()) {
                return true;
            }
            if (cancellationRequested && cancellationException == null) {
                beginCancellation();
            }
            if (asyncRuntime.injectCancellation()) {
                continue;
            }
            if (asyncRuntime.injectResume()) {
                continue;
            }
            if (asyncRuntime.needsDispatch() && !asyncRuntime.dispatchNext()) {
                return false;
            }
            if (!moduleHalted) {
                step();
                return true;
            }
            if (asyncRuntime.currentIsGuestTask()) {
                step();
                return true;
            }
            if (requestedFunction != null && !requestedFunctionStarted) {
                VmClosure closure = requestedClosure();
                invokeClosure(closure, VmCallArguments.positional(
                        requestedArguments == null ? List.of() : requestedArguments), true, null);
                requestedFunctionStarted = true;
                continue;
            }
            if (requestedFrame != null) {
                step();
                return true;
            }
            if (asyncRuntime.hasOutstandingWork() && asyncRuntime.dispatchNext()) {
                continue;
            }
            return false;
        }
    }

    private boolean isComplete() {
        if (!moduleHalted) {
            return false;
        }
        if (requestedFunction != null && !requestedFunctionCompleted) {
            return false;
        }
        return asyncRuntime.isIdle();
    }

    private void step() {
        if (terminated) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "VM context cannot be reused after termination");
        }
        if (cancellationRequested && cancellationException == null) {
            beginCancellation();
        }
        heap.collectIfRequested();
        VmFrame frame = callStack.peek();
        if (frame == null) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "No active VM frame");
        }
        if (frame.ip() >= frame.function().instructionCount()) {
            throw failure(VmExecutionStatus.FAILED, "CFG_INVALID", "Instruction pointer left the function");
        }
        if (asyncRuntime.currentIsGuestTask()
                && asyncRuntime.current().instructions() >= profile.maxInstructionsPerTask()) {
            GuestExceptionValue exception = runtime.guestException(GuestExceptionType.RUNTIME_ERROR,
                    "Task instruction budget is exhausted");
            asyncRuntime.failCurrentTask(exception, origin(frame));
            return;
        }
        VmInstruction instruction = frame.function().instruction(frame.ip());
        int nextIndex = frame.ip() + 1;
        currentFunctionId = frame.function().id();
        currentOffset = instruction.offset();
        currentInstruction = instruction;
        currentNextIndex = nextIndex;
        frame.ip(nextIndex);
        if (executedInstructions >= profile.maxInstructions()) {
            throw failure(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, "INSTRUCTION_LIMIT_EXCEEDED",
                    "Executed instruction budget is exhausted");
        }
        executedInstructions++;
        if (asyncRuntime.currentIsGuestTask()) {
            asyncRuntime.current().instructions(asyncRuntime.current().instructions() + 1);
            asyncRuntime.current().instructionsSinceSwitch(asyncRuntime.current().instructionsSinceSwitch() + 1);
        }
        exceptionTransition = false;
        yieldRequested = false;
        executingInstruction = true;
        try {
            try {
                execute(frame, instruction);
            } catch (AwaitFailure failure) {
                dispatchException(failure.exception, failure.origin);
                exceptionTransition = true;
            } catch (VmFailure failure) {
                GuestExceptionType type = guestExceptionType(failure);
                if (type == null) {
                    generators.abortForFailure();
                    throw failure;
                }
                if (cancellationException != null) {
                    dispatchException(cancellationException, origin(frame));
                } else {
                    dispatchException(activeFinallyContext(runtime.guestException(type, failure.diagnostic().message()), frame),
                            origin(frame));
                }
                exceptionTransition = true;
            } catch (RuntimeError error) {
                if (error instanceof MemoryError) {
                    generators.abortForFailure();
                    throw error;
                }
                if (cancellationException != null) {
                    dispatchException(cancellationException, origin(frame));
                } else {
                    dispatchException(activeFinallyContext(runtimeException(error), frame), origin(frame));
                }
                exceptionTransition = true;
            } catch (ArithmeticException error) {
                if (cancellationException != null) {
                    dispatchException(cancellationException, origin(frame));
                } else {
                    dispatchException(activeFinallyContext(runtime.guestException(GuestExceptionType.OVERFLOW_ERROR,
                            "Integer arithmetic overflow"), frame), origin(frame));
                }
                exceptionTransition = true;
            }
            if (cancellationException == null && !exceptionTransition && callStack.peek() == frame) {
                reconcileNormal(frame, instruction, nextIndex);
            }
            if (yieldRequested) {
                yieldRequested = false;
                throw new YieldSignal();
            }
            if (asyncRuntime.currentIsGuestTask() && !exceptionTransition && cancellationException == null
                    && callStack.peek() == frame && generators.generatorDepth() == 0
                    && asyncRuntime.current().instructionsSinceSwitch() >= profile.instructionsPerQuantum()) {
                asyncRuntime.yieldCurrent();
            }
            exceptionTransition = false;
        } finally {
            executingInstruction = false;
        }
    }

    private void execute(VmFrame frame, VmInstruction instruction) {
        OperandStack stack = frame.stack();
        PbcOpcode opcode = instruction.opcode();
        long operand = instruction.operand();
        switch (opcode) {
            case LOAD_CONST -> stack.push(constant(frame, Math.toIntExact(operand)));
            case LOAD_NONE -> stack.push(runtime.none());
            case POP -> stack.pop();
            case DUP -> stack.push(stack.peek());
            case ROT -> stack.rotate(Math.toIntExact(operand));
            case LOAD_LOCAL -> stack.push(frame.loadLocal(Math.toIntExact(operand)));
            case STORE_LOCAL -> {
                Value value = stack.pop();
                checkLocalType(currentFunctionId, (int) currentOffset, value);
                frame.storeLocal(Math.toIntExact(operand), value);
            }
            case LOAD_CELL -> stack.push(frame.loadCell(Math.toIntExact(operand)));
            case STORE_CELL -> frame.storeCell(Math.toIntExact(operand), stack.pop());
            case LOAD_FREE -> stack.push(frame.loadFree(Math.toIntExact(operand)));
            case LOAD_GLOBAL -> stack.push(loadGlobal(frame, Math.toIntExact(operand)));
            case STORE_GLOBAL -> storeGlobal(frame, Math.toIntExact(operand), stack.pop());
            case LOAD_BUILTIN -> stack.push(loadBuiltin(frame, Math.toIntExact(operand)));
            case COMPARE_EQ, COMPARE_NE -> {
                Value right = stack.pop();
                Value left = stack.pop();
                if (!invokeEqualityIfNeeded(frame, left, right, opcode == PbcOpcode.COMPARE_NE)) {
                    stack.push(operators.apply(opcode, left, right));
                }
            }
            case ADD, SUB, MUL, DIV, FLOOR_DIV, MOD, POW, COMPARE_LT, COMPARE_LE,
                    COMPARE_GT, COMPARE_GE, IS, IS_NOT -> {
                Value right = stack.pop();
                Value left = stack.pop();
                stack.push(operators.apply(opcode, left, right));
            }
            case NEGATE -> stack.push(operators.negate(stack.pop()));
            case NOT -> stack.push(operators.not(stack.pop()));
            case JUMP_IF_FALSE -> {
                if (!Values.truthy(stack.pop())) {
                    frame.ip(instruction.targetIndex());
                }
            }
            case JUMP_IF_TRUE -> {
                if (Values.truthy(stack.pop())) {
                    frame.ip(instruction.targetIndex());
                }
            }
            case JUMP -> frame.ip(instruction.targetIndex());
            case GET_ITER -> stack.push(runtime.iterator(stack.pop()));
            case ITER_NEXT -> {
                Value value = stack.pop();
                if (!(value instanceof dev.powerup.runtime.IteratorValue iterator)) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "ITER_NEXT requires an iterator");
                }
                if (iterator instanceof VmGenerator generator) {
                    generators.requestForInstruction(generator, frame, instruction, currentNextIndex, false);
                } else {
                    stack.push(iterator.next());
                }
            }
            case FOR_ITER -> {
                Value value = stack.peek();
                if (!(value instanceof dev.powerup.runtime.IteratorValue iterator)) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "FOR_ITER requires an iterator");
                }
                if (iterator instanceof VmGenerator generator) {
                    try {
                        generators.requestForInstruction(generator, frame, instruction, currentNextIndex, true);
                    } catch (StopIteration exhausted) {
                        stack.pop();
                        frame.ip(instruction.targetIndex());
                    }
                } else {
                    try {
                        stack.push(iterator.next());
                    } catch (StopIteration exhausted) {
                        stack.pop();
                        frame.ip(instruction.targetIndex());
                    }
                }
            }
            case BUILD_LIST -> {
                int count = Math.toIntExact(operand);
                Value[] elements = new Value[count];
                for (int index = count - 1; index >= 0; index--) {
                    elements[index] = stack.pop();
                }
                stack.push(runtime.list(elements));
            }
            case BUILD_DICT -> {
                int count = Math.toIntExact(operand);
                DictValue dictionary = runtime.dictionary();
                Value[] pairs = new Value[count * 2];
                for (int index = count * 2 - 1; index >= 0; index--) {
                    pairs[index] = stack.pop();
                }
                for (int index = 0; index < count; index++) {
                    dictionary.put(pairs[index * 2], pairs[index * 2 + 1]);
                }
                stack.push(dictionary);
            }
            case APPEND_LIST -> {
                Value value = stack.pop();
                Value container = stack.pop();
                if (!(container instanceof ListValue list)) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "APPEND_LIST requires a list");
                }
                list.add(value);
            }
            case GET_ITEM -> {
                Value key = stack.pop();
                Value container = stack.pop();
                stack.push(getItem(container, key));
            }
            case GET_SLICE -> {
                Value step = stack.pop();
                Value stop = stack.pop();
                Value start = stack.pop();
                Value container = stack.pop();
                stack.push(getSlice(container, start, stop, step));
            }
            case UNPACK_SEQUENCE -> {
                Value rhs = stack.pop();
                int starPosition = (int) (operand >>> 16) & 0xFFFF;
                if (starPosition == UnpackPattern.NESTED_OPERAND_MARKER) {
                    unpackNestedSequence(rhs, (int) (operand & 0xFFFF), stack);
                } else {
                    unpackSequence(rhs, (int) operand, stack);
                }
            }
            case SET_ITEM -> {
                Value value = stack.pop();
                Value key = stack.pop();
                Value container = stack.pop();
                setItem(container, key, value);
            }
            case MAKE_FUNCTION -> makeClosure(Math.toIntExact(operand), frame);
            case CALL -> call(frame, Math.toIntExact(operand));
            case CALL_V2 -> callV2(frame, operand);
            case BUILD_CLASS -> buildClass(frame, Math.toIntExact(operand));
            case LOAD_CLASS -> stack.push(loadClass(frame));
            case MAKE_METHOD -> makeMethod(frame, Math.toIntExact(operand));
            case STORE_CLASS_MEMBER -> storeClassMember(frame, Math.toIntExact(operand));
            case LOAD_SUPER -> stack.push(loadSuper(frame));
            case LOAD_OBJECT_ATTR -> loadObjectAttribute(frame, Math.toIntExact(operand));
            case STORE_OBJECT_ATTR -> storeObjectAttribute(frame, Math.toIntExact(operand));
            case RETURN -> returnFromFrame(frame);
            case HALT -> halt(frame);
            case LOAD_ATTR -> loadDeviceAttribute(frame, Math.toIntExact(operand));
            case IMPORT_MODULE -> importModule(frame, Math.toIntExact(operand));
            case YIELD -> {
                if (!schedulerControlled) {
                    throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                            "SCHEDULER_UNAVAILABLE", "Cooperative scheduling is not implemented");
                }
                yieldRequested = true;
            }
            case YIELD_VALUE -> generators.yieldValue(frame);
            case AWAIT -> asyncRuntime.await(frame);
            case SETUP_EXCEPT -> setupException(frame, Math.toIntExact(operand), false);
            case SETUP_FINALLY -> setupException(frame, Math.toIntExact(operand), true);
            case RAISE -> raise(frame);
            case END_FINALLY -> endFinally(frame);
            default -> throw failure(VmExecutionStatus.UNSUPPORTED_INSTRUCTION, "UNSUPPORTED_OPCODE",
                    "Opcode is not implemented by this VM: " + opcode);
        }
    }

    private void setupException(VmFrame frame, int recordIndex, boolean finallyRegion) {
        if (recordIndex < 0 || recordIndex >= frame.moduleView().module().exceptionRecords().size()) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Exception record index is invalid");
        }
        PbcModule.ExceptionRecord record = frame.moduleView().module().exceptionRecords().get(recordIndex);
        if (record == null || record.functionId() != frame.function().id()
                || (record.kind() == 1) != finallyRegion) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Exception setup does not match its verified record");
        }
        if (frame.exceptionRegions().size() >= profile.verificationProfile().limits().maxExceptionNesting()) {
            throw failure(VmExecutionStatus.FAILED, "EXCEPTION_NESTING", "Exception nesting limit is exhausted");
        }
        accounting.objectAllocated(VmExceptionRegion.BYTES);
        VmExceptionRegion region = null;
        try {
            region = new VmExceptionRegion(recordIndex, record, frame.stack().size());
            heap.registerAllocated(region, VmExceptionRegion.BYTES, false, region::collectReferences);
            frame.pushExceptionRegion(region);
        } catch (RuntimeException | Error error) {
            if (region != null) {
                heap.unregister(region);
            }
            accounting.objectReleased(VmExceptionRegion.BYTES);
            throw error;
        }
    }

    void releaseExceptionRegion(VmExceptionRegion region) {
        if (region != null && !region.released()) {
            region.markReleased();
            accounting.objectReleased(VmExceptionRegion.BYTES);
            heap.unregister(region);
        }
    }

    private VmExceptionRegion popExceptionRegion(VmFrame frame) {
        VmExceptionRegion region = frame.popExceptionRegion();
        if (region == null) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Exception region stack is empty");
        }
        releaseExceptionRegion(region);
        return region;
    }

    private void removeExceptionRegion(VmFrame frame, VmExceptionRegion region) {
        if (!frame.exceptionRegions().remove(region)) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Exception region is not active");
        }
        releaseExceptionRegion(region);
    }

    private void beginCancellation() {
        if (cancellationException == null) {
            cancellationException = runtime.controlException(GuestExceptionType.CANCELLED_ERROR, "Task cancelled");
        }
        VmFrame frame = callStack.peek();
        if (frame == null) {
            throw new UnhandledGuestException(cancellationException, null);
        }
        dispatchException(activeFinallyContext(cancellationException, frame), origin(frame));
        exceptionTransition = true;
    }

    private void raise(VmFrame frame) {
        Value value = frame.stack().pop();
        if (!(value instanceof GuestExceptionValue exception) || !exception.type().isOrdinary()) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "raise requires an ordinary guest exception value");
        }
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        dispatchException(activeFinallyContext(exception, frame), origin(frame));
    }

    private GuestExceptionValue activeFinallyContext(GuestExceptionValue exception, VmFrame frame) {
        if (exception.context().isPresent()) {
            return exception;
        }
        for (VmFrame activeFrame : callStack) {
            ArrayList<VmExceptionRegion> regions = new ArrayList<>(activeFrame.exceptionRegions());
            for (int index = regions.size() - 1; index >= 0; index--) {
                VmExceptionRegion region = regions.get(index);
                if (region.state() == VmExceptionRegion.State.FINALLY_RUNNING && region.pendingException() != null) {
                    return runtime.contextualize(exception, region.pendingException());
                }
            }
        }
        return exception;
    }

    VmExceptionOrigin origin(VmFrame frame) {
        return new VmExceptionOrigin(frame.function().id(), sourceOffset(frame));
    }

    void dispatchException(GuestExceptionValue exception, VmExceptionOrigin origin) {
        exceptionTransition = true;
        if (!exceptionFrames.containsKey(exception)) {
            // Capture only the first dispatch of each exception object. Finally re-dispatch and
            // context chaining therefore retain independent original raise-site snapshots.
            dispatchFrames = captureTraceFrames();
            trackExceptionFrames(exception, dispatchFrames);
        } else {
            dispatchFrames = exceptionFrames.get(exception);
        }
        VmFrame frame = callStack.peek();
        while (frame != null) {
            ArrayList<VmExceptionRegion> regions = new ArrayList<>(frame.exceptionRegions());
            boolean changed = false;
            for (int index = regions.size() - 1; index >= 0; index--) {
                VmExceptionRegion region = regions.get(index);
                if (region.state() == VmExceptionRegion.State.FINALLY_RUNNING) {
                    GuestExceptionValue previous = region.pendingException();
                    if (exception.type() == GuestExceptionType.GENERATOR_EXIT) {
                        if (previous != null && previous != exception && exception.context().isEmpty()) {
                            exception = runtime.contextualize(exception, previous);
                        }
                        region.pending(VmExceptionRegion.Pending.EXCEPTION);
                        region.pendingException(exception);
                        region.pendingOrigin(origin);
                        region.pendingReturn(null);
                        region.pendingTarget(-1);
                        return;
                    }
                    removeExceptionRegion(frame, region);
                    if (previous != null && previous != exception && exception.context().isEmpty()) {
                        exception = runtime.contextualize(exception, previous);
                    }
                    changed = true;
                    break;
                }
                if (region.record().kind() == 0) {
                    boolean matches = contains(region.record(), sourceOffset(frame))
                            && exception.type().matches(exceptionType(frame.moduleView(), region.record()));
                    removeExceptionRegion(frame, region);
                    if (matches) {
                        enterExcept(frame, region, exception);
                        return;
                    }
                    changed = true;
                    break;
                }
                enterFinally(frame, region, VmExceptionRegion.Pending.EXCEPTION, exception, null, -1);
                region.pendingOrigin(origin);
                return;
            }
            if (changed) {
                continue;
            }
            if (frame == requestedFrame && moduleHalted) {
                unwindFrame(frame);
                throw new UnhandledGuestException(exception, origin, dispatchFrames);
            }
            unwindFrame(frame);
            VmGeneratorRuntime.GeneratorUnwind generatorUnwind = generators.unwindFrame(frame, exception, origin);
            if (generatorUnwind != null) {
                if (generatorUnwind.closed()) {
                    return;
                }
                exception = generatorUnwind.exception();
                origin = generatorUnwind.origin();
            }
            frame = callStack.peek();
        }
        if (asyncRuntime.currentIsGuestTask()) {
            asyncRuntime.failCurrentTask(exception, origin);
            return;
        }
        throw new UnhandledGuestException(exception, origin, dispatchFrames);
    }

    private GuestExceptionType exceptionType(VmModuleView view, PbcModule.ExceptionRecord record) {
        if (record.exceptionNameIndex() == NO_NAME) {
            return GuestExceptionType.EXCEPTION;
        }
        String name = view.name(record.exceptionNameIndex());
        GuestExceptionType type = GuestExceptionType.fromName(name);
        if (type == null) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Unknown guest exception type");
        }
        return type;
    }

    private void enterExcept(VmFrame frame, VmExceptionRegion region, GuestExceptionValue exception) {
        frame.stack().normalize(region.entryStackHeight());
        frame.stack().push(exception);
        frame.ip(frame.function().indexAtOffset(region.record().handlerOffset()));
        exceptionTransition = true;
    }

    private void enterFinally(VmFrame frame, VmExceptionRegion region, VmExceptionRegion.Pending pending,
                              GuestExceptionValue exception, Value returnValue, int target) {
        region.state(VmExceptionRegion.State.FINALLY_RUNNING);
        region.pending(pending);
        region.pendingException(exception);
        region.pendingReturn(returnValue);
        region.pendingTarget(target);
        int stackHeight = frame.stack().size();
        if (stackHeight > region.entryStackHeight()) {
            frame.stack().normalize(region.entryStackHeight());
        } else if (stackHeight < region.entryStackHeight()
                && (pending == VmExceptionRegion.Pending.NORMAL || pending == VmExceptionRegion.Pending.EXCEPTION)) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Exception handler stack normalization is invalid");
        }
        frame.ip(frame.function().indexAtOffset(region.record().handlerOffset()));
        exceptionTransition = true;
    }

    private boolean contains(PbcModule.ExceptionRecord record, long offset) {
        return offset >= record.protectedStart()
                && offset < record.protectedStart() + record.protectedLength();
    }

    long sourceOffset(VmFrame frame) {
        int index = frame.ip() - 1;
        if (index < 0) {
            return frame.function().metadata().codeOffset();
        }
        return frame.function().instruction(index).offset();
    }

    private static Optional<dev.powerup.runtime.pbc.SourceMap> loadSourceMap(PbcModule module) {
        try {
            return dev.powerup.runtime.pbc.PbcSourceMaps.extract(module);
        } catch (RuntimeException exception) {
            // Debug metadata must never break execution; fall back to offset-only locations.
            return Optional.empty();
        }
    }

    Optional<dev.powerup.runtime.pbc.SourceMap> sourceMapFor(VmModuleView view) {
        return sourceMaps.computeIfAbsent(view, key -> loadSourceMap(key.module()));
    }

    Optional<dev.powerup.runtime.pbc.SourceMap> sourceMap() {
        return sourceMapFor(moduleView);
    }

    VmFrame debugNextFrame() {
        return callStack.peek();
    }

    List<VmTask> debugTasks() {
        return asyncRuntime.tasks();
    }

    List<VmModuleView> debugModules() {
        List<VmModuleView> result = new ArrayList<>();
        result.add(moduleView);
        moduleStates.values().stream()
                .map(VmModuleState::view)
                .filter(view -> view != moduleView)
                .sorted((left, right) -> {
                    int byName = left.moduleName().compareTo(right.moduleName());
                    if (byName != 0) {
                        return byName;
                    }
                    int bySize = Long.compare(left.module().fileSize(), right.module().fileSize());
                    if (bySize != 0) {
                        return bySize;
                    }
                    return Long.compare(left.module().instructionCount(), right.module().instructionCount());
                })
                .forEach(result::add);
        return List.copyOf(result);
    }

    boolean debugHasModuleLoader() {
        return moduleLoader != null;
    }

    List<VmFrame> debugCallStack() {
        return List.copyOf(callStack);
    }

    private List<VmTraceFrame> captureTraceFrames() {
        if (callStack.isEmpty()) {
            return List.of();
        }
        List<VmFrame> frames = new ArrayList<>(callStack);
        int count = Math.min(frames.size(), VmTraceback.MAX_FRAMES);
        long[] offsets = new long[count];
        int[] lines = new int[count];
        int[] columns = new int[count];
        boolean[] synthetics = new boolean[count];
        for (int index = 0; index < count; index++) {
            VmFrame frame = frames.get(index);
            long offset = sourceOffset(frame);
            offsets[index] = offset;
            Optional<dev.powerup.runtime.pbc.SourceMapEntry> entry =
                    sourceMapFor(frame.moduleView()).flatMap(map -> map.lookup(frame.function().id(), offset));
            lines[index] = entry.map(value -> value.span().startLine()).orElse(-1);
            columns[index] = entry.map(value -> value.span().startColumn()).orElse(-1);
            synthetics[index] = entry.map(value -> value.span().synthetic()).orElse(false);
        }
        List<VmTraceFrame> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            VmFrame frame = frames.get(index);
            long callSiteOffset = -1;
            int callSiteLine = -1;
            int callSiteColumn = -1;
            if (index + 1 < count) {
                callSiteOffset = offsets[index + 1];
                callSiteLine = lines[index + 1];
                callSiteColumn = columns[index + 1];
            }
            result.add(new VmTraceFrame(frame.moduleView().moduleName(), frame.function().name(),
                    frame.function().id(), offsets[index], lines[index], columns[index],
                    callSiteOffset, callSiteLine, callSiteColumn, synthetics[index]));
        }
        return List.copyOf(result);
    }

    private long boundary(VmFrame frame) {
        if (frame.ip() < frame.function().instructionCount()) {
            return frame.function().instruction(frame.ip()).offset();
        }
        return frame.function().metadata().codeOffset() + frame.function().metadata().codeLength();
    }

    void reconcileNormal(VmFrame frame, VmInstruction instruction, int nextIndex) {
        while (true) {
            VmExceptionRegion region = frame.peekExceptionRegion();
            if (region == null) {
                return;
            }
            long boundary = boundary(frame);
            if (region.state() == VmExceptionRegion.State.FINALLY_RUNNING) {
                if (boundary >= region.record().handlerOffset() && boundary < region.record().cleanupOffset()) {
                    return;
                }
                removeExceptionRegion(frame, region);
                continue;
            }
            if (contains(region.record(), boundary)) {
                return;
            }
            if (region.record().kind() == 0) {
                popExceptionRegion(frame);
                continue;
            }
            long protectedEnd = region.record().protectedStart() + region.record().protectedLength();
            boolean normal;
            if (boundary == region.record().handlerOffset()) {
                normal = true;
            } else if (boundary != protectedEnd) {
                normal = false;
            } else if (instruction == null) {
                normal = true;
            } else {
                normal = frame.ip() == nextIndex;
            }
            if (normal) {
                enterFinally(frame, region, VmExceptionRegion.Pending.NORMAL, null, null, -1);
            } else {
                enterFinally(frame, region, VmExceptionRegion.Pending.JUMP, null, null, frame.ip());
            }
            return;
        }
    }

    private void endFinally(VmFrame frame) {
        VmExceptionRegion region = frame.peekExceptionRegion();
        if (region == null || region.state() != VmExceptionRegion.State.FINALLY_RUNNING) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "END_FINALLY has no active finally region");
        }
        VmExceptionRegion.Pending pending = region.pending();
        GuestExceptionValue exception = region.pendingException();
        VmExceptionOrigin origin = region.pendingOrigin();
        Value returnValue = region.pendingReturn();
        int target = region.pendingTarget();
        popExceptionRegion(frame);
        exceptionTransition = true;
        switch (pending) {
            case NORMAL -> {
                frame.ip(frame.function().indexAtOffset(region.record().cleanupOffset()));
                reconcileNormal(frame, null, -1);
            }
            case EXCEPTION -> {
                if (exception == null && cancellationException == null) {
                    throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                            "Pending exception is missing");
                }
                dispatchException(cancellationException != null ? cancellationException : exception,
                        origin != null ? origin : origin(frame));
            }
            case RETURN -> returnWithValue(frame, returnValue);
            case JUMP -> resumeJump(frame, target);
            default -> throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Finally region has no pending action");
        }
    }

    private void resumeJump(VmFrame frame, int target) {
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        if (target < 0 || target >= frame.function().instructionCount()) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Pending jump target is outside the function");
        }
        while (true) {
            ArrayList<VmExceptionRegion> regions = new ArrayList<>(frame.exceptionRegions());
            boolean changed = false;
            for (int index = regions.size() - 1; index >= 0; index--) {
                VmExceptionRegion region = regions.get(index);
                long targetOffset = frame.function().instruction(target).offset();
                if (region.state() == VmExceptionRegion.State.FINALLY_RUNNING) {
                    if (targetOffset >= region.record().handlerOffset()
                            && targetOffset < region.record().cleanupOffset()) {
                        frame.ip(target);
                        return;
                    }
                    removeExceptionRegion(frame, region);
                    changed = true;
                    break;
                }
                if (!contains(region.record(), targetOffset)) {
                    if (region.record().kind() == 1) {
                        enterFinally(frame, region, VmExceptionRegion.Pending.JUMP, null, null, target);
                        return;
                    }
                    removeExceptionRegion(frame, region);
                    changed = true;
                    break;
                }
                frame.ip(target);
                return;
            }
            if (!changed) {
                frame.ip(target);
                return;
            }
        }
    }

    private GuestExceptionType guestExceptionType(VmFailure failure) {
        if (failure.status() != VmExecutionStatus.FAILED || !failure.guestCatchable()) {
            return null;
        }
        return switch (failure.diagnostic().code()) {
            case "RUNTIME_ERROR" -> GuestExceptionType.RUNTIME_ERROR;
            case "TYPE_ERROR" -> GuestExceptionType.TYPE_ERROR;
            case "VALUE_ERROR" -> GuestExceptionType.VALUE_ERROR;
            case "NAME_ERROR" -> GuestExceptionType.NAME_ERROR;
            case "UNBOUND_LOCAL_ERROR" -> GuestExceptionType.UNBOUND_LOCAL_ERROR;
            case "ZERO_DIVISION_ERROR" -> GuestExceptionType.ZERO_DIVISION_ERROR;
            case "OVERFLOW_ERROR" -> GuestExceptionType.OVERFLOW_ERROR;
            case "INDEX_ERROR" -> GuestExceptionType.INDEX_ERROR;
            case "KEY_ERROR" -> GuestExceptionType.KEY_ERROR;
            case "ATTRIBUTE_ERROR" -> GuestExceptionType.ATTRIBUTE_ERROR;
            case "IMPORT_ERROR" -> GuestExceptionType.IMPORT_ERROR;
            case "PERMISSION_ERROR" -> GuestExceptionType.PERMISSION_ERROR;
            case "RECURSION_ERROR" -> GuestExceptionType.RECURSION_ERROR;
            case "GENERATOR_LIMIT_EXCEEDED" -> GuestExceptionType.RUNTIME_ERROR;
            case "STOP_ITERATION" -> GuestExceptionType.STOP_ITERATION;
            default -> null;
        };
    }

    private GuestExceptionValue runtimeException(RuntimeError error) {
        GuestExceptionType type;
        if (error instanceof TypeError) {
            type = GuestExceptionType.TYPE_ERROR;
        } else if (error instanceof ValueError) {
            type = GuestExceptionType.VALUE_ERROR;
        } else if (error instanceof IndexError) {
            type = GuestExceptionType.INDEX_ERROR;
        } else if (error instanceof KeyError) {
            type = GuestExceptionType.KEY_ERROR;
        } else if (error instanceof OverflowError) {
            type = GuestExceptionType.OVERFLOW_ERROR;
        } else if (error instanceof StopIteration) {
            type = GuestExceptionType.STOP_ITERATION;
        } else {
            type = GuestExceptionType.RUNTIME_ERROR;
        }
        String message = error.getMessage() == null || error.getMessage().isBlank()
                ? type.languageName() : error.getMessage();
        return runtime.guestException(type, message);
    }

    private VmExecutionResult guestFailure(UnhandledGuestException signal) {
        GuestExceptionValue exception = signal.exception();
        String message = exception.message().isBlank() ? exception.type().languageName() : exception.message();
        VmExceptionOrigin origin = signal.origin();
        VmDiagnostic diagnostic = origin == null
                ? diagnostic(VmExecutionStatus.FAILED, exception.type().diagnosticCode(), message)
                : new VmDiagnostic(exception.type().diagnosticCode(), message, origin.functionId(), origin.offset());
        return VmExecutionResult.failure(VmExecutionStatus.FAILED, diagnostic, snapshotGlobals(),
                buildTraceback(exception, signal.frames(), 0));
    }

    private void trackExceptionFrames(GuestExceptionValue exception, List<VmTraceFrame> frames) {
        if (exceptionFrames.size() >= VmTraceback.MAX_TRACKED_EXCEPTIONS) {
            return;
        }
        int totalFrames = 0;
        for (List<VmTraceFrame> tracked : exceptionFrames.values()) {
            totalFrames += tracked.size();
        }
        if (totalFrames + frames.size() > VmTraceback.MAX_TOTAL_FRAMES) {
            return;
        }
        exceptionFrames.put(exception, List.copyOf(frames));
    }

    VmTraceback buildTraceback(GuestExceptionValue exception, List<VmTraceFrame> frames,
                               int depth) {
        return buildTraceback(exception, frames, depth,
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
    }

    private VmTraceback buildTraceback(GuestExceptionValue exception, List<VmTraceFrame> frames,
                                       int depth, Set<GuestExceptionValue> visiting) {
        String message = exception.message().isBlank() ? exception.type().languageName()
                : exception.message();
        if (depth >= VmTraceback.MAX_CONTEXT_DEPTH || !visiting.add(exception)) {
            // Depth and identity-cycle guards keep malformed or cyclic context chains bounded.
            return new VmTraceback(exception.type().languageName(), message, List.of(), null);
        }
        List<VmTraceFrame> actualFrames = exceptionFrames.getOrDefault(exception, frames);
        VmTraceback context = null;
        if (exception.context().isPresent()) {
            context = buildTraceback(exception.context().orElseThrow(), List.of(), depth + 1,
                    visiting);
        }
        visiting.remove(exception);
        return new VmTraceback(exception.type().languageName(), message, actualFrames, context);
    }

    private Value constant(VmFrame frame, int index) {
        VmModuleState state = moduleStateFor(frame.moduleView());
        Value[] moduleConstants = state.constants();
        boolean[] moduleConstantLoaded = state.constantLoaded();
        if (index < 0 || index >= moduleConstants.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Constant-pool index is invalid");
        }
        if (moduleConstantLoaded[index]) {
            return moduleConstants[index];
        }
        PbcModule.Constant constant = state.view().module().constants().get(index);
        Value value = switch (constant.kind()) {
            case 0 -> runtime.none();
            case 1 -> runtime.bool(constant.booleanValue());
            case 2 -> runtime.integer(constant.integerValue());
            case 3 -> runtime.floating(Double.longBitsToDouble(constant.floatBits()));
            case 4 -> runtime.string(decodeString(constant));
            default -> throw failure(VmExecutionStatus.FAILED, "CONSTANT_INVALID", "Invalid constant kind");
        };
        moduleConstants[index] = value;
        moduleConstantLoaded[index] = true;
        return value;
    }

    private String decodeString(PbcModule.Constant constant) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(constant.stringValue().utf8())).toString();
        } catch (CharacterCodingException exception) {
            throw failure(VmExecutionStatus.FAILED, "CONSTANT_INVALID", "String constant is not valid UTF-8");
        }
    }

    private Value getItem(Value container, Value key) {
        if (container instanceof ListValue list) {
            return list.get(key);
        }
        if (container instanceof DictValue dictionary) {
            return dictionary.get(key);
        }
        throw new TypeError("Value is not subscriptable: " + container.kind());
    }

    private Value getSlice(Value container, Value start, Value stop, Value step) {
        Long startVal = asSliceIndex(start);
        Long stopVal = asSliceIndex(stop);
        Long stepVal = asSliceIndex(step);
        if (stepVal != null && stepVal == 0) {
            throw new ValueError("Slice step cannot be zero");
        }
        if (container instanceof ListValue list) {
            return sliceList(list, startVal, stopVal, stepVal);
        }
        if (container instanceof dev.powerup.runtime.StringValue string) {
            return sliceString(string, startVal, stopVal, stepVal);
        }
        throw new TypeError("Value is not sliceable: " + container.kind());
    }

    private static Long asSliceIndex(Value value) {
        if (value instanceof dev.powerup.runtime.NoneValue) {
            return null;
        }
        if (value instanceof IntValue iv) {
            return iv.value();
        }
        throw new TypeError("Slice indices must be integers or None");
    }

    private ListValue sliceList(ListValue list, Long start, Long stop, Long step) {
        long n = list.size();
        long actualStep = step != null ? step : 1;
        long actualStart;
        long actualStop;
        
        if (actualStep > 0) {
            actualStart = start != null ? normalizeSliceIndex(start, n) : 0;
            actualStop = stop != null ? normalizeSliceIndex(stop, n) : n;
        } else {
            actualStart = start != null ? normalizeSliceIndex(start, n) : n - 1;
            actualStop = stop != null ? normalizeSliceIndex(stop, n) : -1;
        }
        
        List<Value> result = new ArrayList<>();
        if (actualStep > 0) {
            for (long i = actualStart; i < actualStop; i += actualStep) {
                if (i >= 0 && i < n) {
                    result.add(list.get(i));
                }
            }
        } else {
            for (long i = actualStart; i > actualStop; i += actualStep) {
                if (i >= 0 && i < n) {
                    result.add(list.get(i));
                }
            }
        }
        return runtime.list(result.toArray(new Value[0]));
    }

    private dev.powerup.runtime.StringValue sliceString(dev.powerup.runtime.StringValue string,
            Long start, Long stop, Long step) {
        String s = string.value();
        long n = s.length();
        long actualStep = step != null ? step : 1;
        long actualStart;
        long actualStop;
        
        if (actualStep > 0) {
            actualStart = start != null ? normalizeSliceIndex(start, n) : 0;
            actualStop = stop != null ? normalizeSliceIndex(stop, n) : n;
        } else {
            actualStart = start != null ? normalizeSliceIndex(start, n) : n - 1;
            actualStop = stop != null ? normalizeSliceIndex(stop, n) : -1;
        }
        
        StringBuilder sb = new StringBuilder();
        if (actualStep > 0) {
            for (long i = actualStart; i < actualStop; i += actualStep) {
                if (i >= 0 && i < n) {
                    sb.append(s.charAt((int) i));
                }
            }
        } else {
            for (long i = actualStart; i > actualStop; i += actualStep) {
                if (i >= 0 && i < n) {
                    sb.append(s.charAt((int) i));
                }
            }
        }
        return runtime.string(sb.toString());
    }

    /**
     * Executes UNPACK_SEQUENCE. Pops the RHS value from the stack, iterates it,
     * extracts values according to the pattern encoded in the operand, and
     * pushes all extracted values onto the stack in target order.
     *
     * Operand encoding (U32):
     *   Low 16 bits:  K = number of targets (1..65535)
     *   High 16 bits: star position (0xFFFF = no star, otherwise 0..K-1)
     *
     * Atomicity: values are only pushed onto the stack after ALL extraction
     * and validation succeeds. If any check fails, a ValueError is thrown
     * and no values are pushed, so subsequent STORE instructions never run.
     */
    private void unpackSequence(Value rhs, int operand, OperandStack stack) {
        int count = operand & 0xFFFF;
        int starPos = (operand >>> 16) & 0xFFFF;
        boolean hasStar = starPos != 0xFFFF;

        if (count < 1) {
            throw new ValueError("Unpacking pattern must have at least one target");
        }
        if (hasStar && starPos >= count) {
            throw new ValueError("Starred target position out of range");
        }

        IteratorValue iterator;
        try {
            iterator = runtime.iterator(rhs);
        } catch (TypeError e) {
            throw new TypeError("Value is not iterable for unpacking: " + e.getMessage());
        }

        List<Value> extracted = new ArrayList<>(count);
        if (!hasStar) {
            for (int i = 0; i < count; i++) {
                extracted.add(requiredUnpackValue(iterator, "Not enough values to unpack (expected " + count + ")"));
            }
            if (iterator.hasNext()) {
                throw new ValueError("Too many values to unpack (expected " + count + ")");
            }
        } else {
            extracted.addAll(readStarredValues(iterator, starPos, count - starPos - 1, count - 1));
        }
        pushUnpackedValues(extracted, stack);
    }

    private void unpackNestedSequence(Value rhs, int patternIndex, OperandStack stack) {
        if (patternIndex < 0 || patternIndex >= unpackPatterns.size()) {
            throw new ValueError("Invalid nested unpacking pattern");
        }
        List<Value> extracted = extractUnpackPattern(unpackPatterns.get(patternIndex), rhs);
        pushUnpackedValues(extracted, stack);
    }

    private List<Value> extractUnpackPattern(UnpackPattern pattern, Value rhs) {
        IteratorValue iterator;
        try {
            iterator = runtime.iterator(rhs);
        } catch (TypeError e) {
            throw new TypeError("Value is not iterable for unpacking: " + e.getMessage());
        }
        List<UnpackPattern.Element> elements = pattern.elements();
        int count = elements.size();
        int starPos = -1;
        for (int index = 0; index < count; index++) {
            if (elements.get(index).starred()) {
                if (starPos >= 0) {
                    throw new ValueError("Multiple starred targets are not allowed in unpacking");
                }
                starPos = index;
            }
        }

        List<Value> values = new ArrayList<>(count);
        if (starPos < 0) {
            for (int index = 0; index < count; index++) {
                values.add(requiredUnpackValue(iterator, "Not enough values to unpack (expected " + count + ")"));
            }
            if (iterator.hasNext()) {
                throw new ValueError("Too many values to unpack (expected " + count + ")");
            }
        } else {
            values.addAll(readStarredValues(iterator, starPos, count - starPos - 1, count - 1));
        }

        List<Value> extracted = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            UnpackPattern.Element element = elements.get(index);
            Value value = values.get(index);
            if (element.kind() == UnpackPattern.Kind.NAME) {
                extracted.add(value);
            } else {
                int childIndex = (int) element.patternIndex();
                if (childIndex < 0 || childIndex >= unpackPatterns.size()) {
                    throw new ValueError("Invalid nested unpacking pattern reference");
                }
                extracted.addAll(extractUnpackPattern(unpackPatterns.get(childIndex), value));
            }
        }
        return extracted;
    }

    private List<Value> readStarredValues(IteratorValue iterator, int beforeCount, int afterCount, int minCount) {
        List<Value> values = new ArrayList<>(beforeCount + afterCount + 1);
        for (int index = 0; index < beforeCount; index++) {
            values.add(requiredUnpackValue(iterator,
                    "Not enough values to unpack (expected at least " + minCount + ")"));
        }
        ListValue starCapture = runtime.list();
        ArrayDeque<Value> tail = new ArrayDeque<>();
        while (iterator.hasNext()) {
            Value value;
            try {
                value = nextUnpackValue(iterator);
            } catch (StopIteration e) {
                break;
            }
            if (afterCount == 0) {
                starCapture.add(value);
            } else {
                if (tail.size() == afterCount) {
                    starCapture.add(tail.removeFirst());
                }
                tail.addLast(value);
            }
        }
        if (tail.size() < afterCount) {
            throw new ValueError("Not enough values to unpack (expected at least " + minCount + ")");
        }
        values.add(starCapture);
        values.addAll(tail);
        return values;
    }

    private Value requiredUnpackValue(IteratorValue iterator, String message) {
        if (!iterator.hasNext()) {
            throw new ValueError(message);
        }
        try {
            return nextUnpackValue(iterator);
        } catch (StopIteration e) {
            throw new ValueError(message);
        }
    }

    private Value nextUnpackValue(IteratorValue iterator) {
        consumedInstructionsIncrement();
        return iterator.next();
    }

    private void pushUnpackedValues(List<Value> extracted, OperandStack stack) {
        stack.checkPushCapacity(extracted.size());
        for (int index = extracted.size() - 1; index >= 0; index--) {
            stack.push(extracted.get(index));
        }
    }

    private void consumedInstructionsIncrement() {
        executedInstructions++;
        if (executedInstructions >= profile.maxInstructions()) {
            throw failure(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, "INSTRUCTION_LIMIT_EXCEEDED",
                    "Executed instruction budget is exhausted");
        }
    }
    private static long normalizeSliceIndex(long index, long length) {
        if (index < 0) {
            index += length;
        }
        if (index < 0) index = 0;
        if (index > length) index = length;
        return index;
    }

    private void setItem(Value container, Value key, Value value) {
        if (container instanceof ListValue list) {
            list.set(key, value);
            return;
        }
        if (container instanceof DictValue dictionary) {
            dictionary.put(key, value);
            return;
        }
        throw new TypeError("Value does not support item assignment: " + container.kind());
    }

    private VmGlobal[] createGlobals() {
        PbcModule.Function moduleFunction = moduleView.function(0).metadata();
        int count = moduleFunction.globalSlots().size();
        accounting.checkAllocation((long) count * (ResourceAccounting.REFERENCE_BYTES + 1));
        VmGlobal[] result = new VmGlobal[count];
        for (int index = 0; index < count; index++) {
            PbcModule.GlobalSlot slot = moduleFunction.globalSlots().get(index);
            result[index] = new VmGlobal(moduleView.name(slot.nameIndex()), (slot.flags() & 1) != 0,
                    (slot.flags() & 2) != 0);
        }
        return result;
    }

    private Value loadGlobal(VmFrame frame, int slot) {
        VmModuleState state = moduleStateFor(frame.moduleView());
        VmGlobal[] moduleGlobals = state.globals();
        if (slot < 0 || slot >= moduleGlobals.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Global slot is invalid");
        }
        VmGlobal global = moduleGlobals[slot];
        if (global.value == null) {
            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Global '" + global.name + "' is not initialized");
        }
        return global.value;
    }

    private void storeGlobal(VmFrame frame, int slot, Value value) {
        VmModuleState state = moduleStateFor(frame.moduleView());
        VmGlobal[] moduleGlobals = state.globals();
        if (slot < 0 || slot >= moduleGlobals.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Global slot is invalid");
        }
        VmGlobal global = moduleGlobals[slot];
        if (!global.declared) {
            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                    "Cannot assign to synthetic global '" + global.name + "'");
        }
        dev.powerup.language.types.TypeDescriptor expectedType = globalTypeMetadata.get(slot);
        if (expectedType != null && !expectedType.isUnknown()) {
            dev.powerup.language.types.TypeDescriptor actual = valueToTypeDescriptor(value);
            if (!actual.isUnknown() && !expectedType.isAssignableFrom(actual)) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Cannot assign " + actual.displayName() + " to global '" + global.name
                                + "' of type " + expectedType.displayName());
            }
        }
        global.value = value;
    }

    private void loadTypeMetadata(PbcModule module) {
        byte[] typePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_TYPES);
        if (typePayload == null) {
            functionTypeMetadata = Map.of();
        } else {
            try {
                List<dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes> records =
                        dev.powerup.runtime.pbc.TypeMetadata.decode(typePayload, module.names());
                Map<Integer, dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes> map = new HashMap<>();
                for (dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes record : records) {
                    map.put(record.functionId(), record);
                }
                functionTypeMetadata = Map.copyOf(map);
            } catch (RuntimeException error) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_METADATA_INVALID",
                        "Invalid type metadata: " + error.getMessage());
            }
        }
        byte[] globalTypePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_GLOBAL_TYPES);
        if (globalTypePayload == null) {
            globalTypeMetadata = Map.of();
        } else {
            try {
                globalTypeMetadata = dev.powerup.runtime.pbc.GlobalTypeMetadata.decode(
                        globalTypePayload, module.names());
            } catch (RuntimeException error) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_METADATA_INVALID",
                        "Invalid global type metadata: " + error.getMessage());
            }
        }
        byte[] fieldTypePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_FIELD_TYPES);
        if (fieldTypePayload == null) {
            fieldTypeMetadata = Map.of();
        } else {
            try {
                fieldTypeMetadata = dev.powerup.runtime.pbc.FieldTypeMetadata.decode(
                        fieldTypePayload, module.names());
            } catch (RuntimeException error) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_METADATA_INVALID",
                        "Invalid field type metadata: " + error.getMessage());
            }
        }
        byte[] localTypePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_LOCAL_TYPES);
        if (localTypePayload == null) {
            localTypeMetadata = Map.of();
            return;
        }
        try {
            localTypeMetadata = dev.powerup.runtime.pbc.LocalTypeMetadata.decode(
                    localTypePayload, module.names());
        } catch (RuntimeException error) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_METADATA_INVALID",
                    "Invalid local type metadata: " + error.getMessage());
        }
    }

    private VmModuleState moduleStateFor(VmModuleView view) {
        VmModuleState state = moduleStates.get(view);
        if (state == null) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Module state is not registered for the current frame's module");
        }
        return state;
    }

    private Value loadBuiltin(VmFrame frame, int slot) {
        VmModuleView view = frame.moduleView();
        PbcModule.Function moduleFunction = view.function(0).metadata();
        if (slot < 0 || slot >= moduleFunction.builtinSlots().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Built-in slot is invalid");
        }
        String name = view.name(moduleFunction.builtinSlots().get(slot).nameIndex());
        if (name.equals("powerup")) {
            if (deviceBridge == null) {
                throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                        "ATTRIBUTE_CAPABILITY_UNAVAILABLE", "No device capability adapter is available for attributes");
            }
            accounting.checkAllocation(VmModuleValue.BYTES);
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            accounting.objectAllocated(VmModuleValue.BYTES);
            VmModuleValue module = null;
            try {
                module = new VmModuleValue("powerup", identity);
                heap.registerAllocated(module, VmModuleValue.BYTES, true, null);
            } catch (RuntimeException | Error error) {
                if (module != null) {
                    heap.unregister(module);
                }
                accounting.objectReleased(VmModuleValue.BYTES);
                throw error;
            }
            return module;
        }
        if (!VmBuiltin.SUPPORTED.contains(name)) {
            throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE, "UNSUPPORTED_BUILTIN",
                    "Built-in is not implemented: " + name);
        }
        VmBuiltin builtin = builtinCache.get(name);
        if (builtin == null) {
            accounting.checkAllocation(VmBuiltin.BYTES);
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            accounting.objectAllocated(VmBuiltin.BYTES);
            try {
                builtin = new VmBuiltin(name, identity);
                heap.registerAllocated(builtin, VmBuiltin.BYTES, true, null);
                builtinCache.put(name, builtin);
            } catch (RuntimeException | Error error) {
                if (builtin != null) {
                    heap.unregister(builtin);
                }
                accounting.objectReleased(VmBuiltin.BYTES);
                throw error;
            }
        }
        return builtin;
    }

    private void makeClosure(int functionId, VmFrame frame) {
        VmModuleView definingModule = frame.moduleView();
        if (functionId <= 0 || functionId >= definingModule.functions().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Function identifier is invalid");
        }
        VmFunction function = definingModule.function(functionId);
        int defaultCount = definingModule.signature(functionId).defaultCount();
        OperandStack stack = frame.stack();
        if (defaultCount > stack.size()) {
            throw failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW", "Operand stack underflow");
        }
        List<Value> stackValues = stack.values();
        Value[] defaults = new Value[defaultCount];
        int firstDefault = stackValues.size() - defaultCount;
        for (int index = 0; index < defaultCount; index++) {
            defaults[index] = stackValues.get(firstDefault + index);
        }
        VmClassValue classContext = frame.classContext();
        long closureBytes = VmClosure.BYTES + (long) (defaultCount + (classContext == null ? 0 : 1))
                * ResourceAccounting.REFERENCE_BYTES;
        accounting.checkAllocation(closureBytes);
        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
        accounting.objectAllocated(closureBytes);
        VmClosure closure = null;
        try {
            VmCaptureEnvironment environment = definingModule.classForFunction(functionId) != null
                    ? frame.ownEnvironment() : captureEnvironment(definingModule, functionId, frame.ownEnvironment());
            closure = new VmClosure(functionId, function.name(), identity, environment, definingModule,
                    List.of(defaults), classContext, false);
            heap.registerAllocated(closure, closureBytes, true, closure::collectReferences);
            stack.replaceDefaultsWithValue(defaultCount, closure);
        } catch (RuntimeException | Error error) {
            if (closure != null) {
                heap.unregister(closure);
            }
            accounting.objectReleased(closureBytes);
            throw error;
        }
    }

    private VmCaptureEnvironment captureEnvironment(VmModuleView definingView, int targetFunction,
            VmCaptureEnvironment fullEnvironment) {
        VmModuleState definingState = moduleStates.get(definingView);
        Map<Integer, Set<CaptureKey>> moduleCaptures = definingState == null ? Map.of()
                : definingState.requiredCaptures();
        Set<CaptureKey> required = moduleCaptures.getOrDefault(targetFunction, Set.of());
        if (required.isEmpty()) {
            return VmCaptureEnvironment.empty();
        }
        Map<Integer, Set<Integer>> cellsByFunction = new HashMap<>();
        int maximumDepth = 0;
        for (CaptureKey key : required) {
            int depth = environmentDepth(fullEnvironment, key.functionId());
            if (depth < 0) {
                throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                        "Capture metadata is missing from the defining environment");
            }
            maximumDepth = Math.max(maximumDepth, depth);
            cellsByFunction.computeIfAbsent(key.functionId(), ignored -> new HashSet<>()).add(key.cellSlot());
        }
        return filterEnvironment(fullEnvironment, cellsByFunction, 0, maximumDepth);
    }

    private int environmentDepth(VmCaptureEnvironment environment, int functionId) {
        int depth = 0;
        VmCaptureEnvironment current = environment;
        while (current != null) {
            if (current.functionId() == functionId) {
                return depth;
            }
            current = current.parent();
            depth++;
        }
        return -1;
    }

    private VmCaptureEnvironment filterEnvironment(VmCaptureEnvironment environment,
            Map<Integer, Set<Integer>> cellsByFunction, int depth, int maximumDepth) {
        if (environment == null || depth > maximumDepth) {
            return null;
        }
        Map<Integer, VmCell> retained = new HashMap<>();
        Set<Integer> slots = cellsByFunction.get(environment.functionId());
        if (slots != null) {
            for (int slot : slots) {
                VmCell cell = environment.cells().get(slot);
                if (cell == null) {
                    throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                            "Required capture cell is missing");
                }
                retained.put(slot, cell);
            }
        }
        VmCaptureEnvironment parent = null;
        VmCaptureEnvironment result = null;
        boolean resultAllocated = false;
        try {
            parent = filterEnvironment(environment.parent(), cellsByFunction, depth + 1, maximumDepth);
            if (retained.isEmpty() && parent == null) {
                return null;
            }
            accounting.checkAllocation(VmCaptureEnvironment.BYTES);
            result = new VmCaptureEnvironment(environment.functionId(), retained, parent);
            accounting.objectAllocated(VmCaptureEnvironment.BYTES);
            resultAllocated = true;
            heap.registerAllocated(result, VmCaptureEnvironment.BYTES, false, result::collectReferences);
            return result;
        } catch (RuntimeException | Error error) {
            if (resultAllocated) {
                heap.unregister(result);
                accounting.objectReleased(VmCaptureEnvironment.BYTES);
            }
            releaseCaptureEnvironmentChain(parent);
            throw error;
        }
    }

    private void releaseCaptureEnvironmentChain(VmCaptureEnvironment environment) {
        VmCaptureEnvironment current = environment;
        while (current != null) {
            VmCaptureEnvironment parent = current.parent();
            heap.unregister(current);
            accounting.objectReleased(VmCaptureEnvironment.BYTES);
            current = parent;
        }
    }

    private static Map<Integer, Set<CaptureKey>> computeRequiredCaptures(VmModuleView moduleView) {
        Map<Integer, Set<CaptureKey>> result = new HashMap<>();
        for (int functionId = 1; functionId < moduleView.functions().size(); functionId++) {
            VmFunction function = moduleView.function(functionId);
            for (PbcModule.FreeVariable free : function.metadata().freeVariables()) {
                int declaring = declaringFunction(moduleView, functionId, (int) free.depth());
                int current = functionId;
                while (current != declaring && current > 0) {
                    result.computeIfAbsent(current, ignored -> new HashSet<>())
                            .add(new CaptureKey(declaring, (int) free.cellSlot()));
                    current = captureParent(moduleView, current);
                }
                if (current != declaring) {
                    throw new IllegalArgumentException("Invalid capture declaring function");
                }
            }
        }
        return result;
    }

    private static int declaringFunction(VmModuleView moduleView, int functionId, int depth) {
        int current = functionId;
        for (int step = 0; step < depth; step++) {
            if (current <= 0 || current >= moduleView.functions().size()) {
                return -1;
            }
            current = captureParent(moduleView, current);
        }
        return current;
    }

    private static int captureParent(VmModuleView moduleView, int functionId) {
        if (functionId <= 0 || functionId >= moduleView.functions().size()) {
            return -1;
        }
        int parent = moduleView.function(functionId).metadata().parentFunctionId();
        if (parent > 0 && parent < moduleView.functions().size() && isClassFunction(moduleView, parent)) {
            return moduleView.function(parent).metadata().parentFunctionId();
        }
        return parent;
    }

    private static boolean isClassFunction(VmModuleView moduleView, int functionId) {
        for (PbcModule.ClassRecord classRecord : moduleView.module().classes()) {
            if (classRecord != null && classRecord.classFunctionId() == functionId) {
                return true;
            }
        }
        return false;
    }

    private void call(VmFrame caller, int argumentCount) {
        long maximum = Math.min(profile.maxCallArguments(), profile.verificationProfile().limits().maxCallArguments());
        if (argumentCount > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        Value[] arguments = new Value[argumentCount];
        for (int index = argumentCount - 1; index >= 0; index--) {
            arguments[index] = caller.stack().pop();
        }
        Value callable = caller.stack().pop();
        invokeCallable(caller, callable, VmCallArguments.positional(List.of(arguments)));
    }

    private void callV2(VmFrame caller, long descriptorIndex) {
        VmModuleView callingModule = caller.moduleView();
        if (descriptorIndex < 0 || descriptorIndex >= callingModule.module().callDescriptors().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Call descriptor index is invalid");
        }
        PbcModule.CallDescriptor descriptor = callingModule.callDescriptor((int) descriptorIndex);
        long slotCount = (long) descriptor.positionalCount() + descriptor.keywordCount()
                + (descriptor.expandPositional() ? 1 : 0) + (descriptor.expandKeyword() ? 1 : 0);
        long maximum = Math.min(profile.maxCallArguments(), profile.verificationProfile().limits().maxCallArguments());
        if (slotCount > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        if (slotCount + 1 > caller.stack().size() || slotCount >= Integer.MAX_VALUE) {
            throw failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW", "Operand stack underflow");
        }
        Value[] slots = new Value[(int) slotCount + 1];
        for (int index = slots.length - 1; index >= 0; index--) {
            slots[index] = caller.stack().pop();
        }
        int cursor = 1;
        List<Value> positional = new ArrayList<>(descriptor.positionalCount());
        for (int index = 0; index < descriptor.positionalCount(); index++) {
            positional.add(slots[cursor++]);
        }
        ListValue positionalExpansion = null;
        if (descriptor.expandPositional()) {
            if (!(slots[cursor] instanceof ListValue value)) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Positional expansion requires a list");
            }
            positionalExpansion = value;
            cursor++;
        }
        List<VmCallArguments.Keyword> keywords = new ArrayList<>(descriptor.keywordCount());
        for (int index = 0; index < descriptor.keywordCount(); index++) {
            String name = callingModule.name(descriptor.keywordNameIndexes().get(index));
            keywords.add(new VmCallArguments.Keyword(name, slots[cursor++]));
        }
        DictValue keywordExpansion = null;
        if (descriptor.expandKeyword()) {
            if (!(slots[cursor] instanceof DictValue value)) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Keyword expansion requires a dictionary");
            }
            keywordExpansion = value;
            cursor++;
        }
        if (cursor != slots.length) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Call descriptor layout is inconsistent");
        }
        if (positionalExpansion != null) {
            checkExpansionSize(positionalExpansion.size(), maximum);
        }
        if (keywordExpansion != null) {
            checkExpansionSize(keywordExpansion.size(), maximum);
        }
        long normalizedCount = (long) positional.size() + keywords.size()
                + (positionalExpansion == null ? 0 : positionalExpansion.size())
                + (keywordExpansion == null ? 0 : keywordExpansion.size());
        if (normalizedCount > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        if (positionalExpansion != null) {
            positional.addAll(positionalExpansion.elements());
        }
        if (keywordExpansion != null) {
            for (dev.powerup.runtime.DictionaryEntry entry : keywordExpansion.entries()) {
                if (!(entry.key() instanceof dev.powerup.runtime.StringValue string)) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                            "Keyword expansion keys must be strings");
                }
                keywords.add(new VmCallArguments.Keyword(string.value(), entry.value()));
            }
        }
        invokeCallable(caller, slots[0], VmCallArguments.of(positional, keywords));
    }

    private void checkExpansionSize(int size, long maximum) {
        if (size > maximum || size > profile.maxCollectionElements()) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Expanded argument collection limit exceeded");
        }
    }

    private void validateArgumentTypes(int functionId, List<Value> bound) {
        dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes typeInfo = functionTypeMetadata.get(functionId);
        if (typeInfo == null || !typeInfo.hasAnnotations()) {
            return;
        }
        List<dev.powerup.language.types.TypeDescriptor> paramTypes = typeInfo.parameterTypes();
        int count = Math.min(paramTypes.size(), bound.size());
        for (int i = 0; i < count; i++) {
            dev.powerup.language.types.TypeDescriptor expected = paramTypes.get(i);
            if (expected.isUnknown()) {
                continue;
            }
            dev.powerup.language.types.TypeDescriptor actual = valueToTypeDescriptor(bound.get(i));
            if (!expected.isAssignableFrom(actual)) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Argument " + i + " expects " + expected.displayName() + " but got "
                                + actual.displayName());
            }
        }
    }

    private void validateReturnType(int functionId, Value result) {
        dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes typeInfo = functionTypeMetadata.get(functionId);
        if (typeInfo == null || !typeInfo.hasAnnotations()) {
            return;
        }
        dev.powerup.language.types.TypeDescriptor expected = typeInfo.returnType();
        if (expected.isUnknown()) {
            return;
        }
        dev.powerup.language.types.TypeDescriptor actual = valueToTypeDescriptor(result);
        if (!expected.isAssignableFrom(actual)) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Function returns " + actual.displayName() + " but expected "
                            + expected.displayName());
        }
    }

    private dev.powerup.language.types.TypeDescriptor valueToTypeDescriptor(Value value) {
        if (value == null || value.kind() == ValueKind.NONE) {
            return dev.powerup.language.types.TypeDescriptor.noneType();
        }
        return switch (value.kind()) {
            case INT -> dev.powerup.language.types.TypeDescriptor.intType();
            case FLOAT -> dev.powerup.language.types.TypeDescriptor.floatType();
            case BOOL -> dev.powerup.language.types.TypeDescriptor.boolType();
            case STRING -> dev.powerup.language.types.TypeDescriptor.strType();
            case LIST -> dev.powerup.language.types.TypeDescriptor.listOf(
                    dev.powerup.language.types.TypeDescriptor.unknown());
            case DICT -> dev.powerup.language.types.TypeDescriptor.dictOf(
                    dev.powerup.language.types.TypeDescriptor.unknown(),
                    dev.powerup.language.types.TypeDescriptor.unknown());
            case OBJECT -> {
                if (value instanceof VmObjectValue obj) {
                    VmClassValue cls = obj.classValue();
                    String className = cls.record() != null
                            ? cls.moduleView().name(cls.record().nameIndex())
                            : "<object>";
                    String moduleName = cls.moduleView().moduleName();
                    if (!moduleName.isEmpty()) {
                        yield new dev.powerup.language.types.TypeDescriptor.ClassRef(
                                className, java.util.Optional.of(moduleName));
                    }
                    yield new dev.powerup.language.types.TypeDescriptor.ClassRef(className);
                }
                yield dev.powerup.language.types.TypeDescriptor.unknown();
            }
            case CLASS -> {
                if (value instanceof VmClassValue cls) {
                    String className = cls.record() != null
                            ? cls.moduleView().name(cls.record().nameIndex())
                            : "<class>";
                    String moduleName = cls.moduleView().moduleName();
                    if (!moduleName.isEmpty()) {
                        yield new dev.powerup.language.types.TypeDescriptor.ClassRef(
                                className, java.util.Optional.of(moduleName));
                    }
                    yield new dev.powerup.language.types.TypeDescriptor.ClassRef(className);
                }
                yield dev.powerup.language.types.TypeDescriptor.unknown();
            }
            default -> dev.powerup.language.types.TypeDescriptor.unknown();
        };
    }

    private void invokeCallable(VmFrame caller, Value callable, VmCallArguments arguments) {
        long maximum = Math.min(profile.maxCallArguments(), profile.verificationProfile().limits().maxCallArguments());
        if (arguments.totalCount() > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        if (callable instanceof VmBuiltin builtin) {
            if (!arguments.keywords().isEmpty()) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Built-in functions do not accept keyword arguments");
            }
            Value result = builtins.call(builtin, arguments.positional());
            if (result != null) {
                caller.stack().push(result);
            }
        } else if (callable instanceof VmNativeFunction nativeFunc) {
            if (!arguments.keywords().isEmpty()) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Native functions do not accept keyword arguments");
            }
            Value result = nativeFunc.invoke(nativeContext(), arguments.positional());
            if (result != null) {
                caller.stack().push(result);
            }
        } else if (callable instanceof VmBoundMethodValue boundMethod) {
            List<Value> positional = new ArrayList<>(arguments.positional().size() + 1);
            positional.add(boundMethod.receiver());
            positional.addAll(arguments.positional());
            invokeClosure(boundMethod.closure(), VmCallArguments.of(positional, arguments.keywords()), false, caller,
                    null, false);
        } else if (callable instanceof VmClassValue classValue) {
            invokeConstructor(caller, classValue, arguments);
        } else if (callable instanceof VmClosure closure) {
            invokeClosure(closure, arguments, false, caller, null, false);
        } else if (callable instanceof VmDeviceFunctionValue functionValue) {
            if (deviceBridge == null) {
                throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                        "ATTRIBUTE_CAPABILITY_UNAVAILABLE",
                        "No device capability adapter is available for attributes");
            }
            if (!arguments.keywords().isEmpty()) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Device functions do not accept keyword arguments");
            }
            VmDeviceResult result = deviceBridge.invoke(functionValue.module(), functionValue.function(),
                    arguments.positional());
            if (deviceBridge.isWaitPending()) {
                deviceBridge.clearWaitPending();
                yieldRequested = true;
            }
            if (result.success()) {
                caller.stack().push(result.value());
            } else if (result.catchable()) {
                GuestExceptionType exceptionType = mapDeviceErrorToGuestException(result.errorCode());
                throw failure(VmExecutionStatus.FAILED, exceptionType.diagnosticCode(), result.errorMessage());
            } else {
                throw failure(VmExecutionStatus.FAILED, result.errorCode(), result.errorMessage());
            }
        } else {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Value is not callable");
        }
    }

    private static GuestExceptionType mapDeviceErrorToGuestException(String code) {
        return switch (code) {
            case "DEVICE_ARGUMENT_COUNT", "DEVICE_ARGUMENT_TYPE", "DEVICE_NEGATIVE_WAIT",
                    "DEVICE_INVALID_ARGUMENT", "DEVICE_ENERGY_TARGET", "DEVICE_NETWORK_TARGET",
                    "DEVICE_WAIT_INVALID" -> GuestExceptionType.TYPE_ERROR;
            case "DEVICE_PAYLOAD_LIMIT", "DEVICE_RESULT_LIMIT" -> GuestExceptionType.VALUE_ERROR;
            case "FILE_INVALID_HANDLE", "FILE_INVALID_POSITION", "FILE_INVALID_PATH", "FILE_INVALID_MODE",
                    "FILE_INVALID_READ_SIZE", "FILE_CONFLICT", "FILE_NOT_FOUND",
                    "FILE_ALREADY_EXISTS", "FILE_NOT_DIRECTORY", "FILE_IS_DIRECTORY", "FILE_DIRECTORY_NOT_EMPTY",
                    "FILE_INVALID_UTF8" -> GuestExceptionType.VALUE_ERROR;
            case "FILE_MODE", "FILE_PERMISSION_DENIED" -> GuestExceptionType.PERMISSION_ERROR;
            default -> GuestExceptionType.RUNTIME_ERROR;
        };
    }

    private void invokeClosure(VmClosure closure, VmCallArguments arguments, boolean requested, VmFrame caller) {
        invokeClosure(closure, arguments, requested, caller, null, false);
    }

    private void invokeClosure(VmClosure closure, VmCallArguments arguments, boolean requested, VmFrame caller,
                               VmObjectValue constructingObject, boolean discardResult) {
        VmModuleView definingModule = closure.moduleView();
        if (!moduleStates.containsKey(definingModule)) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Closure references an unknown module");
        }
        VmFunction function = definingModule.function(closure.functionId());
        long maximum = Math.min(profile.maxCallArguments(), profile.verificationProfile().limits().maxCallArguments());
        if (arguments.totalCount() > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        if (callStack.size() - 1 >= profile.maxCallDepth()) {
            throw failure(VmExecutionStatus.CALL_DEPTH_EXCEEDED, "CALL_DEPTH_EXCEEDED",
                    "VM call-frame depth limit is exhausted");
        }
        int recursionLimit = Math.toIntExact(function.metadata().recursionLimit());
        int active = activeCalls.getOrDefault(function.id(), 0);
        if (active >= recursionLimit) {
            throw failure(VmExecutionStatus.FAILED, "RECURSION_ERROR",
                    "Function recursion limit is exhausted");
        }
        PbcModule.ClassRecord classRecord = definingModule.classForFunction(function.id());
        List<Value> bound;
        if (classRecord != null) {
            if (!arguments.keywords().isEmpty() || arguments.positional().size() != 1) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Class-body invocation requires exactly one base value");
            }
            bound = arguments.positional();
        } else {
            bound = argumentBinder.bind(closure, arguments);
            validateArgumentTypes(closure.functionId(), bound);
        }
        if (classRecord == null && function.async()) {
            VmTask task = asyncRuntime.create(closure, bound);
            if (requested) {
                requestedAsyncTask = task;
                requestedResult = null;
                requestedFrame = null;
                requestedFunctionCompleted = false;
                asyncRuntime.spawn(task);
                asyncRuntime.awaitRequested(task);
            } else if (caller != null) {
                caller.stack().push(task);
            } else {
                requestedResult = task;
            }
            return;
        }
        if (classRecord == null && function.generator()) {
            VmGenerator generator = generators.create(closure, bound);
            if (requested) {
                requestedResult = generator;
                requestedFrame = null;
                requestedFunctionCompleted = true;
            } else if (caller != null) {
                caller.stack().push(generator);
            } else {
                requestedResult = generator;
            }
            return;
        }
        VmFrame frame = createFrame(function, definingModule, closure.environment());
        try {
            if (classRecord != null) {
                frame.stack().push(bound.get(0));
            } else {
                for (int index = 0; index < bound.size(); index++) {
                    frame.bindParameter(index, bound.get(index), bound.size());
                }
            }
            frame.classContext(closure.classContext(), closure.directMethod());
            frame.constructingObject(constructingObject);
            if (constructingObject == null && caller != null) {
                frame.constructionContext(caller.constructionContext());
            }
            frame.discardResult(discardResult);
        } catch (RuntimeException | Error error) {
            frame.close();
            throw error;
        }
        callStack.push(frame);
        activeCallStarted(frame);
        if (requested) {
            requestedFrame = frame;
        }
    }

    private void importModule(VmFrame frame, int requirementIndex) {
        PbcModule module = frame.moduleView().module();
        if (requirementIndex < 0 || requirementIndex >= module.moduleRequirements().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Module requirement index is invalid");
        }
        PbcModule.ModuleRequirement requirement = module.moduleRequirements().get(requirementIndex);
        String moduleName = frame.moduleView().name(requirement.nameIndex());
        NativeModuleProvider nativeProvider = nativeRegistry.get(moduleName);
        if (nativeProvider != null) {
            importNativeModule(frame, nativeProvider);
            return;
        }
        VmModuleState state = resolveModuleState(frame, moduleName);
        if (state.initState() == VmModuleState.InitState.INITIALIZED) {
            frame.stack().push(state.moduleValue());
            return;
        }
        if (state.initState() == VmModuleState.InitState.INITIALIZING) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Circular import detected involving module '" + moduleName + "'");
        }
        if (state.initState() == VmModuleState.InitState.FAILED) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Module '" + moduleName + "' previously failed to initialize: " + state.failureReason());
        }
        state.initState(VmModuleState.InitState.INITIALIZING);
        VmCaptureEnvironment moduleEnv = VmCaptureEnvironment.module();
        heap.registerAllocated(moduleEnv, 0, false, moduleEnv::collectReferences);
        state.environment(moduleEnv);
        VmFrame importedFrame = createFrame(state.view().function(0), state.view(), moduleEnv);
        state.moduleFrame(importedFrame);
        callStack.push(importedFrame);
        activeCallStarted(importedFrame);
    }

    private void importNativeModule(VmFrame frame, NativeModuleProvider provider) {
        String moduleName = provider.moduleName();
        Map<String, Value> exports = nativeModuleExports.get(moduleName);
        if (exports == null) {
            accounting.checkAllocation(VmModuleValue.BYTES);
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            accounting.objectAllocated(VmModuleValue.BYTES);
            VmModuleValue moduleValue = null;
            try {
                moduleValue = new VmModuleValue(moduleName, identity);
                heap.registerAllocated(moduleValue, VmModuleValue.BYTES, true, null);
                exports = provider.createExports(nativeContext());
                // Register the module value so attribute lookup can find it
                nativeModuleValues.put(moduleName, moduleValue);
                nativeModuleExports.put(moduleName, Map.copyOf(exports));
            } catch (RuntimeException | Error error) {
                if (moduleValue != null) {
                    heap.unregister(moduleValue);
                }
                accounting.objectReleased(VmModuleValue.BYTES);
                throw error;
            }
        }
        accounting.checkAllocation(VmModuleValue.BYTES);
        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
        accounting.objectAllocated(VmModuleValue.BYTES);
        VmModuleValue moduleValue = null;
        try {
            moduleValue = new VmModuleValue(moduleName, identity);
            heap.registerAllocated(moduleValue, VmModuleValue.BYTES, true, null);
            frame.stack().push(moduleValue);
        } catch (RuntimeException | Error error) {
            if (moduleValue != null) {
                heap.unregister(moduleValue);
            }
            accounting.objectReleased(VmModuleValue.BYTES);
            throw error;
        }
    }

    private VmModuleState resolveModuleState(VmFrame frame, String moduleName) {
        for (VmModuleState existing : moduleStates.values()) {
            VmModuleValue value = existing.moduleValue();
            if (value != null && value.modulePath().equals(moduleName)) {
                return existing;
            }
        }
        if (moduleLoader == null) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "No module loader is configured; module imports are unavailable");
        }
        PbcModule importedModule;
        try {
            importedModule = moduleLoader.loadModule(moduleName);
        } catch (RuntimeException error) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Failed to load module '" + moduleName + "': " + error.getMessage());
        }
        if (importedModule == null) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR", "Module '" + moduleName + "' not found");
        }
        PbcVerificationResult verification = PbcVerifier.verify(importedModule,
                profile.verificationProfile());
        if (!verification.isValid()) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Module '" + moduleName + "' failed verification: "
                            + verification.diagnostics().get(0).message());
        }
        VmModuleView importedView;
        try {
            importedView = VmModuleView.decode(importedModule);
            importedView.setModuleName(moduleName);
        } catch (RuntimeException error) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Module '" + moduleName + "' could not be decoded: " + error.getMessage());
        }
        VmModuleState existing = moduleStates.get(importedView);
        if (existing != null) {
            return existing;
        }
        VmModuleState state = createModuleState(importedView, moduleName);
        moduleStates.put(importedView, state);
        return state;
    }

    private VmModuleState createModuleState(VmModuleView view, String moduleName) {
        PbcModule module = view.module();
        PbcModule.Function moduleFunction = view.function(0).metadata();
        int globalCount = moduleFunction.globalSlots().size();
        accounting.checkAllocation((long) globalCount * (ResourceAccounting.REFERENCE_BYTES + 1));
        VmGlobal[] moduleGlobals = new VmGlobal[globalCount];
        for (int index = 0; index < globalCount; index++) {
            PbcModule.GlobalSlot slot = moduleFunction.globalSlots().get(index);
            moduleGlobals[index] = new VmGlobal(view.name(slot.nameIndex()), (slot.flags() & 1) != 0,
                    (slot.flags() & 2) != 0);
        }
        int constantCount = module.constants().size();
        accounting.checkAllocation((long) constantCount * (ResourceAccounting.REFERENCE_BYTES + 1));
        Value[] moduleConstants = new Value[constantCount];
        VmModuleState state = new VmModuleState(view, moduleGlobals, moduleConstants);
        state.requiredCaptures(computeRequiredCaptures(view));
        accounting.checkAllocation(VmModuleValue.BYTES);
        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
        accounting.objectAllocated(VmModuleValue.BYTES);
        VmModuleValue moduleValue = new VmModuleValue(moduleName, identity);
        heap.registerAllocated(moduleValue, VmModuleValue.BYTES, true, null);
        state.moduleValue(moduleValue);
        return state;
    }

    private VmModuleState findModuleStateByName(String moduleName) {
        for (VmModuleState state : moduleStates.values()) {
            VmModuleValue value = state.moduleValue();
            if (value != null && value.modulePath().equals(moduleName)) {
                return state;
            }
        }
        return null;
    }

    private void loadUserModuleAttribute(VmFrame frame, VmModuleState state, String attributeName) {
        if (state.initState() != VmModuleState.InitState.INITIALIZED) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Module '" + state.moduleValue().modulePath() + "' is not fully initialized");
        }
        for (VmGlobal global : state.globals()) {
            if (global.name.equals(attributeName)) {
                if (!global.exported) {
                    throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                            "Module '" + state.moduleValue().modulePath()
                                    + "' does not export '" + attributeName + "'");
                }
                if (global.value == null) {
                    throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                            "Global '" + attributeName + "' is not initialized");
                }
                frame.stack().push(global.value);
                return;
            }
        }
        throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                "Module '" + state.moduleValue().modulePath()
                        + "' has no attribute '" + attributeName + "'");
    }

    private void loadDeviceAttribute(VmFrame frame, int nameIndex) {
        Value object = frame.stack().pop();
        if (!(object instanceof VmModuleValue moduleValue)) {
            throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE, "ATTRIBUTE_CAPABILITY_UNAVAILABLE",
                    "No device capability adapter is available for attributes");
        }
        String attributeName = frame.moduleView().name(nameIndex);
        String modulePath = moduleValue.modulePath();
        Map<String, Value> nativeExports = nativeModuleExports.get(modulePath);
        if (nativeExports != null) {
            Value exported = nativeExports.get(attributeName);
            if (exported == null) {
                throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                        "Native module '" + modulePath + "' has no export '" + attributeName + "'");
            }
            frame.stack().push(exported);
            return;
        }
        VmModuleState userModuleState = findModuleStateByName(modulePath);
        if (userModuleState != null) {
            loadUserModuleAttribute(frame, userModuleState, attributeName);
            return;
        }
        if (deviceBridge == null) {
            throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE, "ATTRIBUTE_CAPABILITY_UNAVAILABLE",
                    "No device capability adapter is available for attributes");
        }
        if (modulePath.equals("powerup")) {
            String submodule = "powerup." + attributeName;
            if (!deviceBridge.isKnownModule(submodule)) {
                throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Unknown module attribute: " + attributeName);
            }
            accounting.checkAllocation(VmModuleValue.BYTES);
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            accounting.objectAllocated(VmModuleValue.BYTES);
            VmModuleValue submoduleValue = null;
            try {
                submoduleValue = new VmModuleValue(submodule, identity);
                heap.registerAllocated(submoduleValue, VmModuleValue.BYTES, true, null);
                frame.stack().push(submoduleValue);
            } catch (RuntimeException | Error error) {
                if (submoduleValue != null) {
                    heap.unregister(submoduleValue);
                }
                accounting.objectReleased(VmModuleValue.BYTES);
                throw error;
            }
        } else if (deviceBridge.isKnownFunction(modulePath, attributeName)) {
            accounting.checkAllocation(VmDeviceFunctionValue.BYTES);
            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
            accounting.objectAllocated(VmDeviceFunctionValue.BYTES);
            VmDeviceFunctionValue functionValue = null;
            try {
                functionValue = new VmDeviceFunctionValue(modulePath, attributeName, identity);
                heap.registerAllocated(functionValue, VmDeviceFunctionValue.BYTES, true, null);
                frame.stack().push(functionValue);
            } catch (RuntimeException | Error error) {
                if (functionValue != null) {
                    heap.unregister(functionValue);
                }
                accounting.objectReleased(VmDeviceFunctionValue.BYTES);
                throw error;
            }
        } else {
            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                    "Unknown function '" + attributeName + "' on module '" + modulePath + "'");
        }
    }

    void frameClosed(VmFrame frame) {
        if (frame.constructingObject() != null) {
            VmObjectValue object = frame.constructingObject();
            object.fail();
            pendingObjects.remove(object);
        }
        if (frame.classObject() != null && frame.classObject().state() == VmClassValue.State.BUILDING) {
            frame.classObject().fail();
        }
    }

    private void buildClass(VmFrame frame, int classId) {
        VmModuleView view = frame.moduleView();
        PbcModule.ClassRecord record = view.classRecord(classId);
        if (record == null || view.classForFunction(frame.function().id()) != record
                || frame.classObject() != null) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Class frame does not match its class record");
        }
        Value baseValue = frame.stack().pop();
        VmClassValue base = null;
        boolean crossModuleBase = record.reserved() > 0;
        if (record.baseClassId() == PbcModule.NO_CLASS && !crossModuleBase) {
            if (baseValue.kind() != ValueKind.NONE) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "A class without a base requires None");
            }
        } else {
            if (!(baseValue instanceof VmClassValue candidate)
                    || candidate.state() != VmClassValue.State.READY) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Class base is not a ready class");
            }
            if (crossModuleBase) {
                validateCrossModuleBase(frame, view, record, candidate);
            } else if (candidate.classId() != record.baseClassId() || candidate.moduleView() != view) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                        "Class base is not a ready class in this module");
            }
            base = candidate;
        }
        int depth = base == null ? 1 : base.mro().size() + 1;
        if (depth > profile.verificationProfile().limits().maxFunctionParentDepth()) {
            throw failure(VmExecutionStatus.FAILED, "RECURSION_ERROR", "Inheritance depth limit is exhausted");
        }
        long fieldCount = (base == null ? 0 : base.fields().size()) + record.fieldCount();
        if (fieldCount > profile.verificationProfile().limits().maxSlots()) {
            throw failure(VmExecutionStatus.FAILED, "MEMORY_LIMIT_EXCEEDED", "Instance field layout exceeds the slot limit");
        }
        ObjectIdentity identity = identities.next(ValueKind.CLASS);
        VmClassValue classValue = new VmClassValue(identity, view, classId, record, base);
        long bytes = classValue.resourceBytes();
        accounting.checkAllocation(bytes);
        accounting.objectAllocated(bytes);
        boolean registered = false;
        try {
            int fieldSlot = base == null ? 0 : base.fields().size();
            for (long index = record.firstMemberIndex(); index < record.firstMemberIndex() + record.memberCount(); index++) {
                PbcModule.MemberRecord member = view.member(Math.toIntExact(index));
                if (member != null && member.kind() == PbcModule.MEMBER_FIELD) {
                    classValue.addField(view.name(member.nameIndex()), member.visibility(), fieldSlot++);
                }
            }
            if (fieldSlot != fieldCount) {
                throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Class field layout is inconsistent");
            }
            heap.registerAllocated(classValue, bytes, true, classValue::collectReferences);
            registered = true;
            frame.classObject(classValue);
        } catch (RuntimeException | Error error) {
            if (registered) {
                heap.unregister(classValue);
            }
            classValue.fail();
            accounting.objectReleased(bytes);
            throw error;
        }
    }

    private void validateCrossModuleBase(VmFrame frame, VmModuleView view, PbcModule.ClassRecord record,
            VmClassValue candidate) {
        PbcModule module = view.module();
        int requirementIndex = Math.toIntExact(record.baseClassId());
        if (requirementIndex < 0 || requirementIndex >= module.moduleRequirements().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Cross-module base requirement index is invalid");
        }
        PbcModule.ModuleRequirement requirement = module.moduleRequirements().get(requirementIndex);
        String expectedModuleName = view.name(requirement.nameIndex());
        long reserved = record.reserved();
        if (reserved <= 0 || reserved - 1 >= view.module().names().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Cross-module base class name index is invalid");
        }
        String expectedClassName = view.name(reserved - 1);
        VmModuleState expectedState = findModuleStateByName(expectedModuleName);
        if (expectedState == null) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Base class module '" + expectedModuleName + "' is not loaded");
        }
        if (expectedState.initState() != VmModuleState.InitState.INITIALIZED) {
            throw failure(VmExecutionStatus.FAILED, "IMPORT_ERROR",
                    "Base class module '" + expectedModuleName + "' is not initialized");
        }
        Value exported = null;
        for (VmExecutionContext.VmGlobal global : expectedState.globals()) {
            if (global.name.equals(expectedClassName) && global.exported) {
                exported = global.value;
                break;
            }
        }
        if (exported == null) {
            throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                    "Module '" + expectedModuleName + "' does not export class '" + expectedClassName + "'");
        }
        if (exported != candidate) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Class base does not match the encoded module and class identity");
        }
        VmModuleView candidateView = candidate.moduleView();
        PbcModule.ClassRecord candidateRecord = candidate.record();
        String candidateClassName = candidateView.name(candidateRecord.nameIndex());
        if (!candidateClassName.equals(expectedClassName)) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Class base name does not match the encoded class name");
        }
    }

    private VmClassValue loadClass(VmFrame frame) {
        if (frame.classObject() == null) {
            throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Class object has not been initialized");
        }
        return frame.classObject();
    }

    private void makeMethod(VmFrame frame, int memberId) {
        VmModuleView view = frame.moduleView();
        VmClassValue owner = frame.classObject();
        PbcModule.MemberRecord member = view.member(memberId);
        if (owner == null || member == null || !memberBelongs(owner.record(), memberId)
                || member.kind() < PbcModule.MEMBER_INSTANCE_METHOD
                || member.kind() > PbcModule.MEMBER_PROPERTY_SETTER
                || member.functionId() < 0 || member.functionId() >= view.functions().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Method member identifier is invalid");
        }
        int functionId = Math.toIntExact(member.functionId());
        int defaultCount = view.signature(functionId).defaultCount();
        if (defaultCount > frame.stack().size()) {
            throw failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW", "Operand stack underflow");
        }
        List<Value> stackValues = frame.stack().values();
        Value[] defaults = new Value[defaultCount];
        int firstDefault = stackValues.size() - defaultCount;
        for (int index = 0; index < defaultCount; index++) {
            defaults[index] = stackValues.get(firstDefault + index);
        }
        VmFunction function = view.function(functionId);
        VmCaptureEnvironment environment = captureEnvironment(view, functionId, frame.parentEnvironment());
        long bytes = VmClosure.BYTES + (long) (defaultCount + 1) * ResourceAccounting.REFERENCE_BYTES;
        accounting.checkAllocation(bytes);
        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
        accounting.objectAllocated(bytes);
        VmClosure closure = null;
        boolean registered = false;
        try {
            closure = new VmClosure(functionId, function.name(), identity, environment, view,
                    List.of(defaults), owner, member.kind() != PbcModule.MEMBER_STATIC_METHOD);
            heap.registerAllocated(closure, bytes, true, closure::collectReferences);
            registered = true;
            frame.stack().replaceDefaultsWithValue(defaultCount, closure);
        } catch (RuntimeException | Error error) {
            if (registered) {
                heap.unregister(closure);
            }
            accounting.objectReleased(bytes);
            throw error;
        }
    }

    private void storeClassMember(VmFrame frame, int memberId) {
        VmModuleView view = frame.moduleView();
        VmClassValue owner = frame.classObject();
        PbcModule.MemberRecord member = view.member(memberId);
        if (owner == null || member == null || !memberBelongs(owner.record(), memberId)
                || owner.state() != VmClassValue.State.BUILDING) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Class member store is not active");
        }
        Value value = frame.stack().pop();
        String name = view.name(member.nameIndex());
        switch (member.kind()) {
            case PbcModule.MEMBER_CLASS_ATTRIBUTE -> {
                if (owner.classAttributes().containsKey(name)) {
                    throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Duplicate class attribute: " + name);
                }
                owner.classAttributes().put(name, value);
            }
            case PbcModule.MEMBER_INSTANCE_METHOD, PbcModule.MEMBER_STATIC_METHOD,
                    PbcModule.MEMBER_PROPERTY_GETTER, PbcModule.MEMBER_PROPERTY_SETTER -> {
                if (!(value instanceof VmClosure closure) || closure.classContext() != owner) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Class member requires its own method closure");
                }
                Map<String, VmClosure> target = switch (member.kind()) {
                    case PbcModule.MEMBER_INSTANCE_METHOD -> owner.instanceMethods();
                    case PbcModule.MEMBER_STATIC_METHOD -> owner.staticMethods();
                    case PbcModule.MEMBER_PROPERTY_GETTER -> owner.propertyGetters();
                    case PbcModule.MEMBER_PROPERTY_SETTER -> owner.propertySetters();
                    default -> throw new IllegalStateException();
                };
                if (target.containsKey(name)) {
                    throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Duplicate class member: " + name);
                }
                target.put(name, closure);
            }
            default -> throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Fields do not have class-body stores");
        }
    }

    private VmSuperProxyValue loadSuper(VmFrame frame) {
        if (!frame.directMethod() || frame.classContext() == null || frame.localCount() == 0
                || !frame.localInitialized(0) || !(frame.local(0) instanceof VmObjectValue receiver)) {
            throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "super() requires a direct instance method receiver");
        }
        long bytes = VmSuperProxyValue.BYTES + 2 * ResourceAccounting.REFERENCE_BYTES;
        accounting.checkAllocation(bytes);
        ObjectIdentity identity = identities.next(ValueKind.SUPER_PROXY);
        accounting.objectAllocated(bytes);
        VmSuperProxyValue proxy = null;
        boolean registered = false;
        try {
            proxy = new VmSuperProxyValue(identity, receiver, frame.classContext());
            heap.registerAllocated(proxy, bytes, true, proxy::collectReferences);
            registered = true;
            return proxy;
        } catch (RuntimeException | Error error) {
            if (registered) {
                heap.unregister(proxy);
            }
            accounting.objectReleased(bytes);
            throw error;
        }
    }

    private void loadObjectAttribute(VmFrame frame, int nameIndex) {
        Value receiver = frame.stack().pop();
        String name = frame.moduleView().name(nameIndex);
        if (receiver instanceof VmObjectValue object) {
            requireObjectUsable(frame, object);
            ResolvedMember member = resolveMember(object.classValue(), name, false, object.classValue(), false);
            checkVisibility(frame, member, object.classValue());
            switch (member.kind()) {
                case PbcModule.MEMBER_FIELD -> {
                    if (!object.fieldInitialized(member.field().slot())) {
                        throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR", "Field is not initialized: " + name);
                    }
                    frame.stack().push(object.field(member.field().slot()));
                }
                case PbcModule.MEMBER_CLASS_ATTRIBUTE -> frame.stack().push(member.value());
                case PbcModule.MEMBER_STATIC_METHOD -> frame.stack().push(member.closure());
                case PbcModule.MEMBER_INSTANCE_METHOD -> frame.stack().push(boundMethod(member.closure(), object, member.owner()));
                case PbcModule.MEMBER_PROPERTY_GETTER -> {
                    VmBoundMethodValue bound = boundMethod(member.closure(), object, member.owner());
                    invokeClosure(bound.closure(), withReceiver(bound.receiver(), VmCallArguments.positional(List.of())),
                            false, frame, null, false);
                }
                default -> throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR", "Property has no getter: " + name);
            }
            return;
        }
        if (receiver instanceof VmClassValue classValue) {
            if (classValue.state() != VmClassValue.State.READY && frame.classObject() != classValue) {
                throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Class is not ready for attribute access");
            }
            ResolvedMember member = resolveMember(classValue, name, false, classValue, true);
            checkVisibility(frame, member, classValue);
            switch (member.kind()) {
                case PbcModule.MEMBER_CLASS_ATTRIBUTE -> frame.stack().push(member.value());
                case PbcModule.MEMBER_STATIC_METHOD, PbcModule.MEMBER_INSTANCE_METHOD ->
                        frame.stack().push(member.closure());
                default -> throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                        "Attribute is not accessible on a class object: " + name);
            }
            return;
        }
        if (receiver instanceof VmSuperProxyValue proxy) {
            requireObjectUsable(frame, proxy.receiver());
            int start = proxy.receiver().classValue().mro().indexOf(proxy.definingClass());
            if (start < 0 || start + 1 >= proxy.receiver().classValue().mro().size()) {
                throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR", "super() has no base implementation");
            }
            VmClassValue startClass = proxy.receiver().classValue().mro().get(start + 1);
            ResolvedMember member = resolveMember(startClass, name, false, proxy.receiver().classValue(), false);
            checkVisibility(frame, member, proxy.receiver().classValue());
            switch (member.kind()) {
                case PbcModule.MEMBER_CLASS_ATTRIBUTE -> frame.stack().push(member.value());
                case PbcModule.MEMBER_STATIC_METHOD -> frame.stack().push(member.closure());
                case PbcModule.MEMBER_INSTANCE_METHOD ->
                        frame.stack().push(boundMethod(member.closure(), proxy.receiver(), member.owner()));
                case PbcModule.MEMBER_PROPERTY_GETTER -> {
                    VmBoundMethodValue bound = boundMethod(member.closure(), proxy.receiver(), member.owner());
                    invokeClosure(bound.closure(), withReceiver(bound.receiver(), VmCallArguments.positional(List.of())),
                            false, frame, null, false);
                }
                default -> throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                        "Attribute is not accessible through super(): " + name);
            }
            return;
        }
        if (receiver instanceof VmModuleValue) {
            frame.stack().push(receiver);
            loadDeviceAttribute(frame, nameIndex);
            return;
        }
        throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Value does not support object attributes");
    }

    private void storeObjectAttribute(VmFrame frame, int nameIndex) {
        Value value = frame.stack().pop();
        Value receiver = frame.stack().pop();
        String name = frame.moduleView().name(nameIndex);
        if (receiver instanceof VmSuperProxyValue) {
            throw failure(VmExecutionStatus.FAILED, "PERMISSION_ERROR", "super() proxies do not support attribute writes");
        }
        if (receiver instanceof VmObjectValue object) {
            requireObjectUsable(frame, object);
            ResolvedMember member = resolveMember(object.classValue(), name, true, object.classValue(), false);
            checkVisibility(frame, member, object.classValue());
            switch (member.kind()) {
                case PbcModule.MEMBER_FIELD -> {
                    checkFieldType(object.classValue(), member.field().name(), value);
                    object.setField(member.field().slot(), value);
                }
                case PbcModule.MEMBER_CLASS_ATTRIBUTE -> member.owner().classAttributes().put(name, value);
                case PbcModule.MEMBER_PROPERTY_SETTER -> {
                    VmBoundMethodValue bound = boundMethod(member.closure(), object, member.owner());
                    invokeClosure(bound.closure(), withReceiver(bound.receiver(),
                            VmCallArguments.positional(List.of(value))), false, frame, null, true);
                }
                default -> throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR",
                        "Attribute is not writable: " + name);
            }
            return;
        }
        if (receiver instanceof VmClassValue classValue) {
            if (classValue.state() != VmClassValue.State.READY && frame.classObject() != classValue) {
                throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Class is not ready for attribute writes");
            }
            ResolvedMember member = resolveMember(classValue, name, true, classValue, true);
            checkVisibility(frame, member, classValue);
            if (member.kind() != PbcModule.MEMBER_CLASS_ATTRIBUTE) {
                throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR", "Class attribute is not writable: " + name);
            }
            member.owner().classAttributes().put(name, value);
            return;
        }
        throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Value does not support object attribute writes");
    }

    private void checkFieldType(VmClassValue classValue, String fieldName, Value value) {
        if (fieldTypeMetadata.isEmpty() || classValue.record() == null) {
            return;
        }
        String className = classValue.moduleView().name(classValue.record().nameIndex());
        dev.powerup.language.types.TypeDescriptor expected =
                fieldTypeMetadata.get(new dev.powerup.runtime.pbc.FieldTypeMetadata.Key(className, fieldName));
        if (expected == null || expected.isUnknown()) {
            return;
        }
        dev.powerup.language.types.TypeDescriptor actual = valueToTypeDescriptor(value);
        if (!actual.isUnknown() && !expected.isAssignableFrom(actual)) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Cannot assign " + actual.displayName() + " to field '" + fieldName
                            + "' of type " + expected.displayName());
        }
    }

    private void checkLocalType(int functionId, int bytecodeOffset, Value value) {
        if (localTypeMetadata.isEmpty()) {
            return;
        }
        dev.powerup.language.types.TypeDescriptor expected = localTypeMetadata.get(
                new dev.powerup.runtime.pbc.LocalTypeMetadata.Key(functionId, bytecodeOffset));
        if (expected == null || expected.isUnknown()) {
            return;
        }
        dev.powerup.language.types.TypeDescriptor actual = valueToTypeDescriptor(value);
        if (!actual.isUnknown() && !expected.isAssignableFrom(actual)) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Cannot assign " + actual.displayName() + " to local variable of type "
                            + expected.displayName());
        }
    }

    private boolean invokeEqualityIfNeeded(VmFrame caller, Value left, Value right, boolean negate) {
        if (!(left instanceof VmObjectValue object)) {
            return false;
        }
        ResolvedMember equality = findEquality(object.classValue());
        if (equality == null) {
            return false;
        }
        VmBoundMethodValue bound = boundMethod(equality.closure(), object, equality.owner());
        int depth = callStack.size();
        invokeClosure(bound.closure(), withReceiver(object, VmCallArguments.positional(List.of(right))),
                false, caller, null, false);
        if (callStack.size() <= depth) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "__eq__ must be an ordinary method");
        }
        callStack.peek().equalityCheck(true, negate);
        return true;
    }

    private ResolvedMember findEquality(VmClassValue classValue) {
        for (VmClassValue owner : classValue.mro()) {
            VmClosure closure = owner.instanceMethods().get("__eq__");
            if (closure != null) {
                return new ResolvedMember(owner, PbcModule.MEMBER_INSTANCE_METHOD,
                        findMemberVisibility(owner, "__eq__", PbcModule.MEMBER_INSTANCE_METHOD), closure, null, null);
            }
            if (owner.staticMethods().containsKey("__eq__") || owner.classAttributes().containsKey("__eq__")) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "__eq__ must be an instance method");
            }
        }
        return null;
    }

    private void invokeConstructor(VmFrame caller, VmClassValue classValue, VmCallArguments arguments) {
        if (!moduleStates.containsKey(classValue.moduleView()) || classValue.state() != VmClassValue.State.READY) {
            throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Class is not ready for construction");
        }
        long maximum = Math.min(profile.maxCallArguments(), profile.verificationProfile().limits().maxCallArguments());
        if (arguments.totalCount() + 1 > maximum) {
            throw failure(VmExecutionStatus.FAILED, "ARGUMENT_LIMIT_EXCEEDED",
                    "Call argument count exceeds the execution limit");
        }
        ResolvedMember constructor = findConstructor(classValue);
        boolean hasConstructor = constructor != null;
        if (!hasConstructor && !classValue.fields().isEmpty()) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Class with fields requires an __init__ method");
        }
        VmObjectValue object = allocateObject(classValue);
        if (!hasConstructor) {
            if (!object.completeConstruction()) {
                object.fail();
                pendingObjects.remove(object);
                throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Object construction did not initialize all fields");
            }
            pendingObjects.remove(object);
            caller.stack().push(object);
            return;
        }
        try {
            invokeClosure(constructor.closure(), withReceiver(object,
                    VmCallArguments.of(arguments.positional(), arguments.keywords())), false, caller, object, false);
        } catch (RuntimeException | Error error) {
            object.fail();
            pendingObjects.remove(object);
            throw error;
        }
    }

    private VmObjectValue allocateObject(VmClassValue classValue) {
        VmObjectValue object = new VmObjectValue(identities.next(ValueKind.OBJECT), classValue,
                classValue.fields().size());
        long bytes = object.resourceBytes();
        accounting.checkAllocation(bytes);
        accounting.objectAllocated(bytes);
        boolean registered = false;
        try {
            heap.registerAllocated(object, bytes, true, object::collectReferences);
            registered = true;
            pendingObjects.add(object);
            return object;
        } catch (RuntimeException | Error error) {
            if (registered) {
                heap.unregister(object);
                pendingObjects.remove(object);
            }
            object.fail();
            accounting.objectReleased(bytes);
            throw error;
        }
    }

    private VmBoundMethodValue boundMethod(VmClosure closure, VmObjectValue receiver, VmClassValue lookupStart) {
        long bytes = VmBoundMethodValue.BYTES + 3 * ResourceAccounting.REFERENCE_BYTES;
        accounting.checkAllocation(bytes);
        ObjectIdentity identity = identities.next(ValueKind.BOUND_METHOD);
        accounting.objectAllocated(bytes);
        VmBoundMethodValue result = null;
        boolean registered = false;
        try {
            result = new VmBoundMethodValue(identity, closure, receiver, lookupStart);
            heap.registerAllocated(result, bytes, true, result::collectReferences);
            registered = true;
            return result;
        } catch (RuntimeException | Error error) {
            if (registered) {
                heap.unregister(result);
            }
            accounting.objectReleased(bytes);
            throw error;
        }
    }

    private VmCallArguments withReceiver(Value receiver, VmCallArguments arguments) {
        List<Value> positional = new ArrayList<>(arguments.positional().size() + 1);
        positional.add(receiver);
        positional.addAll(arguments.positional());
        return VmCallArguments.of(positional, arguments.keywords());
    }

    private void requireObjectUsable(VmFrame frame, VmObjectValue object) {
        if (object.state() == VmObjectValue.State.FAILED
                || object.state() == VmObjectValue.State.CONSTRUCTING && frame.constructionContext() != object) {
            throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Object is not ready for use");
        }
    }

    private ResolvedMember findConstructor(VmClassValue classValue) {
        for (VmClassValue owner : classValue.mro()) {
            VmClosure closure = owner.instanceMethods().get("__init__");
            if (closure != null) {
                return new ResolvedMember(owner, PbcModule.MEMBER_INSTANCE_METHOD,
                        findMemberVisibility(owner, "__init__", PbcModule.MEMBER_INSTANCE_METHOD), closure, null, null);
            }
            if (owner.staticMethods().containsKey("__init__")
                    || owner.classAttributes().containsKey("__init__")) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "__init__ must be an instance method");
            }
        }
        return null;
    }

    private ResolvedMember resolveMember(VmClassValue start, String name, boolean setter,
                                         VmClassValue receiverClass, boolean classReceiver) {
        for (VmClassValue owner : start.mro()) {
            if (!classReceiver) {
                VmClassValue.Field field = findField(owner, name);
                if (field != null) {
                    return new ResolvedMember(owner, PbcModule.MEMBER_FIELD, field.visibility(), null, null, field);
                }
            }
            Value classAttribute = owner.classAttributes().get(name);
            if (classAttribute != null) {
                int visibility = findMemberVisibility(owner, name, PbcModule.MEMBER_CLASS_ATTRIBUTE);
                return new ResolvedMember(owner, PbcModule.MEMBER_CLASS_ATTRIBUTE, visibility, null, classAttribute, null);
            }
            if (setter) {
                VmClosure setterClosure = owner.propertySetters().get(name);
                if (setterClosure != null) {
                    return new ResolvedMember(owner, PbcModule.MEMBER_PROPERTY_SETTER,
                            findMemberVisibility(owner, name, PbcModule.MEMBER_PROPERTY_SETTER), setterClosure, null, null);
                }
            } else {
                VmClosure getter = owner.propertyGetters().get(name);
                if (getter != null) {
                    return new ResolvedMember(owner, PbcModule.MEMBER_PROPERTY_GETTER,
                            findMemberVisibility(owner, name, PbcModule.MEMBER_PROPERTY_GETTER), getter, null, null);
                }
            }
            VmClosure instance = owner.instanceMethods().get(name);
            if (instance != null) {
                return new ResolvedMember(owner, PbcModule.MEMBER_INSTANCE_METHOD,
                        findMemberVisibility(owner, name, PbcModule.MEMBER_INSTANCE_METHOD), instance, null, null);
            }
            VmClosure staticMethod = owner.staticMethods().get(name);
            if (staticMethod != null) {
                return new ResolvedMember(owner, PbcModule.MEMBER_STATIC_METHOD,
                        findMemberVisibility(owner, name, PbcModule.MEMBER_STATIC_METHOD), staticMethod, null, null);
            }
            if (setter) {
                VmClosure propertySetter = owner.propertySetters().get(name);
                if (propertySetter != null) {
                    return new ResolvedMember(owner, PbcModule.MEMBER_PROPERTY_SETTER,
                            findMemberVisibility(owner, name, PbcModule.MEMBER_PROPERTY_SETTER), propertySetter, null, null);
                }
            }
        }
        throw failure(VmExecutionStatus.FAILED, "ATTRIBUTE_ERROR", "Unknown attribute: " + name);
    }

    private VmClassValue.Field findField(VmClassValue owner, String name) {
        for (VmClassValue.Field field : owner.fields()) {
            if (field.owner() == owner && field.name().equals(name)) {
                return field;
            }
        }
        return null;
    }

    private int findMemberVisibility(VmClassValue owner, String name, int kind) {
        VmModuleView view = owner.moduleView();
        for (long index = owner.record().firstMemberIndex(); index < owner.record().firstMemberIndex()
                + owner.record().memberCount(); index++) {
            PbcModule.MemberRecord member = view.member(Math.toIntExact(index));
            if (member != null && member.kind() == kind && view.name(member.nameIndex()).equals(name)) {
                return member.visibility();
            }
        }
        return 0;
    }

    private void checkVisibility(VmFrame frame, ResolvedMember member, VmClassValue receiverClass) {
        if (member.visibility() == 0) {
            return;
        }
        VmClassValue lexical = frame.classContext();
        if (lexical == null) {
            throw failure(VmExecutionStatus.FAILED, "PERMISSION_ERROR", "Private or protected member is not accessible");
        }
        if (member.visibility() == 2 && lexical != member.owner()) {
            throw failure(VmExecutionStatus.FAILED, "PERMISSION_ERROR", "Private member is not accessible");
        }
        if (member.visibility() == 1 && (!lexical.isSubclassOf(member.owner()) || !receiverClass.isSubclassOf(member.owner()))) {
            throw failure(VmExecutionStatus.FAILED, "PERMISSION_ERROR", "Protected member is not accessible");
        }
    }

    private boolean memberBelongs(PbcModule.ClassRecord classRecord, int memberId) {
        return memberId >= classRecord.firstMemberIndex()
                && memberId < classRecord.firstMemberIndex() + classRecord.memberCount();
    }

    private record ResolvedMember(VmClassValue owner, int kind, int visibility, VmClosure closure,
                                  Value value, VmClassValue.Field field) {
    }

    private void returnFromFrame(VmFrame frame) {
        Value result = frame.stack().pop();
        returnWithValue(frame, result);
    }

    private void returnWithValue(VmFrame frame, Value result) {
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        generators.validateReturn(frame, result);
        validateSpecialReturn(frame, result);
        while (true) {
            ArrayList<VmExceptionRegion> regions = new ArrayList<>(frame.exceptionRegions());
            boolean changed = false;
            for (int index = regions.size() - 1; index >= 0; index--) {
                VmExceptionRegion region = regions.get(index);
                if (region.state() == VmExceptionRegion.State.FINALLY_RUNNING) {
                    removeExceptionRegion(frame, region);
                    changed = true;
                    break;
                }
                if (region.record().kind() == 0) {
                    removeExceptionRegion(frame, region);
                    changed = true;
                    break;
                }
                enterFinally(frame, region, VmExceptionRegion.Pending.RETURN, null, result, -1);
                return;
            }
            if (!changed) {
                completeReturn(frame, result);
                return;
            }
        }
    }

    private void validateSpecialReturn(VmFrame frame, Value result) {
        if (frame.classObject() != null && result != frame.classObject()) {
            throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR", "Class body must return its class object");
        }
        if (frame.constructingObject() != null) {
            if (result.kind() != ValueKind.NONE) {
                throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "__init__ must return None");
            }
            if (!frame.constructingObject().allFieldsInitialized()) {
                throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                        "Constructor completed with uninitialized fields");
            }
        }
        if (frame.discardResult() && result.kind() != ValueKind.NONE) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "Property setter must return None");
        }
        if (frame.equalityCheck() && !(result instanceof dev.powerup.runtime.BooleanValue)) {
            throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR", "__eq__ must return a Boolean");
        }
    }

    private void completeReturn(VmFrame frame, Value result) {
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        if (generators.completeReturn(frame, result)) {
            return;
        }
        if (asyncRuntime.isCurrentTaskFrame(frame)) {
            if (frame.function().id() > 0) {
                validateReturnType(frame.function().id(), result);
            }
            asyncRuntime.completeReturn(frame, result);
            return;
        }
        if (callStack.peek() != frame) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Return frame is not active");
        }
        if (frame.function().id() > 0) {
            validateReturnType(frame.function().id(), result);
        }
        if (frame.classObject() != null) {
            frame.classObject().markReady();
        }
        if (frame.constructingObject() != null) {
            VmObjectValue object = frame.constructingObject();
            if (!object.completeConstruction()) {
                throw failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                        "Constructor completed with uninitialized fields");
            }
            pendingObjects.remove(object);
            frame.constructingObject(null);
            result = object;
        }
        if (frame.equalityCheck() && frame.equalityNegate()) {
            result = runtime.bool(!((dev.powerup.runtime.BooleanValue) result).value());
        }
        boolean discard = frame.discardResult();
        callStack.pop();
        deactivateFrame(frame);
        frame.close();
        if (frame == requestedFrame) {
            requestedResult = result;
            requestedFrame = null;
            requestedFunctionCompleted = true;
        } else if (!callStack.isEmpty()) {
            if (!discard) {
                callStack.peek().stack().push(result);
            }
        } else {
            requestedResult = result;
        }
        if (moduleHalted && requestedFunctionCompleted) {
            asyncRuntime.completeRoot();
            return;
        }
        if (!callStack.isEmpty()) {
            reconcileNormal(callStack.peek(), null, -1);
        }
    }

    private void unwindFrame(VmFrame frame) {
        if (callStack.peek() != frame) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Unwind frame is not active");
        }
        callStack.pop();
        deactivateFrame(frame);
        frame.close();
        if (frame == requestedFrame) {
            requestedFrame = null;
        }
    }

    private void halt(VmFrame frame) {
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        VmModuleState frameState = moduleStates.get(frame.moduleView());
        if (frameState != null && frameState.moduleFrame() == frame && frame != moduleFrame) {
            if (frame.stack().size() != 0) {
                throw failure(VmExecutionStatus.FAILED, "TERMINAL_INVALID",
                        "Imported module HALT with non-empty stack");
            }
            frameState.initState(VmModuleState.InitState.INITIALIZED);
            callStack.pop();
            deactivateFrame(frame);
            frame.close();
            if (!callStack.isEmpty()) {
                callStack.peek().stack().push(frameState.moduleValue());
            }
            return;
        }
        if (frame != moduleFrame || callStack.size() != 1 || frame.stack().size() != 0) {
            throw failure(VmExecutionStatus.FAILED, "TERMINAL_INVALID", "Invalid module HALT state");
        }
        moduleHalted = true;
        if (requestedFunction == null) {
            asyncRuntime.completeRoot();
        }
    }

    private VmClosure requestedClosure() {
        for (VmGlobal global : globals) {
            if (global.name.equals(requestedFunction)) {
                if (global.value == null) {
                    throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                            "Function '" + requestedFunction + "' is not initialized");
                }
                if (!(global.value instanceof VmClosure closure)) {
                    throw failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                            "Global '" + requestedFunction + "' is not a function");
                }
                return closure;
            }
        }
        throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Function '" + requestedFunction + "' does not exist");
    }

    VmFrame createFrame(VmFunction function, VmModuleView moduleView, VmCaptureEnvironment parentEnvironment) {
        PbcModule.Function metadata = function.metadata();
        int localCount = Math.toIntExact(metadata.localCount());
        int cellCount = Math.toIntExact(metadata.cellCount());
        boolean module = function.id() == 0;
        long frameBytes = VmFrame.BYTES + (long) localCount * ResourceAccounting.REFERENCE_BYTES
                + (long) cellCount * ResourceAccounting.REFERENCE_BYTES;
        long environmentBytes = module ? 0 : VmCaptureEnvironment.BYTES;
        accounting.checkAllocation(frameBytes + (long) cellCount * VmCell.BYTES + environmentBytes);
        Value[] locals = new Value[localCount];
        boolean[] initialized = new boolean[localCount];
        VmCell[] cells = new VmCell[cellCount];
        Map<Integer, VmCell> cellMap = new HashMap<>();
        VmCaptureEnvironment ownEnvironment = module ? moduleEnvironment : null;
        VmFrame frame = null;
        int cellsAllocated = 0;
        boolean environmentAllocated = false;
        boolean frameAllocated = false;
        try {
            for (int index = 0; index < cellCount; index++) {
                accounting.objectAllocated(VmCell.BYTES);
                cellsAllocated++;
                cells[index] = new VmCell();
                cellMap.put(index, cells[index]);
                heap.registerAllocated(cells[index], VmCell.BYTES, false, cells[index]::collectReferences);
            }
            if (!module) {
                ownEnvironment = new VmCaptureEnvironment(function.id(), cellMap, parentEnvironment);
                accounting.objectAllocated(VmCaptureEnvironment.BYTES);
                environmentAllocated = true;
                heap.registerAllocated(ownEnvironment, VmCaptureEnvironment.BYTES, false,
                        ownEnvironment::collectReferences);
            }
            accounting.objectAllocated(frameBytes);
            frameAllocated = true;
            frame = new VmFrame(this, function, moduleView, new OperandStack(this, profile.maxOperandStack()), locals,
                    initialized, cells, parentEnvironment, ownEnvironment, frameBytes);
            heap.registerAllocated(frame, frameBytes, false, frame::collectReferences, frame::cleanupForSweep);
            return frame;
        } catch (RuntimeException | Error error) {
            if (frame != null) {
                heap.unregister(frame);
            }
            if (frameAllocated) {
                accounting.objectReleased(frameBytes);
            }
            if (environmentAllocated) {
                heap.unregister(ownEnvironment);
                accounting.objectReleased(VmCaptureEnvironment.BYTES);
            }
            for (int index = 0; index < cellsAllocated; index++) {
                if (cells[index] != null) {
                    heap.unregister(cells[index]);
                }
                accounting.objectReleased(VmCell.BYTES);
            }
            throw error;
        }
    }

    Map<String, Value> snapshotGlobals() {
        Map<String, Value> result = new LinkedHashMap<>();
        for (VmGlobal global : globals) {
            if (global.value != null) {
                result.put(global.name, global.value);
            }
        }
        return result;
    }

    VmModuleView moduleView() {
        return moduleView;
    }

    String requestedFunction() {
        return requestedFunction;
    }

    VmExecutionProfile profile() {
        return profile;
    }

    ObjectIdentity newIdentity(ValueKind kind) {
        return identities.next(kind);
    }

    int globalCount() {
        return globals.length;
    }

    int constantCount() {
        return constants.length;
    }

    boolean checkpointEligible() {
        return schedulerControlled && !terminated && !cancellationRequested && cancellationException == null
                && !yieldRequested && !exceptionTransition && generators.isIdle() && asyncRuntime.isIdle()
                && (deviceBridge == null || deviceBridge.isCheckpointAllowed());
    }

    ContextState checkpointState() {
        ContextState state = new ContextState();
        state.requestedFunction = requestedFunction;
        state.requestedArguments = requestedArguments == null ? null : List.copyOf(requestedArguments);
        state.requestedFrame = requestedFrame;
        state.requestedResult = requestedResult;
        state.requestedFunctionStarted = requestedFunctionStarted;
        state.requestedFunctionCompleted = requestedFunctionCompleted;
        state.moduleHalted = moduleHalted;
        state.moduleFrame = moduleFrame;
        state.moduleEnvironment = moduleEnvironment;
        state.callStack = List.copyOf(callStack);
        state.globalValues = new ArrayList<>(globals.length);
        for (VmGlobal global : globals) {
            state.globalValues.add(global.value);
        }
        state.constants = constants.clone();
        state.constantLoaded = constantLoaded.clone();
        state.builtinCache = List.copyOf(builtinCache.values());
        state.activeCalls = Map.copyOf(activeCalls);
        state.executedInstructions = executedInstructions;
        state.currentFunctionId = currentFunctionId;
        state.currentOffset = currentOffset;
        state.cancellationRequested = cancellationRequested;
        state.cancellationException = cancellationException;
        return state;
    }

    void applyRestoredState(ContextState state) {
        requestedArguments = state.requestedArguments == null ? null : List.copyOf(state.requestedArguments);
        requestedFrame = state.requestedFrame;
        requestedResult = state.requestedResult;
        requestedFunctionStarted = state.requestedFunctionStarted;
        requestedFunctionCompleted = state.requestedFunctionCompleted;
        moduleHalted = state.moduleHalted;
        moduleFrame = state.moduleFrame;
        moduleEnvironment = state.moduleEnvironment;
        callStack.clear();
        callStack.addAll(state.callStack);
        asyncRuntime.restoreRoot(callStack);
        if (state.globalValues.size() != globals.length || state.constants.length != constants.length
                || state.constantLoaded.length != constantLoaded.length) {
            throw new IllegalArgumentException("Checkpoint module state does not match the module");
        }
        for (int index = 0; index < globals.length; index++) {
            globals[index].value = state.globalValues.get(index);
        }
        System.arraycopy(state.constants, 0, constants, 0, constants.length);
        System.arraycopy(state.constantLoaded, 0, constantLoaded, 0, constantLoaded.length);
        builtinCache.clear();
        for (VmBuiltin builtin : state.builtinCache) {
            builtinCache.put(builtin.name(), builtin);
        }
        activeCalls.clear();
        activeCalls.putAll(state.activeCalls);
        executedInstructions = state.executedInstructions;
        currentFunctionId = state.currentFunctionId;
        currentOffset = state.currentOffset;
        cancellationRequested = state.cancellationRequested;
        cancellationException = state.cancellationException;
        yieldRequested = false;
        exceptionTransition = false;
        terminated = false;
        heap.setRootProvider(this::collectRoots);
    }

    void release() {
        if (!terminated) {
            throw new IllegalStateException("Cannot release an active VM execution session");
        }
        generators.releaseAll();
        asyncRuntime.releaseAll();
        if (deviceBridge != null) {
            deviceBridge.close();
        }
        heap.setRootProvider(null);
        for (VmFrame frame : new ArrayList<>(callStack)) {
            frame.close();
        }
        callStack.clear();
        requestedFrame = null;
        requestedResult = null;
        requestedArguments = null;
        for (VmGlobal global : globals) {
            global.value = null;
        }
        java.util.Arrays.fill(constants, null);
        java.util.Arrays.fill(constantLoaded, false);
        builtinCache.clear();
        exceptionFrames.clear();
        dispatchFrames = List.of();
        moduleStates.clear();
        sourceMaps.clear();
    }

    private void collectRoots(ManagedHeap.ReferenceSink sink) {
        for (VmGlobal global : globals) {
            sink.accept(global.value);
        }
        for (Value constant : constants) {
            sink.accept(constant);
        }
        for (VmBuiltin builtin : builtinCache.values()) {
            sink.accept(builtin);
        }
        for (VmFrame frame : callStack) {
            sink.accept(frame);
        }
        sink.accept(moduleFrame);
        sink.accept(requestedFrame);
        sink.accept(requestedAsyncTask);
        sink.accept(requestedResult);
        sink.accept(moduleEnvironment);
        if (requestedArguments != null) {
            for (Value argument : requestedArguments) {
                sink.accept(argument);
            }
        }
        generators.collectRoots(sink);
        asyncRuntime.collectRoots(sink);
        for (VmObjectValue object : pendingObjects) {
            sink.accept(object);
        }
        for (VmModuleState state : moduleStates.values()) {
            for (VmGlobal global : state.globals()) {
                sink.accept(global.value);
            }
            for (Value constant : state.constants()) {
                sink.accept(constant);
            }
            sink.accept(state.environment());
            sink.accept(state.moduleFrame());
            sink.accept(state.moduleValue());
        }
    }

    private VmExecutionResult runtimeFailure(RuntimeError error) {
        String code;
        if (error instanceof OverflowError) {
            code = "OVERFLOW_ERROR";
        } else if (error instanceof TypeError) {
            code = "TYPE_ERROR";
        } else if (error instanceof ValueError) {
            code = "VALUE_ERROR";
        } else if (error instanceof IndexError) {
            code = "INDEX_ERROR";
        } else if (error instanceof KeyError) {
            code = "KEY_ERROR";
        } else if (error instanceof StopIteration) {
            code = "STOP_ITERATION";
        } else {
            code = "RUNTIME_ERROR";
        }
        return VmExecutionResult.failure(VmExecutionStatus.FAILED, diagnostic(VmExecutionStatus.FAILED, code,
                error.getMessage()), snapshotGlobals());
    }

    private VmDiagnostic diagnostic(VmExecutionStatus status, String code, String message) {
        return new VmDiagnostic(code, message == null || message.isBlank() ? status.name() : message,
                currentFunctionId, currentOffset);
    }

    record CaptureKey(int functionId, int cellSlot) {
    }

    private static final class YieldSignal extends RuntimeException {
    }

    private static final class UnhandledGuestException extends RuntimeException {
        private final GuestExceptionValue exception;
        private final VmExceptionOrigin origin;
        private final List<VmTraceFrame> frames;

        private UnhandledGuestException(GuestExceptionValue exception, VmExceptionOrigin origin) {
            this(exception, origin, List.of());
        }

        private UnhandledGuestException(GuestExceptionValue exception, VmExceptionOrigin origin,
                                        List<VmTraceFrame> frames) {
            this.exception = exception;
            this.origin = origin;
            this.frames = List.copyOf(frames);
        }

        private GuestExceptionValue exception() {
            return exception;
        }

        private VmExceptionOrigin origin() {
            return origin;
        }

        private List<VmTraceFrame> frames() {
            return frames;
        }
    }

    static final class ContextState {
        String requestedFunction;
        List<Value> requestedArguments;
        VmFrame requestedFrame;
        Value requestedResult;
        boolean requestedFunctionStarted;
        boolean requestedFunctionCompleted;
        boolean moduleHalted;
        VmFrame moduleFrame;
        VmCaptureEnvironment moduleEnvironment;
        List<VmFrame> callStack;
        List<Value> globalValues;
        Value[] constants;
        boolean[] constantLoaded;
        List<VmBuiltin> builtinCache;
        Map<Integer, Integer> activeCalls;
        long executedInstructions;
        int currentFunctionId;
        long currentOffset;
        boolean cancellationRequested;
        GuestExceptionValue cancellationException;
    }

    static final class VmGlobal {
        final String name;
        final boolean declared;
        final boolean exported;
        Value value;

        VmGlobal(String name, boolean declared, boolean exported) {
            this.name = name;
            this.declared = declared;
            this.exported = exported;
        }
    }
}
