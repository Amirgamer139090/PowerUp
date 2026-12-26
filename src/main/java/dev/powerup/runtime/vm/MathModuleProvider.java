package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.Value;
import java.util.HashMap;
import java.util.Map;

/**
 * Native implementation of the "math" standard library module.
 * Provides mathematical constants and functions using java.lang.Math.
 */
public final class MathModuleProvider implements NativeModuleProvider {
    @Override
    public String moduleName() {
        return "math";
    }

    @Override
    public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
        Map<String, Value> exports = new HashMap<>();

        // Constants
        exports.put("pi", ctx.floating(Math.PI));
        exports.put("e", ctx.floating(Math.E));
        exports.put("tau", ctx.floating(2.0 * Math.PI));

        // Helper functional interfaces for concise lambdas
        java.util.function.Function<Value, Double> num = v -> {
            if (v instanceof IntValue i) return (double) i.value();
            if (v instanceof dev.powerup.runtime.FloatValue f) return f.value();
            throw ctx.typeError("Expected numeric value");
        };
        java.util.function.Function<Value, Long> integer = v -> {
            if (v instanceof IntValue i) return i.value();
            throw ctx.typeError("Expected integer value");
        };

        // Basic functions
        exports.put("sqrt", ctx.nativeFunction("sqrt", (c, args) -> {
            if (args.size() != 1) throw c.typeError("sqrt expects 1 argument");
            double x = num.apply(args.get(0));
            if (x < 0) throw c.valueError("sqrt domain error");
            return c.floating(Math.sqrt(x));
        }, 1, 1));

