package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;

public interface VmModuleLoader {
    PbcModule loadModule(String moduleName);

    List<String> resolveModuleName(String requestingModule, String importedName);
}
