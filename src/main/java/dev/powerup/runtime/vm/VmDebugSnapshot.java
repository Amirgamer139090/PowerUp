package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.IdentityAllocator;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class VmDebugSnapshot {
    private static final int MAX_NODES = 1024;
    private static final int MAX_DEPTH = 32;
    private static final long MAX_BYTES = 1_048_576;

    private final ValueRuntime runtime;
    private final IdentityHashMap<Value, Value> copies = new IdentityHashMap<>();
    private int nodes;

    private VmDebugSnapshot() {
        ResourceAccounting accounting = new ResourceAccounting(MAX_BYTES, MAX_NODES);
        runtime = new ValueRuntime(accounting, new IdentityAllocator(1), new ManagedHeap(accounting));
    }

    static Map<String, Value> snapshotMap(Map<String, Value> values, int maximumVariables) {
        VmDebugSnapshot snapshot = new VmDebugSnapshot();
        Map<String, Value> result = new LinkedHashMap<>();
        for (Map.Entry<String, Value> entry : values.entrySet()) {
            if (result.size() >= maximumVariables) {
                break;
            }
            result.put(entry.getKey(), snapshot.copy(entry.getValue(), 0));
        }
        return Collections.unmodifiableMap(result);
    }

    static List<Value> snapshotList(List<Value> values) {
        VmDebugSnapshot snapshot = new VmDebugSnapshot();
        List<Value> result = new ArrayList<>(values.size());
        for (Value value : values) {
            result.add(snapshot.copy(value, 0));
        }
        return List.copyOf(result);
    }

    private Value copy(Value value, int depth) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        if (value instanceof dev.powerup.runtime.NoneValue
                || value instanceof dev.powerup.runtime.BooleanValue
                || value instanceof dev.powerup.runtime.IntValue
                || value instanceof dev.powerup.runtime.FloatValue
                || value instanceof dev.powerup.runtime.StringValue
                || value instanceof RangeValue
                || value instanceof VmDebugSnapshotValue) {
            return value;
        }
        if (value instanceof ListValue list) {
            return copyList(list, depth);
        }
        if (value instanceof DictValue dictionary) {
            return copyDictionary(dictionary, depth);
        }
        return opaque(value);
    }

    private Value copyList(ListValue list, int depth) {
        Value existing = copies.get(list);
        if (existing != null) {
            return existing;
        }
        if (depth >= MAX_DEPTH || nodes >= MAX_NODES || list.size() > MAX_NODES) {
            return opaque(list);
        }
        nodes++;
        ListValue copy = runtime.list();
        copies.put(list, copy);
        List<Value> elements = new ArrayList<>(list.size());
        for (Value element : list.elements()) {
            elements.add(copy(element, depth + 1));
        }
        runtime.restoreListContents(copy, elements, list.modificationCounter());
        return copy;
    }

    private Value copyDictionary(DictValue dictionary, int depth) {
        Value existing = copies.get(dictionary);
        if (existing != null) {
            return existing;
        }
        if (depth >= MAX_DEPTH || nodes >= MAX_NODES || dictionary.size() > MAX_NODES) {
            return opaque(dictionary);
        }
        nodes++;
        DictValue copy = runtime.dictionary();
        copies.put(dictionary, copy);
        List<DictionaryEntry> entries = new ArrayList<>(dictionary.size());
        for (DictionaryEntry entry : dictionary.entries()) {
            entries.add(new DictionaryEntry(copy(entry.key(), depth + 1), copy(entry.value(), depth + 1)));
        }
        runtime.restoreDictionaryContents(copy, entries, dictionary.modificationCounter());
        return copy;
    }

    private Value opaque(Value value) {
        String summary;
        if (value instanceof ListValue list) {
            summary = "list(size=" + list.size() + ", truncated)";
        } else if (value instanceof DictValue dictionary) {
            summary = "dict(size=" + dictionary.size() + ", truncated)";
        } else if (value instanceof VmObjectValue object) {
            summary = "object(fields=" + object.fieldCount() + ")";
        } else if (value instanceof VmClassValue classValue) {
            summary = "class(id=" + classValue.classId() + ")";
        } else if (value instanceof VmClosure closure) {
            summary = "function(" + closure.functionName() + ")";
        } else if (value instanceof VmBoundMethodValue) {
            summary = "bound-method";
        } else if (value instanceof VmSuperProxyValue) {
            summary = "super";
        } else if (value instanceof VmGenerator generator) {
            summary = "generator(" + generator.state() + ")";
        } else if (value instanceof dev.powerup.runtime.IteratorValue) {
            summary = "iterator";
        } else if (value instanceof VmNativeFunction) {
            summary = "native-function";
        } else if (value instanceof VmDeviceFunctionValue) {
            summary = "device-function";
        } else if (value instanceof VmModuleValue) {
            summary = "module";
        } else if (value instanceof dev.powerup.runtime.GuestExceptionValue exception) {
            summary = exception.type().languageName();
        } else if (value instanceof VmTask task) {
            summary = "task(" + task.state() + ")";
        } else {
            summary = value.kind().name();
        }
        return new VmDebugSnapshotValue(value, summary);
    }
}
