package dev.powerup.runtime.vm;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StopIteration;
import dev.powerup.runtime.Value;
import java.util.Map;

/**
 * Native implementation of the "collections" standard library module.
 *
 * Counter: represented as a DictValue mapping elements to integer counts.
 * Lookup is normal dictionary access: counter[item].
 *
 * deque: represented as a ListValue. Operations are module-level functions
 * taking the deque as the first argument (the guest language does not
 * support methods on native list values).
 *
 * Limitations:
 * - deque maxlen is not supported (no per-instance metadata on ListValue).
 * - defaultdict is deferred: requires factory callable invocation semantics
 *   that are not supported by the current native call boundary.
 */
public final class CollectionsModuleProvider implements NativeModuleProvider {
    @Override
    public String moduleName() {
        return "collections";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new java.util.HashMap<>();

        // counter(iterable_or_dict) -> DictValue with counts
        exports.put("counter", ctx.nativeFunction("counter", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("counter expects 1 argument");
            }
            DictValue counter = newCounter(c);
            Value input = args.get(0);
            if (input instanceof DictValue dict) {
                // Initialize from dictionary values (counts)
                for (var entry : dict.entries()) {
                    Value k = entry.key();
                    Value v = entry.value();
                    if (!(v instanceof IntValue i)) {
                        throw c.typeError("counter dictionary values must be integers");
                    }
                    putCount(c, counter, k, i.value());
                }
            } else {
                IteratorValue it = iterate(c, input);
                while (it.hasNext()) {
                    Value key = it.next();
                    incrementCount(c, counter, key);
                }
            }
            return counter;
        }, 1, 1));

        // counter_update(counter, iterable) -> updates counts in place, returns None
        exports.put("counter_update", ctx.nativeFunction("counter_update", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("counter_update expects 2 arguments");
            }
            if (!(args.get(0) instanceof DictValue counter)) {
                throw c.typeError("counter_update first argument must be a counter (dict)");
            }
            IteratorValue it = iterate(c, args.get(1));
            while (it.hasNext()) {
                incrementCount(c, counter, it.next());
            }
            return c.none();
        }, 2, 2));

        // counter_get(counter, key) -> returns count or 0 for missing keys
        // (Python Counter-compatible lookup; normal dict access throws KeyError)
        exports.put("counter_get", ctx.nativeFunction("counter_get", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("counter_get expects 2 arguments");
            }
            if (!(args.get(0) instanceof DictValue counter)) {
                throw c.typeError("counter_get first argument must be a counter (dict)");
            }
            Value key = args.get(1);
            try {
                if (counter.containsKey(key)) {
                    return counter.get(key);
                }
                return c.integer(0);
            } catch (dev.powerup.runtime.TypeError e) {
                throw c.typeError("Invalid counter key: " + e.getMessage());
            }
        }, 2, 2));

        // deque() -> empty ListValue
        exports.put("deque", ctx.nativeFunction("deque", (c, args) -> {
            if (args.size() > 1) {
                throw c.typeError("deque expects at most 1 argument (maxlen not supported)");
            }
            if (args.size() == 1) {
                // Optional iterable for initial contents
                IteratorValue it = iterate(c, args.get(0));
                java.util.List<Value> elements = new java.util.ArrayList<>();
                while (it.hasNext()) {
                    elements.add(it.next());
                }
                return c.list(elements);
            }
            return c.list(java.util.List.of());
        }, 0, 1));

        // deque_append(d, x) -> appends x to the right
        exports.put("deque_append", ctx.nativeFunction("deque_append", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("deque_append expects 2 arguments");
            }
            ListValue d = requireList(c, args.get(0), "deque_append");
            try {
                d.add(args.get(1));
            } catch (dev.powerup.runtime.MemoryError e) {
                throw c.memoryError(e.getMessage());
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_append failed: " + e.getMessage());
            }
            return c.none();
        }, 2, 2));

        // deque_appendleft(d, x) -> appends x to the left
        exports.put("deque_appendleft", ctx.nativeFunction("deque_appendleft", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("deque_appendleft expects 2 arguments");
            }
            ListValue d = requireList(c, args.get(0), "deque_appendleft");
            try {
                d.add(0, args.get(1));
            } catch (dev.powerup.runtime.MemoryError e) {
                throw c.memoryError(e.getMessage());
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_appendleft failed: " + e.getMessage());
            }
            return c.none();
        }, 2, 2));

        // deque_pop(d) -> removes and returns rightmost element
        exports.put("deque_pop", ctx.nativeFunction("deque_pop", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("deque_pop expects 1 argument");
            }
            ListValue d = requireList(c, args.get(0), "deque_pop");
            if (d.size() == 0) {
                throw c.indexError("pop from an empty deque");
            }
            try {
                return d.remove(d.size() - 1L);
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_pop failed: " + e.getMessage());
            }
        }, 1, 1));

        // deque_popleft(d) -> removes and returns leftmost element
        exports.put("deque_popleft", ctx.nativeFunction("deque_popleft", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("deque_popleft expects 1 argument");
            }
            ListValue d = requireList(c, args.get(0), "deque_popleft");
            if (d.size() == 0) {
                throw c.indexError("pop from an empty deque");
            }
            try {
                return d.remove(0L);
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_popleft failed: " + e.getMessage());
            }
        }, 1, 1));

        // deque_clear(d) -> removes all elements
        exports.put("deque_clear", ctx.nativeFunction("deque_clear", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("deque_clear expects 1 argument");
            }
            ListValue d = requireList(c, args.get(0), "deque_clear");
            try {
                d.clear();
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_clear failed: " + e.getMessage());
            }
            return c.none();
        }, 1, 1));

        // deque_extend(d, iterable) -> appends items from iterable to the right
        exports.put("deque_extend", ctx.nativeFunction("deque_extend", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("deque_extend expects 2 arguments");
            }
            ListValue d = requireList(c, args.get(0), "deque_extend");
            IteratorValue it = iterate(c, args.get(1));
            try {
                while (it.hasNext()) {
                    d.add(it.next());
                    c.consumeWork(1);
                }
            } catch (dev.powerup.runtime.MemoryError e) {
                throw c.memoryError(e.getMessage());
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_extend failed: " + e.getMessage());
            }
            return c.none();
        }, 2, 2));

        // deque_extendleft(d, iterable) -> appends items from iterable to the left (reversed)
        exports.put("deque_extendleft", ctx.nativeFunction("deque_extendleft", (c, args) -> {
            if (args.size() != 2) {
                throw c.typeError("deque_extendleft expects 2 arguments");
            }
            ListValue d = requireList(c, args.get(0), "deque_extendleft");
            IteratorValue it = iterate(c, args.get(1));
            try {
                while (it.hasNext()) {
                    d.add(0, it.next());
                    c.consumeWork(1);
                }
            } catch (dev.powerup.runtime.MemoryError e) {
                throw c.memoryError(e.getMessage());
            } catch (RuntimeException e) {
                throw c.runtimeError("deque_extendleft failed: " + e.getMessage());
            }
            return c.none();
        }, 2, 2));

        return Map.copyOf(exports);
    }

    private static DictValue newCounter(VmNativeFunction.NativeCallContext ctx) {
        return (DictValue) ctx.dict(Map.of());
    }

    private static void incrementCount(VmNativeFunction.NativeCallContext ctx, DictValue counter, Value key) {
        long count = 0;
        try {
            if (counter.containsKey(key)) {
                Value existing = counter.get(key);
                if (existing instanceof IntValue i) {
                    count = i.value();
                } else {
                    throw ctx.typeError("Counter value must be an integer");
                }
            }
            counter.put(key, ctx.integer(count + 1));
        } catch (dev.powerup.runtime.TypeError e) {
            throw ctx.typeError("Invalid counter key: " + e.getMessage());
        } catch (dev.powerup.runtime.MemoryError e) {
            throw ctx.memoryError(e.getMessage());
        }
    }

    private static void putCount(VmNativeFunction.NativeCallContext ctx, DictValue counter, Value key, long count) {
        try {
            counter.put(key, ctx.integer(count));
        } catch (dev.powerup.runtime.TypeError e) {
            throw ctx.typeError("Invalid counter key: " + e.getMessage());
        } catch (dev.powerup.runtime.MemoryError e) {
            throw ctx.memoryError(e.getMessage());
        }
    }

    private static ListValue requireList(VmNativeFunction.NativeCallContext ctx, Value value, String op) {
        if (value instanceof ListValue list) {
            return list;
        }
        throw ctx.typeError(op + " expects a deque (list) as first argument");
    }

    private static IteratorValue iterate(VmNativeFunction.NativeCallContext ctx, Value value) {
        try {
            return ctx.iterate(value);
        } catch (dev.powerup.runtime.TypeError e) {
            throw ctx.typeError("Value is not iterable: " + e.getMessage());
        }
    }
}
