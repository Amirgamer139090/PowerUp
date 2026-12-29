package dev.powerup.runtime.vm;

import java.util.Map;
import java.util.Set;

/**
 * Immutable registry of native module providers.
 * Standard modules take precedence over storage/user modules with the
 * same name. The registry is frozen after construction.
 */
public final class NativeModuleRegistry {
    private final Map<String, NativeModuleProvider> providers;

    private NativeModuleRegistry(Map<String, NativeModuleProvider> providers) {
        this.providers = Map.copyOf(providers);
    }

    public static NativeModuleRegistry of(Map<String, NativeModuleProvider> providers) {
        return new NativeModuleRegistry(providers);
    }

    public static NativeModuleRegistry empty() {
        return new NativeModuleRegistry(Map.of());
    }

    /**
     * Returns the provider for the given module name, or null if not found.
     */
    public NativeModuleProvider get(String moduleName) {
        return providers.get(moduleName);
    }

    public boolean contains(String moduleName) {
        return providers.containsKey(moduleName);
    }

    public Set<String> moduleNames() {
        return providers.keySet();
    }
}
