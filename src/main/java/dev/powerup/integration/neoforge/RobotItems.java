package dev.powerup.integration.neoforge;

import dev.powerup.runtime.robot.RobotChassisDefinition;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotHardwareSnapshotCodec;
import dev.powerup.runtime.robot.RobotModuleDefinition;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.util.Optional;
import net.minecraft.world.item.ItemStack;

public final class RobotItems {
    private RobotItems() {
    }

    public static ItemStack createStack(RobotHardwareSnapshot snapshot) {
        ItemStack stack = new ItemStack(RobotBlocks.robotItem());
        stack.set(RobotComponents.HARDWARE, RobotHardwareSnapshotCodec.encodeBase64(snapshot));
        return stack;
    }

    public static ItemStack createComponentStack(String componentId) {
        return new ItemStack(RobotBlocks.componentItem(componentId));
    }

    public static Optional<String> componentId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();
        for (RobotChassisDefinition chassis : registry.chassis()) {
            if (stack.is(RobotBlocks.componentItem(chassis.id()))) {
                return Optional.of(chassis.id());
            }
        }
        for (RobotModuleDefinition module : registry.modules()) {
            if (stack.is(RobotBlocks.componentItem(module.id()))) {
                return Optional.of(module.id());
            }
        }
        return Optional.empty();
    }

    public static Optional<RobotHardwareSnapshot> readSnapshot(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        String encoded = stack.get(RobotComponents.HARDWARE);
        if (encoded == null) {
            return Optional.empty();
        }
        try {
            RobotHardwareSnapshot snapshot = RobotHardwareSnapshotCodec.decodeBase64(encoded);
            RobotHardware.restore(snapshot, RobotModuleRegistry.withDefaults());
            return Optional.of(snapshot);
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }
}
