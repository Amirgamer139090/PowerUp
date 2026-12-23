package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IdentityAllocator;
import dev.powerup.runtime.IndexError;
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
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class VmExecutionContext {
    private static final long NO_NAME = 0xFFFFFFFFL;

    private final VmExecutionProfile profile;
    private final VmModuleView moduleView;
    private final Map<Integer, Set<CaptureKey>> requiredCaptures;
    private final ResourceAccounting accounting;
    private final IdentityAllocator identities;
    private final ManagedHeap heap;
    private final ValueRuntime runtime;
    private final VmOperators operators;
    private final VmBuiltins builtins;
    private final VmArgumentBinder argumentBinder;
    private final VmGeneratorRuntime generators = new VmGeneratorRuntime(this);
    private final ArrayDeque<VmFrame> callStack = new ArrayDeque<>();
    private final Map<Integer, Integer> activeCalls = new HashMap<>();
    private final Map<String, VmBuiltin> builtinCache = new LinkedHashMap<>();
    private VmCaptureEnvironment moduleEnvironment;
    private final VmGlobal[] globals;
    private final Value[] constants;
    private final boolean[] constantLoaded;
    private VmFrame moduleFrame;
    private final String requestedFunction;
    private List<Value> requestedArguments;
    private VmFrame requestedFrame;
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
        this.requiredCaptures = computeRequiredCaptures(moduleView);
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
        this.moduleFrame = createFrame(moduleView.function(0), moduleView, moduleEnvironment);
        callStack.push(moduleFrame);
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
        this.requiredCaptures = computeRequiredCaptures(moduleView);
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
            if (cancellationException != null) {
                return cancelledSlice(signal, startingInstructions);
            }
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.of(guestFailure(signal)));
        } catch (VmFailure failure) {
            terminated = true;
            generators.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(failure.status(), failure.diagnostic(), snapshotGlobals())));
        } catch (MemoryError error) {
            terminated = true;
            generators.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED,
                            diagnostic(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, "MEMORY_LIMIT_EXCEEDED",
                                    error.getMessage()), snapshotGlobals())));
        } catch (RuntimeError error) {
            terminated = true;
            generators.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions), Optional.of(runtimeFailure(error)));
        } catch (ManagedHeap.CollectionException error) {
            terminated = true;
            generators.abortForFailure();
            String code = error.failure() == ManagedHeap.CollectionFailure.WORK_LIMIT_EXCEEDED
                    ? "GC_WORK_LIMIT_EXCEEDED" : "GC_COLLECTION_FAILED";
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.FAILED,
                            diagnostic(VmExecutionStatus.FAILED, code, error.getMessage()), snapshotGlobals())));
        } catch (ArithmeticException error) {
            terminated = true;
            generators.abortForFailure();
            return VmExecutionSlice.of(VmSliceStatus.FAILED,
                    Math.toIntExact(executedInstructions - startingInstructions),
                    Optional.of(VmExecutionResult.failure(VmExecutionStatus.FAILED,
                            diagnostic(VmExecutionStatus.FAILED, "OVERFLOW_ERROR", "Integer arithmetic overflow"),
                            snapshotGlobals())));
        } catch (RuntimeException error) {
            terminated = true;
            generators.abortForFailure();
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
                Optional.of(VmExecutionResult.failure(VmExecutionStatus.CANCELLED, diagnostic, snapshotGlobals())));
    }

    void requestCancellation() {
        if (!terminated) {
            cancellationRequested = true;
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
            if (!moduleHalted) {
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
            return false;
        }
    }

    private boolean isComplete() {
        if (!moduleHalted) {
            return false;
        }
        return requestedFunction == null || requestedFunctionCompleted;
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
        exceptionTransition = false;
        yieldRequested = false;
        executingInstruction = true;
        try {
            try {
                execute(frame, instruction);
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
            case LOAD_CONST -> stack.push(constant(Math.toIntExact(operand)));
            case LOAD_NONE -> stack.push(runtime.none());
            case POP -> stack.pop();
            case DUP -> stack.push(stack.peek());
            case ROT -> stack.rotate(Math.toIntExact(operand));
            case LOAD_LOCAL -> stack.push(frame.loadLocal(Math.toIntExact(operand)));
            case STORE_LOCAL -> frame.storeLocal(Math.toIntExact(operand), stack.pop());
            case LOAD_CELL -> stack.push(frame.loadCell(Math.toIntExact(operand)));
            case STORE_CELL -> frame.storeCell(Math.toIntExact(operand), stack.pop());
            case LOAD_FREE -> stack.push(frame.loadFree(Math.toIntExact(operand)));
            case LOAD_GLOBAL -> stack.push(loadGlobal(Math.toIntExact(operand)));
            case STORE_GLOBAL -> storeGlobal(Math.toIntExact(operand), stack.pop());
            case LOAD_BUILTIN -> stack.push(loadBuiltin(Math.toIntExact(operand)));
            case ADD, SUB, MUL, DIV, FLOOR_DIV, MOD, POW, COMPARE_EQ, COMPARE_NE, COMPARE_LT, COMPARE_LE,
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
            case GET_ITEM -> {
                Value key = stack.pop();
                Value container = stack.pop();
                stack.push(getItem(container, key));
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
            case RETURN -> returnFromFrame(frame);
            case HALT -> halt(frame);
            case LOAD_ATTR -> {
                Value object = stack.pop();
                if (object instanceof VmModuleValue moduleValue) {
                    if (deviceBridge == null) {
                        throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                                "ATTRIBUTE_CAPABILITY_UNAVAILABLE",
                                "No device capability adapter is available for attributes");
                    }
                    String attributeName = moduleView.name(operand);
                    String modulePath = moduleValue.modulePath();
                    if (modulePath.equals("powerup")) {
                        String submodule = "powerup." + attributeName;
                        if (deviceBridge.isKnownModule(submodule)) {
                            accounting.checkAllocation(VmModuleValue.BYTES);
                            ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
                            accounting.objectAllocated(VmModuleValue.BYTES);
                            VmModuleValue submoduleValue = null;
                            try {
                                submoduleValue = new VmModuleValue(submodule, identity);
                                heap.registerAllocated(submoduleValue, VmModuleValue.BYTES, true, null);
                                stack.push(submoduleValue);
                            } catch (RuntimeException | Error error) {
                                if (submoduleValue != null) {
                                    heap.unregister(submoduleValue);
                                }
                                accounting.objectReleased(VmModuleValue.BYTES);
                                throw error;
                            }
                        } else {
                            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                                    "Unknown module attribute: " + attributeName);
                        }
                    } else if (deviceBridge.isKnownFunction(modulePath, attributeName)) {
                        accounting.checkAllocation(VmDeviceFunctionValue.BYTES);
                        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
                        accounting.objectAllocated(VmDeviceFunctionValue.BYTES);
                        VmDeviceFunctionValue functionValue = null;
                        try {
                            functionValue = new VmDeviceFunctionValue(modulePath, attributeName, identity);
                            heap.registerAllocated(functionValue, VmDeviceFunctionValue.BYTES, true, null);
                            stack.push(functionValue);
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
                } else {
                    throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                            "ATTRIBUTE_CAPABILITY_UNAVAILABLE",
                            "No device capability adapter is available for attributes");
                }
            }
            case IMPORT_MODULE -> throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                    "MODULE_IMPORT_UNAVAILABLE", "Module imports require a capability layer");
            case YIELD -> {
                if (!schedulerControlled) {
                    throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE,
                            "SCHEDULER_UNAVAILABLE", "Cooperative scheduling is not implemented");
                }
                yieldRequested = true;
            }
            case YIELD_VALUE -> generators.yieldValue(frame);
            case SETUP_EXCEPT -> setupException(frame, Math.toIntExact(operand), false);
            case SETUP_FINALLY -> setupException(frame, Math.toIntExact(operand), true);
            case RAISE -> raise(frame);
            case END_FINALLY -> endFinally(frame);
            default -> throw failure(VmExecutionStatus.UNSUPPORTED_INSTRUCTION, "UNSUPPORTED_OPCODE",
                    "Opcode is not implemented by this VM: " + opcode);
        }
    }

    private void setupException(VmFrame frame, int recordIndex, boolean finallyRegion) {
        if (recordIndex < 0 || recordIndex >= moduleView.module().exceptionRecords().size()) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Exception record index is invalid");
        }
        PbcModule.ExceptionRecord record = moduleView.module().exceptionRecords().get(recordIndex);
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
        VmFrame frame = callStack.peek();
        if (frame == null) {
            throw new UnhandledGuestException(cancellationException, null);
        }
        cancellationException = runtime.controlException(GuestExceptionType.CANCELLED_ERROR, "Task cancelled");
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
                            && exception.type().matches(exceptionType(region.record()));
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
                throw new UnhandledGuestException(exception, origin);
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
        throw new UnhandledGuestException(exception, origin);
    }

    private GuestExceptionType exceptionType(PbcModule.ExceptionRecord record) {
        if (record.exceptionNameIndex() == NO_NAME) {
            return GuestExceptionType.EXCEPTION;
        }
        String name = moduleView.name(record.exceptionNameIndex());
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
        return VmExecutionResult.failure(VmExecutionStatus.FAILED, diagnostic, snapshotGlobals());
    }

    private Value constant(int index) {
        if (index < 0 || index >= constants.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Constant-pool index is invalid");
        }
        if (constantLoaded[index]) {
            return constants[index];
        }
        PbcModule.Constant constant = moduleView.module().constants().get(index);
        Value value = switch (constant.kind()) {
            case 0 -> runtime.none();
            case 1 -> runtime.bool(constant.booleanValue());
            case 2 -> runtime.integer(constant.integerValue());
            case 3 -> runtime.floating(Double.longBitsToDouble(constant.floatBits()));
            case 4 -> runtime.string(decodeString(constant));
            default -> throw failure(VmExecutionStatus.FAILED, "CONSTANT_INVALID", "Invalid constant kind");
        };
        constants[index] = value;
        constantLoaded[index] = true;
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
            result[index] = new VmGlobal(moduleView.name(slot.nameIndex()), (slot.flags() & 1) != 0);
        }
        return result;
    }

    private Value loadGlobal(int slot) {
        if (slot < 0 || slot >= globals.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Global slot is invalid");
        }
        VmGlobal global = globals[slot];
        if (global.value == null) {
            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR", "Global '" + global.name + "' is not initialized");
        }
        return global.value;
    }

    private void storeGlobal(int slot, Value value) {
        if (slot < 0 || slot >= globals.length) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Global slot is invalid");
        }
        VmGlobal global = globals[slot];
        if (!global.declared) {
            throw failure(VmExecutionStatus.FAILED, "NAME_ERROR",
                    "Cannot assign to synthetic global '" + global.name + "'");
        }
        global.value = value;
    }

    private Value loadBuiltin(int slot) {
        PbcModule.Function moduleFunction = moduleView.function(0).metadata();
        if (slot < 0 || slot >= moduleFunction.builtinSlots().size()) {
            throw failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID", "Built-in slot is invalid");
        }
        String name = moduleView.name(moduleFunction.builtinSlots().get(slot).nameIndex());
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
        long closureBytes = VmClosure.BYTES + (long) defaultCount * ResourceAccounting.REFERENCE_BYTES;
        accounting.checkAllocation(closureBytes);
        ObjectIdentity identity = identities.next(ValueKind.REFERENCE);
        accounting.objectAllocated(closureBytes);
        VmClosure closure = null;
        try {
            closure = new VmClosure(functionId, function.name(), identity,
                    captureEnvironment(functionId, frame.ownEnvironment()), definingModule, List.of(defaults));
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

    private VmCaptureEnvironment captureEnvironment(int targetFunction, VmCaptureEnvironment fullEnvironment) {
        Set<CaptureKey> required = requiredCaptures.getOrDefault(targetFunction, Set.of());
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
                    current = moduleView.function(current).metadata().parentFunctionId();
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
            current = moduleView.function(current).metadata().parentFunctionId();
        }
        return current;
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
        } else if (callable instanceof VmClosure closure) {
            invokeClosure(closure, arguments, false, caller);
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
            default -> GuestExceptionType.RUNTIME_ERROR;
        };
    }

    private void invokeClosure(VmClosure closure, VmCallArguments arguments, boolean requested, VmFrame caller) {
        VmModuleView definingModule = closure.moduleView();
        if (definingModule != moduleView) {
            throw failure(VmExecutionStatus.UNSUPPORTED_FEATURE, "MODULE_IMPORT_UNAVAILABLE",
                    "Cross-module calls require a module loader");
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
        List<Value> bound = argumentBinder.bind(closure, arguments);
        if (function.generator()) {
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
            for (int index = 0; index < bound.size(); index++) {
                frame.bindParameter(index, bound.get(index), bound.size());
            }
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

    private void completeReturn(VmFrame frame, Value result) {
        if (cancellationException != null) {
            dispatchException(cancellationException, origin(frame));
            return;
        }
        if (generators.completeReturn(frame, result)) {
            return;
        }
        if (callStack.peek() != frame) {
            throw failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR", "Return frame is not active");
        }
        callStack.pop();
        deactivateFrame(frame);
        frame.close();
        if (frame == requestedFrame) {
            requestedResult = result;
            requestedFrame = null;
            requestedFunctionCompleted = true;
        } else if (!callStack.isEmpty()) {
            callStack.peek().stack().push(result);
        } else {
            requestedResult = result;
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
        if (frame != moduleFrame || callStack.size() != 1 || frame.stack().size() != 0) {
            throw failure(VmExecutionStatus.FAILED, "TERMINAL_INVALID", "Invalid module HALT state");
        }
        moduleHalted = true;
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
                && !yieldRequested && !exceptionTransition && generators.isIdle();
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
        sink.accept(requestedResult);
        sink.accept(moduleEnvironment);
        if (requestedArguments != null) {
            for (Value argument : requestedArguments) {
                sink.accept(argument);
            }
        }
        generators.collectRoots(sink);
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

    private record CaptureKey(int functionId, int cellSlot) {
    }

    private static final class YieldSignal extends RuntimeException {
    }

    private static final class UnhandledGuestException extends RuntimeException {
        private final GuestExceptionValue exception;
        private final VmExceptionOrigin origin;

        private UnhandledGuestException(GuestExceptionValue exception, VmExceptionOrigin origin) {
            this.exception = exception;
            this.origin = origin;
        }

        private GuestExceptionValue exception() {
            return exception;
        }

        private VmExceptionOrigin origin() {
            return origin;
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

    private static final class VmGlobal {
        private final String name;
        private final boolean declared;
        private Value value;

        private VmGlobal(String name, boolean declared) {
            this.name = name;
            this.declared = declared;
        }
    }
}
