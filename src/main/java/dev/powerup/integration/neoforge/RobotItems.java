package dev.powerup.integration.neoforge;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.robot.RobotChassisDefinition;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotHardwareSnapshotCodec;
import dev.powerup.runtime.robot.RobotModuleDefinition;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.robot.RobotMovementDirection;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import dev.powerup.runtime.robot.RobotProgramAssignmentCodec;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.world.item.ItemStack;

public final class RobotItems {
    private RobotItems() {
    }

    public static ItemStack createStack(RobotHardwareSnapshot snapshot) {
        return createStack(snapshot, null);
    }

    public static ItemStack createStack(RobotHardwareSnapshot snapshot, RobotProgramAssignment assignment) {
        return createStack(snapshot, assignment, null);
    }

    public static ItemStack createStack(RobotHardwareSnapshot snapshot, RobotProgramAssignment assignment, UUID owner) {
        return createStack(snapshot, assignment, owner, null);
    }

    public static ItemStack createStack(RobotHardwareSnapshot snapshot, RobotProgramAssignment assignment, UUID owner,
                                        RobotMovementDirection direction) {
        ItemStack stack = new ItemStack(RobotBlocks.robotItem());
        stack.set(RobotComponents.HARDWARE, RobotHardwareSnapshotCodec.encodeBase64(snapshot));
        if (assignment != null) {
            stack.set(RobotComponents.PROGRAM, RobotProgramAssignmentCodec.encodeBase64(assignment));
        }
        if (owner != null) {
            stack.set(RobotComponents.OWNER, owner.toString());
        }
        if (direction != null) {
            stack.set(RobotComponents.DIRECTION, direction.name());
        }
        return stack;
    }

    public static Optional<RobotMovementDirection> readDirection(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        String encoded = stack.get(RobotComponents.DIRECTION);
        if (encoded == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(RobotMovementDirection.fromId(encoded));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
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

    public static Optional<UUID> readOwner(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        String encoded = stack.get(RobotComponents.OWNER);
        if (encoded == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(encoded));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }

    public static Optional<RobotProgramAssignment> readAssignment(ItemStack stack, RobotHardwareSnapshot snapshot) {
        if (stack == null || stack.isEmpty() || snapshot == null) {
            return Optional.empty();
        }
        String encoded = stack.get(RobotComponents.PROGRAM);
        if (encoded == null) {
            return Optional.empty();
        }
        try {
            RobotHardware hardware = RobotHardware.restore(snapshot, RobotModuleRegistry.withDefaults());
            Set<Capability> capabilities = new TreeSet<>((left, right) -> left.id().compareTo(right.id()));
            capabilities.addAll(hardware.capabilities());
            capabilities.add(Capability.TIME);
            return Optional.of(RobotProgramAssignmentCodec.decodeBase64(encoded, capabilities));
        } catch (RuntimeException error) {
            return Optional.empty();
        }
    }
}
