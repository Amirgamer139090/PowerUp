package dev.powerup.runtime.machine;

import dev.powerup.runtime.device.MachineState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record MachineData(String id, MachineKind kind, MachineState state, long energyStored,
                          long energyCapacity, long maxEnergyInput, long maxEnergyOutput,
                          MachineInventory input, MachineInventory output, List<MachineInventory> destinations,
                          String selectedRecipe, int speed, Map<String, String> rules, String defaultDestination,
                          MachineOperation operation, int lastProgress, String diagnostic) {
    public MachineData {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        input = Objects.requireNonNull(input, "input").copy();
        output = output == null ? null : output.copy();
        Objects.requireNonNull(destinations, "destinations");
        Objects.requireNonNull(rules, "rules");
        Objects.requireNonNull(defaultDestination, "defaultDestination");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (energyStored < 0 || energyCapacity < 0 || energyStored > energyCapacity
                || maxEnergyInput < 0 || maxEnergyInput > energyCapacity
                || maxEnergyOutput < 0 || maxEnergyOutput > energyCapacity
                || speed < 1 || speed > MachineLimits.MAX_SPEED || lastProgress < 0 || lastProgress > 100
                || diagnostic.length() > MachineLimits.MAX_CONFIG_VALUE_LENGTH) {
            throw new IllegalArgumentException("Invalid machine state data");
        }
        List<MachineInventory> destinationCopies = new ArrayList<>(destinations.size());
        for (MachineInventory destination : destinations) {
            destinationCopies.add(Objects.requireNonNull(destination, "destination").copy());
        }
        destinations = List.copyOf(destinationCopies);
        rules = Map.copyOf(new TreeMap<>(rules));
    }
}