        exports.put("floor", ctx.nativeFunction("floor", (c, args) -> {
            if (args.size() != 1) throw c.typeError("floor expects 1 argument");
            return c.integer((long) Math.floor(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("ceil", ctx.nativeFunction("ceil", (c, args) -> {
            if (args.size() != 1) throw c.typeError("ceil expects 1 argument");
            return c.integer((long) Math.ceil(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("trunc", ctx.nativeFunction("trunc", (c, args) -> {
            if (args.size() != 1) throw c.typeError("trunc expects 1 argument");
            double d = num.apply(args.get(0));
            return c.integer(d < 0 ? (long) Math.ceil(d) : (long) Math.floor(d));
        }, 1, 1));

        exports.put("fabs", ctx.nativeFunction("fabs", (c, args) -> {
            if (args.size() != 1) throw c.typeError("fabs expects 1 argument");
            return c.floating(Math.abs(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("abs", ctx.nativeFunction("abs", (c, args) -> {
            if (args.size() != 1) throw c.typeError("abs expects 1 argument");
            Value v = args.get(0);
            if (v instanceof IntValue i) {
                long val = i.value();
                if (val == Long.MIN_VALUE) {
                    throw c.overflowError("abs of Long.MIN_VALUE overflows int64");
                }
                return c.integer(Math.abs(val));
            }
            if (v instanceof dev.powerup.runtime.FloatValue f) {
                return c.floating(Math.abs(f.value()));
            }
            throw c.typeError("abs expects a numeric value");
        }, 1, 1));

        exports.put("pow", ctx.nativeFunction("pow", (c, args) -> {
            if (args.size() != 2) throw c.typeError("pow expects 2 arguments");
            return c.floating(Math.pow(num.apply(args.get(0)), num.apply(args.get(1))));
        }, 2, 2));

        exports.put("exp", ctx.nativeFunction("exp", (c, args) -> {
            if (args.size() != 1) throw c.typeError("exp expects 1 argument");
            return c.floating(Math.exp(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("log", ctx.nativeFunction("log", (c, args) -> {
            if (args.size() != 1) throw c.typeError("log expects 1 argument");
            double x = num.apply(args.get(0));
            if (x <= 0) throw c.valueError("log domain error");
            return c.floating(Math.log(x));
        }, 1, 1));

        exports.put("log10", ctx.nativeFunction("log10", (c, args) -> {
            if (args.size() != 1) throw c.typeError("log10 expects 1 argument");
            double x = num.apply(args.get(0));
            if (x <= 0) throw c.valueError("log10 domain error");
            return c.floating(Math.log10(x));
        }, 1, 1));

        // Trigonometric functions
        exports.put("sin", ctx.nativeFunction("sin", (c, args) -> {
            if (args.size() != 1) throw c.typeError("sin expects 1 argument");
            return c.floating(Math.sin(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("cos", ctx.nativeFunction("cos", (c, args) -> {
            if (args.size() != 1) throw c.typeError("cos expects 1 argument");
            return c.floating(Math.cos(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("tan", ctx.nativeFunction("tan", (c, args) -> {
            if (args.size() != 1) throw c.typeError("tan expects 1 argument");
            return c.floating(Math.tan(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("asin", ctx.nativeFunction("asin", (c, args) -> {
            if (args.size() != 1) throw c.typeError("asin expects 1 argument");
            double x = num.apply(args.get(0));
            if (x < -1 || x > 1) throw c.valueError("asin domain error");
            return c.floating(Math.asin(x));
        }, 1, 1));

        exports.put("acos", ctx.nativeFunction("acos", (c, args) -> {
            if (args.size() != 1) throw c.typeError("acos expects 1 argument");
            double x = num.apply(args.get(0));
            if (x < -1 || x > 1) throw c.valueError("acos domain error");
            return c.floating(Math.acos(x));
        }, 1, 1));

        exports.put("atan", ctx.nativeFunction("atan", (c, args) -> {
            if (args.size() != 1) throw c.typeError("atan expects 1 argument");
            return c.floating(Math.atan(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("atan2", ctx.nativeFunction("atan2", (c, args) -> {
            if (args.size() != 2) throw c.typeError("atan2 expects 2 arguments");
            return c.floating(Math.atan2(num.apply(args.get(0)), num.apply(args.get(1))));
        }, 2, 2));

        // Angle conversion
        exports.put("degrees", ctx.nativeFunction("degrees", (c, args) -> {
            if (args.size() != 1) throw c.typeError("degrees expects 1 argument");
            return c.floating(Math.toDegrees(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("radians", ctx.nativeFunction("radians", (c, args) -> {
            if (args.size() != 1) throw c.typeError("radians expects 1 argument");
            return c.floating(Math.toRadians(num.apply(args.get(0))));
        }, 1, 1));

        // Classification
        exports.put("isfinite", ctx.nativeFunction("isfinite", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isfinite expects 1 argument");
            return c.bool(Double.isFinite(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("isnan", ctx.nativeFunction("isnan", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isnan expects 1 argument");
            return c.bool(Double.isNaN(num.apply(args.get(0))));
        }, 1, 1));

        exports.put("isinf", ctx.nativeFunction("isinf", (c, args) -> {
            if (args.size() != 1) throw c.typeError("isinf expects 1 argument");
            return c.bool(Double.isInfinite(num.apply(args.get(0))));
        }, 1, 1));

        // Integer functions
        exports.put("gcd", ctx.nativeFunction("gcd", (c, args) -> {
            if (args.size() != 2) throw c.typeError("gcd expects 2 arguments");
            long a = Math.abs(integer.apply(args.get(0)));
            long b = Math.abs(integer.apply(args.get(1)));
            while (b != 0) {
                long t = b;
                b = a % b;
                a = t;
            }
            return c.integer(a);
        }, 2, 2));

        exports.put("lcm", ctx.nativeFunction("lcm", (c, args) -> {
            if (args.size() != 2) throw c.typeError("lcm expects 2 arguments");
            long a = integer.apply(args.get(0));
            long b = integer.apply(args.get(1));
            if (a == 0 || b == 0) return c.integer(0);
            long g = gcd(Math.abs(a), Math.abs(b));
            return c.integer(Math.abs(a / g * b));
        }, 2, 2));

        exports.put("factorial", ctx.nativeFunction("factorial", (c, args) -> {
            if (args.size() != 1) throw c.typeError("factorial expects 1 argument");
            long n = integer.apply(args.get(0));
            if (n < 0) throw c.valueError("factorial requires a non-negative integer");
            if (n > 20) throw c.valueError("factorial result would overflow int64");
            long result = 1;
            for (long i = 2; i <= n; i++) result *= i;
            return c.integer(result);
        }, 1, 1));

        return Map.copyOf(exports);
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long t = b;
            b = a % b;
            a = t;
        }
        return a;
    }
}
