package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Native implementation of the "random" standard library module.
 * Provides a deterministic, seedable PRNG using java.util.Random.
 * State is scoped to the module provider instance (per VM session
 * when modules are cached).
 */
public final class RandomModuleProvider implements NativeModuleProvider {
    private final Random random = new Random();
    private boolean seeded = false;

    @Override
    public String moduleName() {
        return "random";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new HashMap<>();

        exports.put("seed", ctx.nativeFunction("seed", (c, args) -> {
            if (args.size() != 1) throw c.typeError("seed expects 1 argument");
            if (!(args.get(0) instanceof IntValue iv)) {
                throw c.typeError("seed expects an integer");
            }
            random.setSeed(iv.value());
            seeded = true;
            return c.none();
        }, 1, 1));

        exports.put("random", ctx.nativeFunction("random", (c, args) -> {
            if (args.size() != 0) throw c.typeError("random expects 0 arguments");
            ensureSeeded(c);
            return c.floating(random.nextDouble());
        }, 0, 0));

        exports.put("randint", ctx.nativeFunction("randint", (c, args) -> {
            if (args.size() != 2) throw c.typeError("randint expects 2 arguments");
            long a = asLong(c, args.get(0));
            long b = asLong(c, args.get(1));
            if (a > b) throw c.valueError("randint: empty range");
            // Inclusive both ends
            return c.integer(a + (long) (random.nextDouble() * (b - a + 1)));
        }, 2, 2));

        exports.put("randrange", ctx.nativeFunction("randrange", (c, args) -> {
            if (args.size() < 1 || args.size() > 3) {
                throw c.typeError("randrange expects 1 to 3 arguments");
            }
            long start, stop, step;
            if (args.size() == 1) {
                start = 0;
                stop = asLong(c, args.get(0));
                step = 1;
            } else if (args.size() == 2) {
                start = asLong(c, args.get(0));
                stop = asLong(c, args.get(1));
                step = 1;
            } else {
                start = asLong(c, args.get(0));
                stop = asLong(c, args.get(1));
                step = asLong(c, args.get(2));
            }
            if (step == 0) throw c.valueError("randrange: zero step");
            if ((step > 0 && start >= stop) || (step < 0 && start <= stop)) {
                throw c.valueError("randrange: empty range");
            }
            long n = (stop - start + (step > 0 ? step - 1 : step + 1)) / step;
            long idx = (long) (random.nextDouble() * n);
            return c.integer(start + idx * step);
        }, 1, 3));

        exports.put("choice", ctx.nativeFunction("choice", (c, args) -> {
            if (args.size() != 1) throw c.typeError("choice expects 1 argument");
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("choice expects a list");
            }
            if (list.size() == 0) throw c.valueError("choice from empty sequence");
            int idx = (int) (random.nextDouble() * list.size());
            return list.get(idx);
        }, 1, 1));

        exports.put("choices", ctx.nativeFunction("choices", (c, args) -> {
            if (args.size() < 2 || args.size() > 3) {
                throw c.typeError("choices expects 2 or 3 arguments");
            }
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("choices expects a list as first argument");
            }
            if (list.size() == 0) throw c.valueError("choices from empty sequence");
            long k = args.size() == 3 ? asLong(c, args.get(2)) : 1;
            if (k < 0) throw c.valueError("choices: negative count");
            List<Value> result = new ArrayList<>();
            for (long i = 0; i < k; i++) {
                int idx = (int) (random.nextDouble() * list.size());
                result.add(list.get(idx));
            }
            return c.list(result);
        }, 2, 3));

        exports.put("shuffle", ctx.nativeFunction("shuffle", (c, args) -> {
            if (args.size() != 1) throw c.typeError("shuffle expects 1 argument");
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("shuffle expects a list");
            }
            // Fisher-Yates shuffle on the list's internal values
            // Note: ListValue may not support mutation; we create a new list
            int n = list.size();
            List<Value> items = new ArrayList<>();
            for (int i = 0; i < n; i++) items.add(list.get(i));
            for (int i = n - 1; i > 0; i--) {
                int j = (int) (random.nextDouble() * (i + 1));
                Value tmp = items.get(i);
                items.set(i, items.get(j));
                items.set(j, tmp);
            }
            return c.list(items);
        }, 1, 1));

        exports.put("sample", ctx.nativeFunction("sample", (c, args) -> {
            if (args.size() != 2) throw c.typeError("sample expects 2 arguments");
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("sample expects a list as first argument");
            }
            long k = asLong(c, args.get(1));
            if (k < 0) throw c.valueError("sample: negative count");
            if (k > list.size()) throw c.valueError("sample larger than population");
            List<Value> items = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) items.add(list.get(i));
            // Partial Fisher-Yates for sampling without replacement
            List<Value> result = new ArrayList<>();
            for (int i = 0; i < k; i++) {
                int j = i + (int) (random.nextDouble() * (items.size() - i));
                Value tmp = items.get(i);
                items.set(i, items.get(j));
                items.set(j, tmp);
                result.add(items.get(i));
            }
            return c.list(result);
        }, 2, 2));

        exports.put("uniform", ctx.nativeFunction("uniform", (c, args) -> {
            if (args.size() != 2) throw c.typeError("uniform expects 2 arguments");
            double a = asDouble(c, args.get(0));
            double b = asDouble(c, args.get(1));
            return c.floating(a + (b - a) * random.nextDouble());
        }, 2, 2));

        return Map.copyOf(exports);
    }

    private void ensureSeeded(VmNativeFunction.NativeCallContext ctx) {
        if (!seeded) {
            // Auto-seed with a deterministic default for reproducibility
            random.setSeed(42L);
            seeded = true;
        }
    }

    private static long asLong(VmNativeFunction.NativeCallContext ctx, Value v) {
        if (v instanceof IntValue i) return i.value();
        throw ctx.typeError("Expected integer value");
    }

    private static double asDouble(VmNativeFunction.NativeCallContext ctx, Value v) {
        if (v instanceof IntValue i) return (double) i.value();
        if (v instanceof dev.powerup.runtime.FloatValue f) return f.value();
        throw ctx.typeError("Expected numeric value");
    }
}
