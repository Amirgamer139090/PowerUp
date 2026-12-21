package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.ProgramId;
import java.util.Objects;

public record ComputerProgramReference(ProgramId programId, String entrypoint) {
    public ComputerProgramReference {
        Objects.requireNonNull(programId, "programId");
        Objects.requireNonNull(entrypoint, "entrypoint");
        if (!entrypoint.matches("[A-Za-z_][A-Za-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("Invalid computer program entrypoint");
        }
    }

    public static ComputerProgramReference main(ProgramId programId) {
        return new ComputerProgramReference(programId, "main");
    }
}
