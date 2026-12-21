package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcModule;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record ComputerProgramReference(ProgramId programId, String entrypoint) {
    public static final String MODULE_ENTRYPOINT = "<module>";

    public ComputerProgramReference {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(entrypoint, "entrypoint");
        if (!MODULE_ENTRYPOINT.equals(entrypoint)
                && !entrypoint.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("Invalid computer program entrypoint");
        }
    }

    public static ComputerProgramReference main(ProgramId programId) {
        return new ComputerProgramReference(programId, "main");
    }

    public static ComputerProgramReference module(ProgramId programId) {
        return new ComputerProgramReference(programId, MODULE_ENTRYPOINT);
    }

    public static ComputerProgramReference forModule(ProgramId programId, PbcModule module) {
        Objects.requireNonNull(module, "module");
        for (PbcModule.Function function : module.functions()) {
            if (function.flags() == 1 || function.nameIndex() < 0 || function.nameIndex() >= module.names().size()) {
                continue;
            }
            String name = new String(module.names().get((int) function.nameIndex()).utf8(), StandardCharsets.UTF_8);
            if (name.equals("main")) {
                return main(programId);
            }
        }
        return module(programId);
    }
}
