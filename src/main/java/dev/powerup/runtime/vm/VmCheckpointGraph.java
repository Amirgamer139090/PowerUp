package dev.powerup.runtime.vm;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorState;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

final class VmCheckpointGraph {
    static final int CONTEXT = 1;
    static final int FRAME = 2;
    static final int CELL = 3;
    static final int ENVIRONMENT = 4;
    static final int CLOSURE = 5;
    static final int BUILTIN = 6;
    static final int EXCEPTION_REGION = 7;
    static final int GUEST_EXCEPTION = 8;
    static final int LIST = 9;
    static final int DICT = 10;
    static final int RANGE = 11;
    static final int STRING = 12;
    static final int INTEGER = 13;
    static final int FLOAT = 14;
    static final int BOOLEAN = 15;
    static final int NONE = 16;
    static final int ITERATOR = 17;

    private VmCheckpointGraph() {
    }

    record Ref(int id) {
    }

    static final class Node {
        final int type;
        final List<Object> values;

        Node(int type, List<Object> values) {
            this.type = type;
            this.values = Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    static final class Graph {
        final List<Node> nodes;
        final int rootId;

        Graph(List<Node> nodes, int rootId) {
            this.nodes = List.copyOf(nodes);
            this.rootId = rootId;
        }

        Node node(int id) {
            if (id <= 0 || id > nodes.size()) {
                throw new IllegalArgumentException("Invalid checkpoint reference");
            }
            return nodes.get(id - 1);
        }
    }

    static final class Builder {
        private final IdentityHashMap<Object, Integer> ids = new IdentityHashMap<>();
        private final ArrayList<Object> objects = new ArrayList<>();
        private final ArrayDeque<Object> pending = new ArrayDeque<>();
        private long work;
        private long maximumObjects = 1_000_000;
        private long maximumWork = 1_000_000;

        Graph build(VmExecutionContext.ContextState root, VmCheckpointProfile profile) {
            this.maximumObjects = profile.maxObjects();
            this.maximumWork = profile.maxGraphWork();
            int rootId = intern(root);
            while (!pending.isEmpty()) {
                Object value = pending.removeFirst();
                work++;
                if (work > maximumWork) {
                    throw new IllegalArgumentException("Checkpoint graph work limit exceeded");
                }
                for (Object child : children(value)) {
                    if (child != null) {
                        intern(child);
                        work++;
                        if (work > maximumWork) {
                            throw new IllegalArgumentException("Checkpoint graph work limit exceeded");
                        }
                    }
                }
            }
            List<Node> nodes = new ArrayList<>(objects.size());
            for (Object object : objects) {
                nodes.add(nodeFor(object));
            }
            return new Graph(nodes, rootId);
        }

        private int intern(Object value) {
            Integer existing = ids.get(value);
            if (existing != null) {
                return existing;
            }
            typeOf(value);
            if (value instanceof VmClosure closure && closure.moduleView().formatVersion() == PbcModule.FORMAT_V2) {
                throw new IllegalArgumentException("V2 closure state cannot be represented by checkpoint version 1");
            }
            if (objects.size() >= maximumObjects) {
                throw new IllegalArgumentException("Checkpoint object limit exceeded");
            }
            int id = objects.size() + 1;
            ids.put(value, id);
            objects.add(value);
            pending.addLast(value);
            return id;
        }

        private Ref ref(Object value) {
            if (value == null) {
                return null;
            }
            Integer id = ids.get(value);
            if (id == null) {
                throw new IllegalArgumentException("Checkpoint child was not discovered");
            }
            return new Ref(id);
        }

        private List<Ref> refs(Iterable<?> values) {
            if (values == null) {
                return null;
            }
            List<Ref> result = new ArrayList<>();
            for (Object value : values) {
                result.add(ref(value));
            }
            return Collections.unmodifiableList(result);
        }

        private List<Ref> refs(Object[] values) {
            if (values == null) {
                return null;
            }
            List<Ref> result = new ArrayList<>(values.length);
            for (Object value : values) {
                result.add(ref(value));
            }
            return Collections.unmodifiableList(result);
        }

        private List<Boolean> booleans(boolean[] values) {
            List<Boolean> result = new ArrayList<>(values.length);
            for (boolean value : values) {
                result.add(value);
            }
            return Collections.unmodifiableList(result);
        }

        private List<Integer> intList(Iterable<Integer> values) {
            List<Integer> result = new ArrayList<>();
            for (Integer value : values) {
                result.add(value);
            }
            return Collections.unmodifiableList(result);
        }

        private List<Object> children(Object value) {
            if (value instanceof VmExecutionContext.ContextState state) {
                List<Object> result = new ArrayList<>();
                if (state.requestedArguments != null) {
                    result.addAll(state.requestedArguments);
                }
                result.add(state.requestedFrame);
                result.add(state.requestedResult);
                result.add(state.moduleFrame);
                result.add(state.moduleEnvironment);
                result.addAll(state.callStack);
                result.addAll(state.globalValues);
                for (Value constant : state.constants) {
                    result.add(constant);
                }
                result.addAll(state.builtinCache);
                result.add(state.cancellationException);
                return result;
            }
            if (value instanceof VmFrame frame) {
                List<Object> result = new ArrayList<>();
                for (int index = 0; index < frame.localCount(); index++) {
                    if (frame.localInitialized(index)) {
                        result.add(frame.local(index));
                    }
                }
                for (int index = 0; index < frame.cellCount(); index++) {
                    result.add(frame.cellAt(index));
                }
                result.add(frame.parentEnvironment());
                result.add(frame.ownEnvironment());
                result.addAll(frame.stack().values());
                result.addAll(frame.exceptionRegions());
                return result;
            }
            if (value instanceof VmCell cell) {
                return cell.isInitialized() ? fields(cell.get()) : fields();
            }
            if (value instanceof VmCaptureEnvironment environment) {
                List<Object> result = new ArrayList<>(environment.cells().values());
                result.add(environment.parent());
                return result;
            }
            if (value instanceof VmClosure closure) {
                return fields(closure.environment());
            }
            if (value instanceof VmExceptionRegion region) {
                List<Object> result = new ArrayList<>();
                result.add(region.pendingException());
                result.add(region.pendingReturn());
                return result;
            }
            if (value instanceof GuestExceptionValue exception) {
                return exception.context().isPresent() ? fields(exception.context().orElseThrow()) : fields();
            }
            if (value instanceof ListValue list) {
                return new ArrayList<>(list.elements());
            }
            if (value instanceof dev.powerup.runtime.DictValue dictionary) {
                List<Object> result = new ArrayList<>();
                for (DictionaryEntry entry : dictionary.entries()) {
                    result.add(entry.key());
                    result.add(entry.value());
                }
                return result;
            }
            if (value instanceof IteratorValue iterator) {
                return fields(IteratorState.capture(iterator).source());
            }
            typeOf(value);
            return fields();
        }

        private Node nodeFor(Object value) {
            if (value instanceof VmExecutionContext.ContextState state) {
                List<Object> fields = new ArrayList<>();
                fields.add(state.requestedFunction);
                fields.add(refs(state.requestedArguments));
                fields.add(ref(state.requestedFrame));
                fields.add(ref(state.requestedResult));
                fields.add(state.requestedFunctionStarted);
                fields.add(state.requestedFunctionCompleted);
                fields.add(state.moduleHalted);
                fields.add(ref(state.moduleFrame));
                fields.add(ref(state.moduleEnvironment));
                fields.add(refs(state.callStack));
                fields.add(refs(state.globalValues));
                fields.add(refs(state.constants));
                fields.add(booleans(state.constantLoaded));
                fields.add(refs(state.builtinCache));
                List<Integer> calls = new ArrayList<>(state.activeCalls.keySet());
                Collections.sort(calls);
                fields.add(calls);
                List<Integer> counts = new ArrayList<>();
                for (int key : calls) {
                    counts.add(state.activeCalls.get(key));
                }
                fields.add(counts);
                fields.add(state.executedInstructions);
                fields.add((long) state.currentFunctionId);
                fields.add(state.currentOffset);
                fields.add(state.cancellationRequested);
                fields.add(ref(state.cancellationException));
                return new Node(CONTEXT, fields);
            }
            if (value instanceof VmFrame frame) {
                List<Object> fields = new ArrayList<>();
                fields.add((long) frame.function().id());
                fields.add((long) frame.ip());
                List<Value> locals = new ArrayList<>(frame.localCount());
                List<Boolean> initialized = new ArrayList<>(frame.localCount());
                for (int index = 0; index < frame.localCount(); index++) {
                    locals.add(frame.local(index));
                    initialized.add(frame.localInitialized(index));
                }
                fields.add(refs(locals));
                fields.add(Collections.unmodifiableList(initialized));
                List<VmCell> cells = new ArrayList<>(frame.cellCount());
                for (int index = 0; index < frame.cellCount(); index++) {
                    cells.add(frame.cellAt(index));
                }
                fields.add(refs(cells));
                fields.add(ref(frame.parentEnvironment()));
                fields.add(ref(frame.ownEnvironment()));
                fields.add(refs(frame.stack().values()));
                fields.add(refs(frame.exceptionRegions()));
                return new Node(FRAME, fields);
            }
            if (value instanceof VmCell cell) {
                return new Node(CELL, fields(ref(cell.isInitialized() ? cell.get() : null), cell.isInitialized()));
            }
            if (value instanceof VmCaptureEnvironment environment) {
                return new Node(ENVIRONMENT, fields((long) environment.functionId(), refs(environment.cells().values()),
                        ref(environment.parent()), intList(environment.cells().keySet())));
            }
            if (value instanceof VmClosure closure) {
                return new Node(CLOSURE, fields((long) closure.functionId(), ref(closure.environment())));
            }
            if (value instanceof VmBuiltin builtin) {
                return new Node(BUILTIN, fields(builtin.name()));
            }
            if (value instanceof VmExceptionRegion region) {
                VmExceptionOrigin origin = region.pendingOrigin();
                return new Node(EXCEPTION_REGION, fields((long) region.recordIndex(), (long) region.entryStackHeight(),
                        region.state().ordinal(), region.pending().ordinal(), ref(region.pendingException()),
                        origin == null ? -1L : (long) origin.functionId(), origin == null ? -1L : origin.offset(),
                        ref(region.pendingReturn()), (long) region.pendingTarget()));
            }
            if (value instanceof GuestExceptionValue exception) {
                return new Node(GUEST_EXCEPTION, fields(exception.type().name(), exception.message(),
                        ref(exception.context().orElse(null))));
            }
            if (value instanceof ListValue list) {
                return new Node(LIST, fields(refs(list.elements()), list.modificationCounter()));
            }
            if (value instanceof dev.powerup.runtime.DictValue dictionary) {
                List<Object> references = new ArrayList<>();
                for (DictionaryEntry entry : dictionary.entries()) {
                    references.add(entry.key());
                    references.add(entry.value());
                }
                return new Node(DICT, fields(refs(references), dictionary.modificationCounter()));
            }
            if (value instanceof RangeValue range) {
                return new Node(RANGE, fields(range.start(), range.stop(), range.step()));
            }
            if (value instanceof StringValue string) {
                return new Node(STRING, fields(string.value()));
            }
            if (value instanceof IntValue integer) {
                return new Node(INTEGER, fields(integer.value()));
            }
            if (value instanceof FloatValue floating) {
                return new Node(FLOAT, fields(Double.doubleToRawLongBits(floating.value())));
            }
            if (value instanceof BooleanValue bool) {
                return new Node(BOOLEAN, fields(bool.value()));
            }
            if (value instanceof NoneValue) {
                return new Node(NONE, fields());
            }
            if (value instanceof IteratorValue iterator) {
                IteratorState state = IteratorState.capture(iterator);
                return new Node(ITERATOR, fields(state.kind().ordinal(), ref(state.source()), state.position(),
                        state.expectedModificationCounter(), state.exhausted()));
            }
            throw new IllegalArgumentException("Unsupported checkpoint object: " + value.getClass().getSimpleName());
        }

        private List<Object> fields(Object... values) {
            return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(values)));
        }

