package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.StopIteration;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Native implementation of the "itertools" standard library module.
 * Provides lazy iterator helpers. All iterators are managed guest values
 * created through NativeCallContext.iterator().
 *
 * GC safety: every iterator source that holds guest Value references
 * overrides collectReferences() so the GC can trace them.
 *
 * Deferred (architectural blocker): takewhile/dropwhile require invoking
 * guest predicate callables synchronously from within iterator next().
 * The current native call boundary does not expose a synchronous
 * guest-call mechanism (invokeCallable is opcode-driven, not reentrant).
 * These will be added when a nested execution loop is available.
 *
 * zip_longest: keyword arguments are not supported by the native call
 * convention, so fillvalue defaults to None. Custom fill values are
 * not supported.
 */
public final class ItertoolsModuleProvider implements NativeModuleProvider {
    @Override
    public String moduleName() {
        return "itertools";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new java.util.HashMap<>();

        // count(start=0, step=1) -> unbounded integer iterator
        exports.put("count", ctx.nativeFunction("count", (c, args) -> {
            long start = 0;
            long step = 1;
            if (args.size() >= 1) {
                start = requireInt(c, args.get(0), "count start");
            }
            if (args.size() >= 2) {
                step = requireInt(c, args.get(1), "count step");
            }
            if (args.size() > 2) {
                throw c.typeError("count expects at most 2 arguments");
            }
            final long fStart = start;
            final long fStep = step;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private long current = fStart;

                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Value next() {
                    Value result = c.integer(current);
                    current += fStep;
                    return result;
                }
            });
        }, 0, 2));

        // cycle(iterable) -> iterator that caches in a guest ListValue and cycles forever
        exports.put("cycle", ctx.nativeFunction("cycle", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("cycle expects 1 argument");
            }
            IteratorValue source = iterate(c, args.get(0));
            // Guest-managed cache: memory-accounted and GC-traced.
            ListValue cache = (ListValue) c.list(List.of());
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private IteratorValue current = source;
                private int index = 0;
                private boolean caching = true;

                @Override
                public boolean hasNext() {
                    if (!caching) {
                        return cache.size() > 0;
                    }
                    return current.hasNext() || cache.size() > 0;
                }

                @Override
                public Value next() {
                    if (caching) {
                        if (current.hasNext()) {
                            Value v = current.next();
                            try {
                                cache.add(v);
                            } catch (dev.powerup.runtime.MemoryError e) {
                                throw c.memoryError("cycle cache exceeded memory budget: " + e.getMessage());
                            }
                            c.consumeWork(1);
                            return v;
                        }
                        caching = false;
                        if (cache.size() == 0) {
                            throw new StopIteration();
                        }
                    }
                    Value v = cache.get(index);
                    index = (index + 1) % cache.size();
                    return v;
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    sink.accept(cache);
                    sink.accept(current);
                }
            });
        }, 1, 1));

        // repeat(value, times=None) -> iterator repeating value
        exports.put("repeat", ctx.nativeFunction("repeat", (c, args) -> {
            if (args.size() < 1 || args.size() > 2) {
                throw c.typeError("repeat expects 1 or 2 arguments");
            }
            Value value = args.get(0);
            Long times = null;
            if (args.size() == 2 && !(args.get(1) instanceof dev.powerup.runtime.NoneValue)) {
                times = requireInt(c, args.get(1), "repeat times");
                if (times < 0) {
                    throw c.valueError("repeat times must be non-negative");
                }
            }
            final Long bound = times;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private long remaining = bound != null ? bound : -1;

                @Override
                public boolean hasNext() {
                    return bound == null || remaining > 0;
                }

                @Override
                public Value next() {
                    if (bound != null && remaining <= 0) {
                        throw new StopIteration();
                    }
                    if (bound != null) {
                        remaining--;
                    }
                    return value;
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    sink.accept(value);
                }
            });
        }, 1, 2));

        // chain(*iterables) -> iterator chaining multiple iterables
        exports.put("chain", ctx.nativeFunction("chain", (c, args) -> {
            List<IteratorValue> iterators = new ArrayList<>();
            for (Value arg : args) {
                iterators.add(iterate(c, arg));
            }
            final List<IteratorValue> fIterators = List.copyOf(iterators);
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private int index = 0;

                @Override
                public boolean hasNext() {
                    while (index < fIterators.size() && !fIterators.get(index).hasNext()) {
                        index++;
                    }
                    return index < fIterators.size();
                }

                @Override
                public Value next() {
                    while (index < fIterators.size()) {
                        IteratorValue it = fIterators.get(index);
                        if (it.hasNext()) {
                            return it.next();
                        }
                        index++;
                        c.consumeWork(1);
                    }
                    throw new StopIteration();
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    for (IteratorValue it : fIterators) {
                        sink.accept(it);
                    }
                }
            });
        }, 0, Integer.MAX_VALUE));

        // islice(iterable, stop) | islice(iterable, start, stop) | islice(iterable, start, stop, step)
        exports.put("islice", ctx.nativeFunction("islice", (c, args) -> {
            if (args.size() < 2 || args.size() > 4) {
                throw c.typeError("islice expects 2 to 4 arguments");
            }
            IteratorValue source = iterate(c, args.get(0));
            long start = 0;
            long stop;
            long step = 1;
            if (args.size() == 2) {
                stop = requireInt(c, args.get(1), "islice stop");
            } else if (args.size() == 3) {
                start = requireInt(c, args.get(1), "islice start");
                stop = requireInt(c, args.get(2), "islice stop");
            } else {
                start = requireInt(c, args.get(1), "islice start");
                stop = requireInt(c, args.get(2), "islice stop");
                step = requireInt(c, args.get(3), "islice step");
                if (step <= 0) {
                    throw c.valueError("islice step must be positive");
                }
            }
            if (start < 0 || stop < 0) {
                throw c.valueError("islice indices must be non-negative");
            }
            if (stop < start) {
                stop = start;
            }
            final long fStart = start;
            final long fStop = stop;
            final long fStep = step;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private long position = 0;
                private long nextYield = fStart;

                @Override
                public boolean hasNext() {
                    return position < fStop;
                }

                @Override
                public Value next() {
                    if (position >= fStop) {
                        throw new StopIteration();
                    }
                    while (position < nextYield) {
                        if (!source.hasNext()) {
                            throw new StopIteration();
                        }
                        source.next();
                        position++;
                        c.consumeWork(1);
                    }
                    if (!source.hasNext()) {
                        throw new StopIteration();
                    }
                    Value result = source.next();
                    position++;
                    nextYield = position + fStep - 1;
                    if (nextYield < position) {
                        nextYield = position;
                    }
                    return result;
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    sink.accept(source);
                }
            });
        }, 2, 4));

        // enumerate(iterable, start=0) -> iterator of [index, value] lists
        exports.put("enumerate", ctx.nativeFunction("enumerate", (c, args) -> {
            if (args.size() < 1 || args.size() > 2) {
                throw c.typeError("enumerate expects 1 or 2 arguments");
            }
            IteratorValue source = iterate(c, args.get(0));
            long start = 0;
            if (args.size() == 2) {
                start = requireInt(c, args.get(1), "enumerate start");
            }
            final long fStart = start;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private long index = fStart;

                @Override
                public boolean hasNext() {
                    return source.hasNext();
                }

                @Override
                public Value next() {
                    if (!source.hasNext()) {
                        throw new StopIteration();
                    }
                    Value item = source.next();
                    List<Value> pair = new ArrayList<>(2);
                    pair.add(c.integer(index));
                    pair.add(item);
                    index++;
                    return c.list(pair);
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    sink.accept(source);
                }
            });
        }, 1, 2));

        // zip_longest(*iterables, [fillvalue]) -> iterator of lists
        // Positional fillvalue convention: if the last argument is not
        // iterable and there are >= 2 arguments, it is treated as the
        // fillvalue. Otherwise fillvalue defaults to None.
        // Keyword arguments are not supported by the native call convention.
        exports.put("zip_longest", ctx.nativeFunction("zip_longest", (c, args) -> {
            if (args.size() < 1) {
                throw c.typeError("zip_longest expects at least 1 iterable");
            }
            Value fillvalue = c.none();
            List<Value> iterableArgs = new ArrayList<>(args);
            // Check if the last argument is NOT iterable — treat it as fillvalue
            if (args.size() >= 2) {
                Value last = args.get(args.size() - 1);
                if (!isIterable(last)) {
                    fillvalue = last;
                    iterableArgs = new ArrayList<>(args.subList(0, args.size() - 1));
                }
            }
            List<IteratorValue> iterators = new ArrayList<>();
            for (Value arg : iterableArgs) {
                iterators.add(iterate(c, arg));
            }
            if (iterators.isEmpty()) {
                throw c.typeError("zip_longest expects at least 1 iterable");
            }
            final List<IteratorValue> fIterators = List.copyOf(iterators);
            final Value fill = fillvalue;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                @Override
                public boolean hasNext() {
                    for (IteratorValue it : fIterators) {
                        if (it.hasNext()) {
                            return true;
                        }
                    }
                    return false;
                }

                @Override
                public Value next() {
                    boolean any = false;
                    List<Value> row = new ArrayList<>(fIterators.size());
                    for (IteratorValue it : fIterators) {
                        if (it.hasNext()) {
                            row.add(it.next());
                            any = true;
                        } else {
                            row.add(fill);
                        }
                    }
                    if (!any) {
                        throw new StopIteration();
                    }
                    c.consumeWork(1);
                    return c.list(row);
                }

                @Override
                public void collectReferences(ManagedHeap.ReferenceSink sink) {
                    for (IteratorValue it : fIterators) {
                        sink.accept(it);
                    }
                    sink.accept(fill);
                }
            });
        }, 1, Integer.MAX_VALUE));

        return Map.copyOf(exports);
    }

    private static long requireInt(VmNativeFunction.NativeCallContext ctx, Value value, String name) {
        if (value instanceof IntValue i) {
            return i.value();
        }
        throw ctx.typeError(name + " must be an integer");
    }

    private static IteratorValue iterate(VmNativeFunction.NativeCallContext ctx, Value value) {
        try {
            return ctx.iterate(value);
        } catch (dev.powerup.runtime.TypeError e) {
            throw ctx.typeError("Value is not iterable: " + e.getMessage());
        }
    }

    private static boolean isIterable(Value value) {
        return value instanceof dev.powerup.runtime.IterableValue;
    }
}
