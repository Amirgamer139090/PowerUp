package dev.powerup.runtime.machine;

import dev.powerup.runtime.device.MachineState;
import java.util.Objects;

public record MachineTickResult(MachineState state, long energyUsed, int itemsMoved, boolean completed,
                                String diagnostic) {
    public MachineTickResult {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (energyUsed < 0 || itemsMoved < 0) {
            throw new IllegalArgumentException("Invalid machine tick result");
        }
    }

    public static MachineTickResult noOp(MachineState state, String diagnostic) {
        return new MachineTickResult(state, 0, 0, false, diagnostic);
    }
}