        private int typeOf(Object value) {
            if (value instanceof VmExecutionContext.ContextState) {
                return CONTEXT;
            }
            if (value instanceof VmFrame) {
                return FRAME;
            }
            if (value instanceof VmCell) {
                return CELL;
            }
            if (value instanceof VmCaptureEnvironment) {
                return ENVIRONMENT;
            }
            if (value instanceof VmClosure) {
                return CLOSURE;
            }
            if (value instanceof VmBuiltin) {
                return BUILTIN;
            }
            if (value instanceof VmExceptionRegion) {
                return EXCEPTION_REGION;
            }
            if (value instanceof GuestExceptionValue) {
                return GUEST_EXCEPTION;
            }
            if (value instanceof ListValue) {
                return LIST;
            }
            if (value instanceof dev.powerup.runtime.DictValue) {
                return DICT;
            }
            if (value instanceof RangeValue) {
                return RANGE;
            }
            if (value instanceof StringValue) {
                return STRING;
            }
            if (value instanceof IntValue) {
                return INTEGER;
            }
            if (value instanceof FloatValue) {
                return FLOAT;
            }
            if (value instanceof BooleanValue) {
                return BOOLEAN;
            }
            if (value instanceof NoneValue) {
                return NONE;
            }
            if (value instanceof IteratorValue) {
                return ITERATOR;
            }
            throw new IllegalArgumentException("Unsupported checkpoint object: " + value.getClass().getSimpleName());
        }
    }
}
