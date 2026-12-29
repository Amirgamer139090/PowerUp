package dev.powerup.runtime.vm;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.GuestExceptionType;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorState;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import dev.powerup.runtime.pbc.PbcModule;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Rebuilds a captured VM graph without exposing a partially restored context. */
final class VmCheckpointRestorer {
    private final VmExecutionContext context;
    private final VmCheckpointGraph.Graph graph;
    private final Object[] objects;
    private final Map<Integer, Integer> regionFunctions = new HashMap<>();
    private final long maxGraphWork;
    private long work;
    private VmCaptureEnvironment moduleEnvironment;

    private VmCheckpointRestorer(VmExecutionContext context, VmCheckpointGraph.Graph graph, long maxGraphWork) {
        this.context = context;
        this.graph = graph;
        this.maxGraphWork = maxGraphWork;
        this.objects = new Object[graph.nodes.size() + 1];
    }

    static void restore(VmExecutionContext context, VmCheckpointGraph.Graph graph, long maxGraphWork) {
        new VmCheckpointRestorer(context, graph, maxGraphWork).run();
    }

    private void run() {
        validateReachability();
        allocateValues();
        allocateIterators();
        allocateCells();
        allocateEnvironments();
        allocateClosuresAndBuiltins();
        discoverRegionFunctions();
        allocateRegions();
        allocateFrames();
        populateValues();
        validateAndApply();
        context.heap().noteUsage();
        context.heap().validate();
    }

    private void validateReachability() {
        require(graph.rootId > 0 && graph.rootId <= graph.nodes.size(), "Invalid checkpoint root");
        require(node(graph.rootId).type == VmCheckpointGraph.CONTEXT, "Checkpoint root is not a context");
        Set<Integer> reached = new HashSet<>();
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        pending.add(graph.rootId);
        int contextNodes = 0;
        while (!pending.isEmpty()) {
            tick();
            int id = pending.removeFirst();
            if (!reached.add(id)) {
                continue;
            }
            VmCheckpointGraph.Node node = node(id);
            if (node.type == VmCheckpointGraph.CONTEXT) {
                contextNodes++;
                require(id == graph.rootId, "Checkpoint contains a nested context");
            }
            collectReferences(node.values, reached, pending);
        }
        require(contextNodes == 1, "Checkpoint must contain exactly one context");
        require(reached.size() == graph.nodes.size(), "Checkpoint contains unreachable nodes");
    }

    private void collectReferences(Object value, Set<Integer> reached, ArrayDeque<Integer> pending) {
        tick();
        if (value instanceof VmCheckpointGraph.Ref reference) {
            require(reference.id() > 0 && reference.id() <= graph.nodes.size(), "Invalid checkpoint reference");
            if (!reached.contains(reference.id())) {
                pending.addLast(reference.id());
            }
        } else if (value instanceof List<?> list) {
            for (Object element : list) {
                collectReferences(element, reached, pending);
            }
        }
    }

