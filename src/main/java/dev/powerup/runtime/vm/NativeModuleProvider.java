package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.Map;

/**
 * Provider for a native (Java-implemented) guest module.
 * Implementations supply exported values (functions, constants) that
 * are exposed to guest code through normal module attribute access.
 */
public interface NativeModuleProvider {
    /**
     * Canonical module name (e.g., "native_test", "math").
     */
    String moduleName();

    /**
     * Creates the exported values for this module.
     * Called once per VM session when the module is first imported.
     * The returned map keys are export names; values are guest values
     * (typically VmNativeFunction instances or scalar values).
     */
    Map<String, Value> createExports(VmNativeFunction.NativeCallContext ctx);
}
