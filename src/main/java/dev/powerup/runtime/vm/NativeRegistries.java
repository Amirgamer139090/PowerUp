package dev.powerup.runtime.vm;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.Value;
import java.util.HashMap;
import java.util.Map;

/**
 * Factory for native module registries.
 * The default registry includes only the test-only "native_test" module.
 * Production standard-library modules should be registered here in
 * future missions.
 */
public final class NativeRegistries {
    private NativeRegistries() {
    }

    /**
     * Production default registry. Contains the standard library modules.
     */
    public static NativeModuleRegistry createDefault() {
        Map<String, NativeModuleProvider> providers = new HashMap<>();
        providers.put("math", new MathModuleProvider());
        providers.put("string", new StringModuleProvider());
        providers.put("json", new JsonModuleProvider());
        providers.put("random", new RandomModuleProvider());
        providers.put("statistics", new StatisticsModuleProvider());
        providers.put("itertools", new ItertoolsModuleProvider());
        providers.put("collections", new CollectionsModuleProvider());
        return NativeModuleRegistry.of(providers);
    }

    /**
     * Test-only registry including the "native_test" fixture module.
     * Tests must explicitly inject this registry into the VM session.
     */
    public static NativeModuleRegistry createTestRegistry() {
        Map<String, NativeModuleProvider> providers = new HashMap<>();
        providers.put("native_test", new NativeTestProvider());
        return NativeModuleRegistry.of(providers);
    }

    /**
     * Test-only native module for exercising the native bridge.
     * Exercises the real compiler → resolver → PBC → VM → module loader →
     * native invocation path.
     */
    private static final class NativeTestProvider implements NativeModuleProvider {
        @Override
        public String moduleName() {
            return "native_test";
        }

        @Override
        public Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx) {
            Map<String, Value> exports = new HashMap<>();
            exports.put("add", ctx.nativeFunction("add", (c, args) -> {
                if (args.size() != 2) {
                    throw c.typeError("add expects 2 arguments");
                }
                if (!(args.get(0) instanceof IntValue a) || !(args.get(1) instanceof IntValue b)) {
                    throw c.typeError("add expects integer arguments");
                }
                return c.integer(a.value() + b.value());
            }, 2, 2));
            exports.put("upper", ctx.nativeFunction("upper", (c, args) -> {
                if (args.size() != 1) {
                    throw c.typeError("upper expects 1 argument");
                }
                if (!(args.get(0) instanceof dev.powerup.runtime.StringValue s)) {
                    throw c.typeError("upper expects a string");
                }
                return c.string(s.value().toUpperCase());
            }, 1, 1));
            exports.put("make_list", ctx.nativeFunction("make_list", (c, args) -> c.list(args), 0, 10));
            exports.put("make_dict", ctx.nativeFunction("make_dict", (c, args) -> {
                if (args.size() != 2) {
                    throw c.typeError("make_dict expects 2 arguments (key, value)");
                }
                Map<Value, Value> map = new HashMap<>();
                map.put(args.get(0), args.get(1));
                return c.dict(map);
            }, 2, 2));
            exports.put("fail_type", ctx.nativeFunction("fail_type", (c, args) -> {
                throw c.typeError("intentional type error");
            }, 0, 0));
            exports.put("fail_host", ctx.nativeFunction("fail_host", (c, args) -> {
                throw new IllegalStateException("intentional host error");
            }, 0, 0));
            exports.put("busy", ctx.nativeFunction("busy", (c, args) -> {
                long total = 0;
                for (long i = 0; i < 1000; i++) {
                    total += i;
                    if (i % 100 == 0) {
                        c.consumeWork(1); // Cooperatively consume work budget
                    }
                }
                return c.integer(total);
            }, 0, 0));
            exports.put("busy_over", ctx.nativeFunction("busy_over", (c, args) -> {
                // Consumes more work than a typical slice allows
                for (long i = 0; i < 100000; i++) {
                    c.consumeWork(1);
                }
                return c.integer(0);
            }, 0, 0));
            exports.put("answer", ctx.integer(42));
            return Map.copyOf(exports);
        }
    }
}
