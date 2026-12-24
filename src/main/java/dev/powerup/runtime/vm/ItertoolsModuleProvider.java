package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.IteratorValue;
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
 * Deferred: takewhile/dropwhile require invoking guest predicate callables
 * from within iterator next(), which is not supported by the current
 * native call boundary. These will be added in a future mission.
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

        // cycle(iterable) -> iterator that caches and cycles forever
        exports.put("cycle", ctx.nativeFunction("cycle", (c, args) -> {
            if (args.size() != 1) {
                throw c.typeError("cycle expects 1 argument");
            }
            IteratorValue source = iterate(c, args.get(0));
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private final List<Value> cache = new ArrayList<>();
                private IteratorValue current = source;
                private int index = 0;
                private boolean caching = true;

                @Override
                public boolean hasNext() {
                    if (!caching) {
                        return !cache.isEmpty();
                    }
                    return current.hasNext() || !cache.isEmpty();
                }

                @Override
                public Value next() {
                    if (caching) {
                        if (current.hasNext()) {
                            Value v = current.next();
                            cache.add(v);
                            c.consumeWork(1);
                            return v;
                        }
                        caching = false;
                        if (cache.isEmpty()) {
                            throw new StopIteration();
                        }
                    }
                    Value v = cache.get(index);
                    index = (index + 1) % cache.size();
                    return v;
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
            });
        }, 1, 2));

        // chain(*iterables) -> iterator chaining multiple iterables
        exports.put("chain", ctx.nativeFunction("chain", (c, args) -> {
            List<IteratorValue> iterators = new ArrayList<>();
            for (Value arg : args) {
                iterators.add(iterate(c, arg));
            }
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                private int index = 0;

                @Override
                public boolean hasNext() {
                    while (index < iterators.size() && !iterators.get(index).hasNext()) {
                        index++;
                    }
                    return index < iterators.size();
                }

                @Override
                public Value next() {
                    while (index < iterators.size()) {
                        IteratorValue it = iterators.get(index);
                        if (it.hasNext()) {
                            return it.next();
                        }
                        index++;
                        c.consumeWork(1);
                    }
                    throw new StopIteration();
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
                    // Skip until nextYield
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
            });
        }, 1, 2));

        // zip_longest(*iterables, fillvalue=None) -> iterator of lists
        exports.put("zip_longest", ctx.nativeFunction("zip_longest", (c, args) -> {
            if (args.size() < 1) {
                throw c.typeError("zip_longest expects at least 1 iterable");
            }
            Value fillvalue = c.none();
            List<Value> iterableArgs = args;
            // Check for fillvalue as last arg if it's a keyword-like pattern.
            // Since we don't support kwargs, we treat all args as iterables.
            // For fillvalue, users can pass it as a separate mechanism.
            // Simplified: all args are iterables, fillvalue defaults to None.
            List<IteratorValue> iterators = new ArrayList<>();
            for (Value arg : iterableArgs) {
                iterators.add(iterate(c, arg));
            }
            final Value fill = fillvalue;
            return c.iterator(new VmNativeFunction.NativeIteratorSource() {
                @Override
                public boolean hasNext() {
                    for (IteratorValue it : iterators) {
                        if (it.hasNext()) {
                            return true;
                        }
                    }
                    return false;
                }

                @Override
                public Value next() {
                    boolean any = false;
                    List<Value> row = new ArrayList<>(iterators.size());
                    for (IteratorValue it : iterators) {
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
}