    private void allocateValues() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            switch (node.type) {
                case VmCheckpointGraph.LIST -> objects[id] = context.runtime().list();
                case VmCheckpointGraph.DICT -> objects[id] = context.runtime().dictionary();
                case VmCheckpointGraph.RANGE -> objects[id] = context.runtime().range(
                        longField(node, 0), longField(node, 1), longField(node, 2));
                case VmCheckpointGraph.STRING -> objects[id] = context.runtime().string(stringField(node, 0, false));
                case VmCheckpointGraph.INTEGER -> objects[id] = context.runtime().integer(longField(node, 0));
                case VmCheckpointGraph.FLOAT -> objects[id] = context.runtime().floating(
                        Double.longBitsToDouble(longField(node, 0)));
                case VmCheckpointGraph.BOOLEAN -> objects[id] = context.runtime().bool(booleanField(node, 0));
                case VmCheckpointGraph.NONE -> objects[id] = context.runtime().none();
                case VmCheckpointGraph.GUEST_EXCEPTION -> allocateGuestException(node, id);
                default -> {
                    // Internal nodes are allocated in their dedicated phases.
                }
            }
        }
    }

    private void allocateGuestException(VmCheckpointGraph.Node node, int id) {
        String typeName = stringField(node, 0, false);
        GuestExceptionType type;
        try {
            type = GuestExceptionType.valueOf(typeName);
        } catch (IllegalArgumentException exception) {
            throw invalid("Unknown guest exception type in checkpoint", exception);
        }
        require(type.isOrdinary(), "Checkpoint contains a non-ordinary guest exception");
        String message = stringField(node, 1, false);
        objects[id] = context.runtime().guestException(type, message);
    }

    private void allocateIterators() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            if (node.type != VmCheckpointGraph.ITERATOR) {
                continue;
            }
            IteratorState.Kind kind = switch (intField(node, 0)) {
                case 0 -> IteratorState.Kind.LIST;
                case 1 -> IteratorState.Kind.DICT;
                case 2 -> IteratorState.Kind.STRING;
                case 3 -> IteratorState.Kind.RANGE;
                default -> throw invalid("iterator kind is invalid");
            };
            Value source = value(reference(node, 1), "iterator source");
            require(source != null, "Iterator source is missing");
            long position = longField(node, 2);
            long expectedModification = longField(node, 3);
            boolean exhausted = booleanField(node, 4);
            require(expectedModification >= 0, "Iterator modification counter is negative");
            switch (kind) {
                case LIST -> require(source instanceof ListValue, "List iterator has a non-list source");
                case DICT -> require(source instanceof DictValue, "Dictionary iterator has a non-dictionary source");
                case STRING -> require(source instanceof StringValue, "String iterator has a non-string source");
                case RANGE -> require(source instanceof RangeValue, "Range iterator has a non-range source");
            }
            if (kind != IteratorState.Kind.RANGE) {
                require(position >= 0 && position <= Integer.MAX_VALUE, "Iterator cursor is out of range");
            }
            IteratorState state = IteratorState.of(kind, source, position, expectedModification, exhausted);
            objects[id] = context.runtime().restoreIterator(state);
        }
    }

    private void allocateCells() {
        for (int id = 1; id < objects.length; id++) {
            if (node(id).type != VmCheckpointGraph.CELL) {
                continue;
            }
            VmCell cell = new VmCell();
            context.accounting().objectAllocated(VmCell.BYTES);
            context.heap().registerAllocated(cell, VmCell.BYTES, false, cell::collectReferences);
            objects[id] = cell;
        }
    }

    private void allocateEnvironments() {
        List<Integer> ids = new ArrayList<>();
        for (int id = 1; id < objects.length; id++) {
            if (node(id).type == VmCheckpointGraph.ENVIRONMENT) {
                ids.add(id);
            }
        }
        Map<Integer, Integer> depths = new HashMap<>();
        for (int id : ids) {
            depths.put(id, environmentDepth(id));
        }
        ids.sort(Comparator.comparingInt(depths::get));
        int moduleEnvironments = 0;
        for (int id : ids) {
            VmCheckpointGraph.Node node = node(id);
            long functionId = longField(node, 0);
            require(functionId >= -1 && functionId < context.moduleView().functions().size(),
                    "Capture environment function is invalid");
            List<VmCheckpointGraph.Ref> cellRefs = references(node, 1, false);
            List<Integer> slots = integers(node, 3);
            require(cellRefs != null && slots != null && cellRefs.size() == slots.size(),
                    "Capture environment cell metadata is inconsistent");
            Set<Integer> uniqueSlots = new HashSet<>();
            Map<Integer, VmCell> cells = new TreeMap<>();
            for (int index = 0; index < cellRefs.size(); index++) {
                int slot = slots.get(index);
                require(slot >= 0 && uniqueSlots.add(slot), "Capture environment cell slot is invalid");
                VmCell cell = cell(cellRefs.get(index));
                cells.put(slot, cell);
            }
            VmCaptureEnvironment parent = environment(referenceOrNull(node, 2), true);
            VmCaptureEnvironment environment;
            if (functionId == -1) {
                require(cells.isEmpty() && parent == null, "Empty capture environment has children");
                environment = VmCaptureEnvironment.empty();
            } else if (functionId == 0 && cells.isEmpty() && parent == null) {
                moduleEnvironments++;
                require(moduleEnvironments == 1, "Checkpoint contains multiple module environments");
                environment = VmCaptureEnvironment.module();
                context.heap().registerAllocated(environment, 0, false, environment::collectReferences);
                moduleEnvironment = environment;
            } else {
                require(functionId >= 0, "Capture environment function is invalid");
                int cellCount = Math.toIntExact(context.moduleView().function((int) functionId).metadata().cellCount());
                for (int slot : cells.keySet()) {
                    require(slot < cellCount, "Capture environment cell slot is outside the function");
                }
                environment = new VmCaptureEnvironment((int) functionId, cells, parent);
                context.accounting().objectAllocated(VmCaptureEnvironment.BYTES);
                context.heap().registerAllocated(environment, VmCaptureEnvironment.BYTES, false,
                        environment::collectReferences);
            }
            objects[id] = environment;
        }
        require(moduleEnvironment != null, "Checkpoint module environment is missing");
    }

    private int environmentDepth(int id) {
        int depth = 0;
        int current = id;
        Set<Integer> visited = new HashSet<>();
        long maximum = (long) context.profile().maxCallDepth() + 1;
        while (true) {
            require(visited.add(current), "Capture environment parent cycle");
            VmCheckpointGraph.Node node = node(current);
            require(node.type == VmCheckpointGraph.ENVIRONMENT, "Capture environment parent has the wrong type");
            VmCheckpointGraph.Ref parent = referenceOrNull(node, 2);
            if (parent == null) {
                return depth;
            }
            depth++;
            require(depth <= maximum, "Capture environment depth exceeds the execution profile");
            current = parent.id();
        }
    }

    private void allocateClosuresAndBuiltins() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            if (node.type == VmCheckpointGraph.CLOSURE) {
                int functionId = functionId(longField(node, 0), true);
                VmCaptureEnvironment environment = environment(reference(node, 1), "closure environment");
                VmFunction function = context.moduleView().function(functionId);
                VmClosure closure = new VmClosure(functionId, function.name(),
                        context.newIdentity(ValueKind.REFERENCE), environment, context.moduleView(), List.of());
                context.accounting().objectAllocated(VmClosure.BYTES);
                context.heap().registerAllocated(closure, VmClosure.BYTES, true, closure::collectReferences);
                objects[id] = closure;
            } else if (node.type == VmCheckpointGraph.BUILTIN) {
                String name = stringField(node, 0, false);
                require(VmBuiltin.SUPPORTED.contains(name), "Checkpoint contains an unsupported builtin");
                VmBuiltin builtin = new VmBuiltin(name, context.newIdentity(ValueKind.REFERENCE));
                context.accounting().objectAllocated(VmBuiltin.BYTES);
                context.heap().registerAllocated(builtin, VmBuiltin.BYTES, true, null);
                objects[id] = builtin;
            }
        }
    }

    private void discoverRegionFunctions() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node frame = node(id);
            if (frame.type != VmCheckpointGraph.FRAME) {
                continue;
            }
            int functionId = functionId(longField(frame, 0), false);
            List<VmCheckpointGraph.Ref> regions = references(frame, 8, false);
            require(regions != null, "Frame exception region list is missing");
            Set<Integer> unique = new HashSet<>();
            for (VmCheckpointGraph.Ref reference : regions) {
                require(reference != null && node(reference.id()).type == VmCheckpointGraph.EXCEPTION_REGION,
                        "Frame exception region reference has the wrong type");
                require(unique.add(reference.id()), "Frame contains a duplicate exception region");
                Integer previous = regionFunctions.putIfAbsent(reference.id(), functionId);
                require(previous == null || previous == functionId, "Exception region is shared by incompatible functions");
            }
        }
    }

    private void allocateRegions() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            if (node.type != VmCheckpointGraph.EXCEPTION_REGION) {
                continue;
            }
            Integer functionId = regionFunctions.get(id);
            require(functionId != null, "Exception region is not owned by a frame");
            int recordIndex = exactInt(longField(node, 0), "Exception region record index");
            List<PbcModule.ExceptionRecord> records = context.moduleView().module().exceptionRecords();
            require(recordIndex >= 0 && recordIndex < records.size(), "Exception region record index is invalid");
            PbcModule.ExceptionRecord record = records.get(recordIndex);
            require(record.functionId() == functionId, "Exception region record belongs to another function");
            long entryStackHeight = longField(node, 1);
            require(entryStackHeight >= 0 && entryStackHeight <= context.profile().maxOperandStack(),
                    "Exception region stack height is invalid");
            int stateOrdinal = intField(node, 2);
            require(stateOrdinal >= 0 && stateOrdinal < VmExceptionRegion.State.values().length,
                    "Exception region state is invalid");
            int pendingOrdinal = intField(node, 3);
            require(pendingOrdinal >= 0 && pendingOrdinal < VmExceptionRegion.Pending.values().length,
                    "Exception region pending action is invalid");
            VmExceptionRegion.State state = VmExceptionRegion.State.values()[stateOrdinal];
            VmExceptionRegion.Pending pending = VmExceptionRegion.Pending.values()[pendingOrdinal];
            GuestExceptionValue pendingException = exception(referenceOrNull(node, 4), true);
            Value pendingReturn = value(referenceOrNull(node, 7), "pending return");
            long originFunction = longField(node, 5);
            long originOffset = longField(node, 6);
            VmExceptionOrigin origin = null;
            if (originFunction != -1 || originOffset != -1) {
                int originId = functionId(originFunction, false);
                require(originId >= 0 && validOffset(originId, originOffset), "Exception origin is invalid");
                origin = new VmExceptionOrigin(originId, originOffset);
            }
            long target = longField(node, 8);
            require(target >= -1 && target <= Integer.MAX_VALUE, "Exception pending target is invalid");
            validatePending(pending, state, pendingException, pendingReturn, target, functionId);
            VmExceptionRegion region = new VmExceptionRegion(recordIndex, record, (int) entryStackHeight);
            region.state(state);
            region.pending(pending);
            region.pendingException(pendingException);
            region.pendingOrigin(origin);
            region.pendingReturn(pendingReturn);
            region.pendingTarget((int) target);
            context.accounting().objectAllocated(VmExceptionRegion.BYTES);
            context.heap().registerAllocated(region, VmExceptionRegion.BYTES, false, region::collectReferences);
            objects[id] = region;
        }
    }

    private void validatePending(VmExceptionRegion.Pending pending, VmExceptionRegion.State state,
                                 GuestExceptionValue exception, Value returnValue, long target, int functionId) {
        if (state == VmExceptionRegion.State.PROTECTED) {
            require(pending == VmExceptionRegion.Pending.NONE, "Protected region has a pending action");
        } else {
            require(pending != VmExceptionRegion.Pending.NONE, "Finally region has no pending action");
        }
        switch (pending) {
            case NONE -> require(exception == null && returnValue == null && target == -1,
                    "Inactive pending action has payload");
            case NORMAL -> require(exception == null && returnValue == null && target == -1,
                    "Normal finally action has payload");
            case EXCEPTION -> require(exception != null && returnValue == null && target == -1,
                    "Exception finally action is inconsistent");
            case RETURN -> require(exception == null && returnValue != null && target == -1,
                    "Return finally action is inconsistent");
            case JUMP -> require(exception == null && returnValue == null && target >= 0
                            && target < context.moduleView().function(functionId).instructionCount(),
                    "Jump finally action is inconsistent");
        }
    }

    private void allocateFrames() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            if (node.type != VmCheckpointGraph.FRAME) {
                continue;
            }
            int functionId = functionId(longField(node, 0), false);
            VmFunction function = context.moduleView().function(functionId);
            long ip = longField(node, 1);
            require(ip >= 0 && ip <= function.instructionCount(), "Frame instruction pointer is invalid");
            int localCount = Math.toIntExact(function.metadata().localCount());
            int cellCount = Math.toIntExact(function.metadata().cellCount());
            List<VmCheckpointGraph.Ref> localRefs = references(node, 2, false);
            List<Boolean> initialized = booleans(node, 3);
            List<VmCheckpointGraph.Ref> cellRefs = references(node, 4, false);
            require(localRefs != null && initialized != null && localRefs.size() == localCount
                    && initialized.size() == localCount, "Frame local metadata is inconsistent");
            require(cellRefs != null && cellRefs.size() == cellCount, "Frame cell metadata is inconsistent");
            Value[] locals = new Value[localCount];
            boolean[] localInitialized = new boolean[localCount];
            for (int index = 0; index < localCount; index++) {
                localInitialized[index] = initialized.get(index);
                locals[index] = value(localRefs.get(index), "local");
                require(localInitialized[index] == (locals[index] != null),
                        "Frame local initialization flag is inconsistent");
            }
            VmCell[] cells = new VmCell[cellCount];
            for (int index = 0; index < cellCount; index++) {
                cells[index] = cell(cellRefs.get(index));
            }
            VmCaptureEnvironment parent = environment(reference(node, 5), "frame parent environment");
            VmCaptureEnvironment own = environment(reference(node, 6), "frame own environment");
            if (functionId == 0) {
                require(parent == moduleEnvironment && own == moduleEnvironment,
                        "Module frame environment is inconsistent");
            } else {
                require(own.functionId() == functionId, "Frame own environment has the wrong function");
                require(own.cells().size() == cellCount, "Frame own environment cell count is inconsistent");
                for (int index = 0; index < cellCount; index++) {
                    require(own.cells().get(index) == cells[index], "Frame cell and environment differ");
                }
            }
            List<VmCheckpointGraph.Ref> stackRefs = references(node, 7, false);
            require(stackRefs != null, "Frame operand stack is missing");
            require(stackRefs.size() <= context.profile().maxOperandStack()
                            && stackRefs.size() <= function.metadata().maxStack(),
                    "Frame operand stack exceeds its limit");
            OperandStack stack = new OperandStack(context, context.profile().maxOperandStack());
            for (VmCheckpointGraph.Ref reference : stackRefs) {
                Value value = value(reference, "operand stack");
                require(value != null, "Operand stack contains an empty reference");
                stack.push(value);
            }
            List<VmCheckpointGraph.Ref> regionRefs = references(node, 8, false);
            require(regionRefs != null && regionRefs.size() <= context.profile().verificationProfile().limits()
                    .maxExceptionNesting(), "Frame exception nesting exceeds its limit");
            ArrayDeque<VmExceptionRegion> regions = new ArrayDeque<>();
            for (VmCheckpointGraph.Ref reference : regionRefs) {
                VmExceptionRegion region = region(reference);
                require(regionFunctions.get(reference.id()) == functionId,
                        "Frame exception region belongs to another function");
                regions.addLast(region);
            }
            long frameBytes = VmFrame.BYTES + (long) localCount * dev.powerup.runtime.ResourceAccounting.REFERENCE_BYTES
                    + (long) cellCount * dev.powerup.runtime.ResourceAccounting.REFERENCE_BYTES;
            context.accounting().objectAllocated(frameBytes);
            VmFrame frame = new VmFrame(context, function, context.moduleView(), stack, locals, localInitialized, cells,
                    parent, own, frameBytes);
            frame.ip((int) ip);
            for (VmExceptionRegion region : regions) {
                frame.pushExceptionRegion(region);
            }
            context.heap().registerAllocated(frame, frameBytes, false, frame::collectReferences);
            objects[id] = frame;
        }
    }

    private void populateValues() {
        for (int id = 1; id < objects.length; id++) {
            VmCheckpointGraph.Node node = node(id);
            switch (node.type) {
                case VmCheckpointGraph.LIST -> {
                    List<VmCheckpointGraph.Ref> refs = references(node, 0, false);
                    require(refs != null, "List contents are missing");
                    List<Value> values = new ArrayList<>(refs.size());
                    for (VmCheckpointGraph.Ref ref : refs) {
                        Value value = value(ref, "list element");
                        require(value != null, "List contains an empty reference");
                        values.add(value);
                    }
                    context.runtime().restoreListContents((ListValue) objects[id], values, longField(node, 1));
                }
                case VmCheckpointGraph.DICT -> {
                    List<VmCheckpointGraph.Ref> refs = references(node, 0, false);
                    require(refs != null && refs.size() % 2 == 0, "Dictionary contents are inconsistent");
                    List<DictionaryEntry> entries = new ArrayList<>(refs.size() / 2);
                    for (int index = 0; index < refs.size(); index += 2) {
                        Value key = value(refs.get(index), "dictionary key");
                        Value value = value(refs.get(index + 1), "dictionary value");
                        require(key != null && value != null, "Dictionary contains an empty reference");
                        entries.add(new DictionaryEntry(key, value));
                    }
                    context.runtime().restoreDictionaryContents((DictValue) objects[id], entries, longField(node, 1));
                }
                case VmCheckpointGraph.CELL -> {
                    VmCell cell = (VmCell) objects[id];
                    boolean initialized = booleanField(node, 1);
                    VmCheckpointGraph.Ref ref = referenceOrNull(node, 0);
                    require(initialized == (ref != null), "Cell initialization flag is inconsistent");
                    if (initialized) {
                        Value value = value(ref, "cell value");
                        require(value != null, "Cell contains an empty reference");
                        cell.set(value);
                    }
                }
                case VmCheckpointGraph.GUEST_EXCEPTION -> {
                    VmCheckpointGraph.Ref ref = referenceOrNull(node, 2);
                    if (ref != null) {
                        GuestExceptionValue exception = (GuestExceptionValue) objects[id];
                        GuestExceptionValue cause = exception(reference(node, 2), true);
                        require(cause != exception, "Exception context cannot be self-referential");
                        context.runtime().contextualize(exception, cause);
                    }
                }
                default -> {
                    // Other node kinds have no mutable value payload.
                }
            }
        }
    }

    private void validateAndApply() {
        VmCheckpointGraph.Node root = node(graph.rootId);
        VmExecutionContext.ContextState state = new VmExecutionContext.ContextState();
        state.requestedFunction = stringField(root, 0, true);
        require(Objects.equals(state.requestedFunction, context.requestedFunction()),
                "Checkpoint requested function does not match the session");
        List<VmCheckpointGraph.Ref> argumentRefs = references(root, 1, true);
        state.requestedArguments = values(argumentRefs, "requested arguments");
        if (state.requestedFunction == null) {
            require(state.requestedArguments == null, "Module execution has function arguments");
            require(!state.requestedFunctionStarted && !state.requestedFunctionCompleted && state.requestedResult == null,
                    "Module execution has function-specific result state");
        } else {
            require(state.requestedArguments != null
                            && state.requestedArguments.size() <= context.profile().maxCallArguments(),
                    "Requested function arguments are invalid");
            for (Value argument : state.requestedArguments) {
                require(argument != null, "Requested function argument is null");
            }
        }
        state.requestedFrame = frame(referenceOrNull(root, 2), true);
        state.requestedResult = value(referenceOrNull(root, 3), "requested result");
        state.requestedFunctionStarted = booleanField(root, 4);
        state.requestedFunctionCompleted = booleanField(root, 5);
        state.moduleHalted = booleanField(root, 6);
        state.moduleFrame = frame(reference(root, 7), "module frame");
        state.moduleEnvironment = environment(reference(root, 8), "module environment");
        require(state.moduleFrame.function().id() == 0 && state.moduleEnvironment == moduleEnvironment,
                "Module frame metadata is inconsistent");
        List<VmCheckpointGraph.Ref> stackRefs = references(root, 9, false);
        require(stackRefs != null && !stackRefs.isEmpty(), "Call stack is empty");
        require(stackRefs.size() <= context.profile().maxCallDepth() + 1, "Call stack exceeds its limit");
        state.callStack = new ArrayList<>(stackRefs.size());
        Set<VmFrame> uniqueFrames = new HashSet<>();
        for (VmCheckpointGraph.Ref ref : stackRefs) {
            VmFrame frame = frame(ref, "call stack");
            require(frame != null && uniqueFrames.add(frame), "Call stack contains an invalid frame");
            state.callStack.add(frame);
        }
        require(state.callStack.contains(state.moduleFrame), "Module frame is not active");
        require(state.requestedFrame == null || state.callStack.contains(state.requestedFrame),
                "Requested frame is not active");
        require(!state.requestedFunctionCompleted || state.requestedFunctionStarted,
                "Completed function was not started");
        require(state.requestedFunctionStarted || state.requestedFrame == null,
                "Requested frame exists before function startup");
        if (state.requestedFunction == null) {
            require(state.requestedFrame == null, "Module execution has a requested frame");
        } else if (state.requestedFunctionStarted && !state.requestedFunctionCompleted) {
            require(state.requestedFrame != null, "Started function has no active frame");
        }
        if (state.requestedFunctionCompleted) {
            require(state.requestedResult != null, "Completed function has no result");
        }
        List<VmCheckpointGraph.Ref> globalRefs = references(root, 10, false);
        require(globalRefs != null && globalRefs.size() == context.globalCount(), "Global slot count is invalid");
        state.globalValues = values(globalRefs, "global");
        List<VmCheckpointGraph.Ref> constantRefs = references(root, 11, false);
        List<Boolean> loaded = booleans(root, 12);
        require(constantRefs != null && loaded != null && constantRefs.size() == context.constantCount()
                && loaded.size() == context.constantCount(), "Constant cache metadata is invalid");
        state.constants = new Value[constantRefs.size()];
        state.constantLoaded = new boolean[loaded.size()];
        for (int index = 0; index < constantRefs.size(); index++) {
            state.constantLoaded[index] = loaded.get(index);
            state.constants[index] = value(constantRefs.get(index), "constant");
            require(state.constantLoaded[index] == (state.constants[index] != null),
                    "Constant initialization flag is inconsistent");
            if (state.constantLoaded[index]) {
                require(constantMatches(state.constants[index], context.moduleView().module().constants().get(index)),
                        "Constant cache value does not match the module");
            }
        }
        List<VmCheckpointGraph.Ref> builtinRefs = references(root, 13, false);
        require(builtinRefs != null, "Builtin cache is missing");
        state.builtinCache = new ArrayList<>(builtinRefs.size());
        Set<String> builtinNames = new HashSet<>();
        for (VmCheckpointGraph.Ref ref : builtinRefs) {
            Object value = object(ref);
            require(value instanceof VmBuiltin, "Builtin cache contains a non-builtin value");
            VmBuiltin builtin = (VmBuiltin) value;
            require(builtinNames.add(builtin.name()), "Builtin cache contains a duplicate name");
            require(moduleHasBuiltin(builtin.name()), "Builtin cache name is not in the module");
            state.builtinCache.add(builtin);
        }
        List<Integer> callKeys = integers(root, 14);
        List<Integer> callCounts = integers(root, 15);
        require(callKeys != null && callCounts != null && callKeys.size() == callCounts.size(),
                "Active-call metadata is inconsistent");
        state.activeCalls = new HashMap<>();
        for (int index = 0; index < callKeys.size(); index++) {
            int functionId = callKeys.get(index);
            int count = callCounts.get(index);
            require(functionId > 0 && functionId < context.moduleView().functions().size() && count > 0,
                    "Active-call metadata is invalid");
            require(state.activeCalls.put(functionId, count) == null, "Duplicate active-call function");
        }
        Map<Integer, Integer> expectedCalls = new HashMap<>();
        for (VmFrame frame : state.callStack) {
            if (frame.function().id() > 0) {
                expectedCalls.merge(frame.function().id(), 1, Integer::sum);
            }
        }
        require(state.activeCalls.equals(expectedCalls), "Active-call counts do not match the call stack");
        state.executedInstructions = longField(root, 16);
        require(state.executedInstructions >= 0 && state.executedInstructions <= context.profile().maxInstructions(),
                "Executed instruction count exceeds the execution profile");
        long currentFunction = longField(root, 17);
        require(currentFunction >= -1 && currentFunction < context.moduleView().functions().size(),
                "Current function is invalid");
        state.currentFunctionId = (int) currentFunction;
        state.currentOffset = longField(root, 18);
        require(state.currentOffset >= -1, "Current instruction offset is invalid");
        if (state.currentFunctionId == -1) {
            require(state.currentOffset == -1, "Module current offset is inconsistent");
        } else if (state.currentOffset >= 0) {
            require(validOffset(state.currentFunctionId, state.currentOffset), "Current instruction offset is invalid");
        }
        state.cancellationRequested = booleanField(root, 19);
        state.cancellationException = exception(referenceOrNull(root, 20), true);
        require(!state.cancellationRequested && state.cancellationException == null,
                "A cancelled context is not checkpointable");
        context.applyRestoredState(state);
    }

    private boolean constantMatches(Value value, PbcModule.Constant constant) {
        return switch (constant.kind()) {
            case 0 -> value instanceof NoneValue;
            case 1 -> value instanceof BooleanValue bool && bool.value() == constant.booleanValue();
            case 2 -> value instanceof IntValue integer && integer.value() == constant.integerValue();
            case 3 -> value instanceof FloatValue floating
                    && Double.doubleToRawLongBits(floating.value()) == constant.floatBits();
            case 4 -> value instanceof StringValue string && constant.stringValue() != null
                    && string.value().equals(new String(constant.stringValue().utf8(), java.nio.charset.StandardCharsets.UTF_8));
            default -> false;
        };
    }

    private boolean moduleHasBuiltin(String name) {
        for (PbcModule.BuiltinSlot slot : context.moduleView().function(0).metadata().builtinSlots()) {
            if (context.moduleView().name(slot.nameIndex()).equals(name)) {
                return true;
            }
        }
        return false;
    }

    private boolean validOffset(int functionId, long offset) {
        VmFunction function = context.moduleView().function(functionId);
        if (offset == function.metadata().codeOffset()) {
            return true;
        }
        for (VmInstruction instruction : function.instructions()) {
            if (instruction.offset() == offset) {
                return true;
            }
        }
        return false;
    }

    private List<Value> values(List<VmCheckpointGraph.Ref> refs, String description) {
        if (refs == null) {
            return null;
        }
        List<Value> result = new ArrayList<>(refs.size());
        for (VmCheckpointGraph.Ref ref : refs) {
            result.add(value(ref, description));
        }
        return result;
    }

    private VmFrame frame(VmCheckpointGraph.Ref ref, String description) {
        Object value = object(ref);
        if (value == null) {
            return null;
        }
        require(value instanceof VmFrame, description + " has the wrong type");
        return (VmFrame) value;
    }

    private VmFrame frame(VmCheckpointGraph.Ref ref, boolean nullable) {
        return frame(ref, "frame");
    }

    private VmCaptureEnvironment environment(VmCheckpointGraph.Ref ref, String description) {
        Object value = object(ref);
        require(value instanceof VmCaptureEnvironment, description + " has the wrong type");
        return (VmCaptureEnvironment) value;
    }

    private VmCaptureEnvironment environment(VmCheckpointGraph.Ref ref, boolean nullable) {
        Object value = object(ref);
        if (value == null && nullable) {
            return null;
        }
        require(value instanceof VmCaptureEnvironment, "Capture environment has the wrong type");
        return (VmCaptureEnvironment) value;
    }

    private VmCell cell(VmCheckpointGraph.Ref ref) {
        Object value = object(ref);
        require(value instanceof VmCell, "Cell reference has the wrong type");
        return (VmCell) value;
    }

    private VmExceptionRegion region(VmCheckpointGraph.Ref ref) {
        Object value = object(ref);
        require(value instanceof VmExceptionRegion, "Exception region reference has the wrong type");
        return (VmExceptionRegion) value;
    }

    private GuestExceptionValue exception(VmCheckpointGraph.Ref ref, boolean nullable) {
        Object value = object(ref);
        if (value == null && nullable) {
            return null;
        }
        require(value instanceof GuestExceptionValue, "Guest exception reference has the wrong type");
        return (GuestExceptionValue) value;
    }

    private Value value(VmCheckpointGraph.Ref ref, String description) {
        Object value = object(ref);
        if (value != null) {
            require(value instanceof Value, description + " has the wrong type");
        }
        return (Value) value;
    }

    private Object object(VmCheckpointGraph.Ref ref) {
        if (ref == null) {
            return null;
        }
        require(ref.id() > 0 && ref.id() < objects.length, "Checkpoint reference is outside the graph");
        return objects[ref.id()];
    }

    private VmCheckpointGraph.Ref reference(VmCheckpointGraph.Node node, int index) {
        VmCheckpointGraph.Ref ref = referenceOrNull(node, index);
        require(ref != null, "Required checkpoint reference is missing");
        return ref;
    }

    private VmCheckpointGraph.Ref referenceOrNull(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        if (value == null) {
            return null;
        }
        require(value instanceof VmCheckpointGraph.Ref, "Expected a checkpoint reference");
        return (VmCheckpointGraph.Ref) value;
    }

    private List<VmCheckpointGraph.Ref> references(VmCheckpointGraph.Node node, int index, boolean nullable) {
        Object value = node.values.get(index);
        if (value == null && nullable) {
            return null;
        }
        require(value instanceof List<?>, "Expected a checkpoint reference list");
        List<VmCheckpointGraph.Ref> result = new ArrayList<>();
        for (Object element : (List<?>) value) {
            if (element == null) {
                result.add(null);
            } else {
                require(element instanceof VmCheckpointGraph.Ref, "Invalid checkpoint reference list entry");
                result.add((VmCheckpointGraph.Ref) element);
            }
        }
        return result;
    }

    private List<Boolean> booleans(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        require(value instanceof List<?>, "Expected a boolean list");
        List<Boolean> result = new ArrayList<>();
        for (Object element : (List<?>) value) {
            require(element instanceof Boolean, "Invalid boolean list entry");
            result.add((Boolean) element);
        }
        return result;
    }

    private List<Integer> integers(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        require(value instanceof List<?>, "Expected an integer list");
        List<Integer> result = new ArrayList<>();
        for (Object element : (List<?>) value) {
            require(element instanceof Integer, "Invalid integer list entry");
            result.add((Integer) element);
        }
        return result;
    }

    private long longField(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        require(value instanceof Long, "Expected a long field");
        return (Long) value;
    }

    private int intField(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        require(value instanceof Integer, "Expected an integer field");
        return (Integer) value;
    }

    private int exactInt(long value, String description) {
        require(value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE, description + " is out of range");
        return (int) value;
    }

    private boolean booleanField(VmCheckpointGraph.Node node, int index) {
        Object value = node.values.get(index);
        require(value instanceof Boolean, "Expected a boolean field");
        return (Boolean) value;
    }

    private String stringField(VmCheckpointGraph.Node node, int index, boolean nullable) {
        Object value = node.values.get(index);
        if (value == null && nullable) {
            return null;
        }
        require(value instanceof String, "Expected a string field");
        return (String) value;
    }

    private int functionId(long id, boolean closure) {
        require(id >= (closure ? 1 : 0) && id < context.moduleView().functions().size(),
                "Function identifier is outside the module");
        return (int) id;
    }

    private VmCheckpointGraph.Node node(int id) {
        require(id > 0 && id <= graph.nodes.size(), "Checkpoint node is outside the graph");
        return graph.nodes.get(id - 1);
    }

    private void tick() {
        work++;
        require(work <= maxGraphWork, "Checkpoint graph work limit exceeded");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw invalid(message);
        }
    }

    private IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private IllegalArgumentException invalid(String message, Throwable cause) {
        return new IllegalArgumentException(message, cause);
    }
}
