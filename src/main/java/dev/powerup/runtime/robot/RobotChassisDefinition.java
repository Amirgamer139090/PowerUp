package dev.powerup.runtime.robot;

import java.util.Objects;
import java.util.regex.Pattern;

public record RobotChassisDefinition(String id, String itemId, int tier, int weight, int moduleSlots, int toolSlots,
                                     int maxWeight, int baseDurability, int maxProcessorTier, int maxEnergyTier,
                                     int maxMotorTier, long maxEnergyCapacity) {
    private static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public RobotChassisDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(itemId, "itemId");
        if (id.isBlank() || id.length() > 64 || !ITEM_ID.matcher(itemId).matches() || tier < 1 || tier > 16
                || weight < 0 || weight > 1_000 || moduleSlots < 1 || moduleSlots > 16 || toolSlots < 0
                || toolSlots > moduleSlots || maxWeight < 1 || maxWeight > 1_000 || baseDurability < 1
                || baseDurability > 1_000_000 || maxProcessorTier < 1 || maxProcessorTier > 16
                || maxEnergyTier < 1 || maxEnergyTier > 16 || maxMotorTier < 1 || maxMotorTier > 16
                || maxEnergyCapacity < 0 || maxEnergyCapacity > 1_000_000) {
            throw new IllegalArgumentException("Invalid robot chassis definition");
        }
    }
}
