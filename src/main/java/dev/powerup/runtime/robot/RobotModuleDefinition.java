package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.Capability;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record RobotModuleDefinition(String id, String itemId, RobotModuleCategory category, int tier, int weight,
                                    long energyCapacity, long maxEnergyInput, long maxEnergyOutput,
                                    long executionLimit, Set<Capability> capabilities) {
    private static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public RobotModuleDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(capabilities, "capabilities");
        if (category == RobotModuleCategory.CHASSIS || id.isBlank() || id.length() > 64
                || !ITEM_ID.matcher(itemId).matches() || tier < 1 || tier > 16 || weight < 0 || weight > 1_000
                || energyCapacity < 0 || energyCapacity > 1_000_000 || maxEnergyInput < 0
                || maxEnergyInput > energyCapacity || maxEnergyOutput < 0 || maxEnergyOutput > energyCapacity
                || executionLimit < 0 || executionLimit > 1_000_000_000L) {
            throw new IllegalArgumentException("Invalid robot module definition");
        }
        if (category != RobotModuleCategory.ENERGY && (energyCapacity != 0 || maxEnergyInput != 0
                || maxEnergyOutput != 0)) {
            throw new IllegalArgumentException("Only energy modules can define energy storage");
        }
        if (category == RobotModuleCategory.ENERGY && energyCapacity == 0) {
            throw new IllegalArgumentException("Energy modules require a positive capacity");
        }
        if (category == RobotModuleCategory.PROCESSOR && executionLimit == 0) {
            throw new IllegalArgumentException("Processors require an execution limit");
        }
        capabilities = Set.copyOf(capabilities);
    }
}
