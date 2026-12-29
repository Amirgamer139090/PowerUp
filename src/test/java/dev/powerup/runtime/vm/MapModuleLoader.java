package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.HashMap;
import java.util.Map;

public final class MapModuleLoader implements VmModuleLoader {
    private final Map<String, PbcModule> modules = new HashMap<>();

    public MapModuleLoader register(String name, PbcModule module) {
        modules.put(name, module);
        return this;
    }

    @Override
    public PbcModule loadModule(String moduleName) {
        return modules.get(moduleName);
    }

    @Override
    public java.util.List<String> resolveModuleName(String requestingModule, String importedName) {
        return java.util.List.of(importedName);
    }
}
