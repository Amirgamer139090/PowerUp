package dev.powerup.runtime.machine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record MachineRecipe(String id, List<MachineItem> inputs, List<MachineItem> outputs,
                            long durationTicks, long energyPerTick) {
    public MachineRecipe {
        Objects.requireNonNull(id, "id");
        if (id.isBlank() || id.length() > MachineLimits.MAX_RECIPE_ID_LENGTH
                || inputs == null || outputs == null || inputs.isEmpty() || outputs.isEmpty()
                || inputs.size() > MachineLimits.MAX_RECIPE_ITEMS || outputs.size() > MachineLimits.MAX_RECIPE_ITEMS
                || durationTicks <= 0 || durationTicks > MachineLimits.MAX_PROCESSING_TICKS
                || energyPerTick < 0 || energyPerTick > MachineLimits.MAX_ENERGY_PER_TICK) {
            throw new IllegalArgumentException("Invalid machine recipe");
        }
        inputs = immutableItems(inputs, "input");
        outputs = immutableItems(outputs, "output");
        if (totalEnergy() > MachineLimits.MAX_TOTAL_ENERGY) {
            throw new IllegalArgumentException("Machine recipe energy cost is too large");
        }
    }

    public long totalEnergy() {
        return durationTicks * energyPerTick;
    }

    private static List<MachineItem> immutableItems(List<MachineItem> items, String role) {
        Objects.requireNonNull(items, role);
        List<MachineItem> copy = new ArrayList<>(items.size());
        Set<String> ids = new HashSet<>();
        for (MachineItem item : items) {
            Objects.requireNonNull(item, role);
            if (!ids.add(item.itemId())) {
                throw new IllegalArgumentException("Duplicate recipe item: " + item.itemId());
            }
            copy.add(item);
        }
        copy.sort(Comparator.comparing(MachineItem::itemId));
        return List.copyOf(copy);
    }
}
