package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import java.math.BigInteger;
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
 *
 * Range arithmetic uses BigInteger to avoid int64 overflow, then
 * Random.nextLong(bound) for unbiased bounded selection.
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
            // Inclusive both ends. Use BigInteger for overflow-safe range.
            BigInteger range = BigInteger.valueOf(b).subtract(BigInteger.valueOf(a)).add(BigInteger.ONE);
            if (range.signum() <= 0) throw c.valueError("randint: empty range");
            if (range.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                throw c.overflowError("randint: range too large for int64");
            }
            long offset = random.nextLong(range.longValue());
            return c.integer(a + offset);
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
            // Compute number of elements using BigInteger for overflow safety.
            BigInteger s = BigInteger.valueOf(start);
            BigInteger e = BigInteger.valueOf(stop);
            BigInteger st = BigInteger.valueOf(step);
            BigInteger distance = e.subtract(s);
            if (step > 0 && distance.signum() <= 0) throw c.valueError("randrange: empty range");
            if (step < 0 && distance.signum() >= 0) throw c.valueError("randrange: empty range");
            BigInteger absStep = st.abs();
            BigInteger n = distance.abs().add(absStep).subtract(BigInteger.ONE).divide(absStep);
            if (n.signum() <= 0) throw c.valueError("randrange: empty range");
            if (n.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                throw c.overflowError("randrange: range too large for int64");
            }
            long idx = random.nextLong(n.longValue());
            // Compute start + idx * step using BigInteger to avoid overflow.
            BigInteger result = s.add(BigInteger.valueOf(idx).multiply(st));
            if (result.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                    || result.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
                throw c.overflowError("randrange: result out of int64 range");
            }
            return c.integer(result.longValue());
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
            if (k > 1_000_000) throw c.valueError("choices: count too large");
            List<Value> result = new ArrayList<>();
            for (long i = 0; i < k; i++) {
                int idx = (int) (random.nextDouble() * list.size());
                result.add(list.get(idx));
                c.consumeWork(1);
            }
            return c.list(result);
        }, 2, 3));

        // shuffle(list) -> mutates the list in place, returns None
        exports.put("shuffle", ctx.nativeFunction("shuffle", (c, args) -> {
            if (args.size() != 1) throw c.typeError("shuffle expects 1 argument");
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("shuffle expects a list");
            }
            // In-place Fisher-Yates using ListValue.set()
            int n = list.size();
            for (int i = n - 1; i > 0; i--) {
                int j = (int) (random.nextDouble() * (i + 1));
                Value vi = list.get(i);
                Value vj = list.get(j);
                list.set(i, vj);
                list.set(j, vi);
                c.consumeWork(1);
            }
            return c.none();
        }, 1, 1));

        exports.put("sample", ctx.nativeFunction("sample", (c, args) -> {
            if (args.size() != 2) throw c.typeError("sample expects 2 arguments");
            if (!(args.get(0) instanceof ListValue list)) {
                throw c.typeError("sample expects a list as first argument");
            }
            long k = asLong(c, args.get(1));
            if (k < 0) throw c.valueError("sample: negative count");
            if (k > list.size()) throw c.valueError("sample larger than population");
            if (k > 1_000_000) throw c.valueError("sample: count too large");
            List<Value> items = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) items.add(list.get(i));
            // Partial Fisher-Yates for sampling without replacement
            List<Value> result = new ArrayList<>();
            for (long i = 0; i < k; i++) {
                int j = (int) i + (int) (random.nextDouble() * (items.size() - i));
                Value tmp = items.get((int) i);
                items.set((int) i, items.get(j));
                items.set(j, tmp);
                result.add(items.get((int) i));
                c.consumeWork(1);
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
