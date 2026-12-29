package dev.powerup.runtime.machine;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record MachineOperation(String recipeId, List<MachineItem> reservedInputs, List<MachineItem> outputs,
                               long durationTicks, long energyPerTick, long progress) {
    public MachineOperation {
        Objects.requireNonNull(recipeId, "recipeId");
        Objects.requireNonNull(reservedInputs, "reservedInputs");
        Objects.requireNonNull(outputs, "outputs");
        if (recipeId.isBlank() || recipeId.length() > MachineLimits.MAX_RECIPE_ID_LENGTH
                || reservedInputs.isEmpty() || outputs.isEmpty()
                || reservedInputs.size() > MachineLimits.MAX_RECIPE_ITEMS || outputs.size() > MachineLimits.MAX_RECIPE_ITEMS
                || durationTicks <= 0 || durationTicks > MachineLimits.MAX_PROCESSING_TICKS
                || energyPerTick < 0 || energyPerTick > MachineLimits.MAX_ENERGY_PER_TICK
                || progress < 0 || progress > durationTicks) {
            throw new IllegalArgumentException("Invalid machine operation");
        }
        Set<String> reservedIds = new HashSet<>();
        Set<String> outputIds = new HashSet<>();
        for (MachineItem item : reservedInputs) {
            if (!reservedIds.add(item.itemId())) {
                throw new IllegalArgumentException("Duplicate reserved machine input");
            }
        }
        for (MachineItem item : outputs) {
            if (!outputIds.add(item.itemId())) {
                throw new IllegalArgumentException("Duplicate machine output");
            }
        }
        reservedInputs = List.copyOf(reservedInputs);
        outputs = List.copyOf(outputs);
    }

    public MachineOperation advance() {
        if (progress >= durationTicks) {
            throw new IllegalStateException("Machine operation is already complete");
        }
        return new MachineOperation(recipeId, reservedInputs, outputs, durationTicks, energyPerTick, progress + 1);
    }
}
