package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopSlotType;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class FirmwareMotherboards {
    private FirmwareMotherboards() {
    }

    public static HardwareComponentInstance motherboard(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");
        List<DesktopComponentAssignment> boards = computer.components().stream()
                .filter(assignment -> assignment.component().role() == HardwareComponentRole.MOTHERBOARD
                        || assignment.slot().type() == DesktopSlotType.MOTHERBOARD)
                .toList();
        if (boards.isEmpty()) {
            throw new FirmwareException("MOTHERBOARD_NOT_FOUND", "The computer has no motherboard instance");
        }
        if (boards.size() != 1) {
            throw new FirmwareException("MOTHERBOARD_IDENTITY_AMBIGUOUS",
                    "The computer must have exactly one motherboard instance");
        }
        return boards.getFirst().instance();
    }

    public static FirmwareStorageBinding binding(DesktopComputer computer, UUID requesterId) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requesterId, "requesterId");
        UUID owner = computer.ownerId().orElseThrow(() ->
                new FirmwareException("OWNERSHIP_REQUIRED", "Firmware storage requires a computer owner"));
        if (!owner.equals(requesterId)) {
            throw new FirmwareException("OWNERSHIP_DENIED", "The requester does not own the computer");
        }
        HardwareComponentInstance motherboard = motherboard(computer);
        if (motherboard.owner().isPresent() && !motherboard.owner().orElseThrow().equals(requesterId)) {
            throw new FirmwareException("COMPONENT_OWNERSHIP_DENIED",
                    "The requester does not own the motherboard instance");
        }
        return new FirmwareStorageBinding(computer.id(), motherboard.id());
    }
}
