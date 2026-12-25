package dev.powerup.hardware;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record HardwareSlotAssignment(String id, HardwareSlotKind kind, int capacity, boolean exclusive,
                                      Optional<HardwarePhysicalSpec.SocketType> socket,
                                      Optional<HardwareClearance> clearance, Set<HardwarePhysicalSpec.MountType> mounts) {
    public HardwareSlotAssignment {
        id = HardwareSpecSupport.text("id", id, 128);
        Objects.requireNonNull(kind, "kind");
        if (capacity < 0 || capacity > 1_000_000 || exclusive && capacity < 1) {
            throw new IllegalArgumentException("Slot capacity is invalid");
        }
        Objects.requireNonNull(socket, "socket");
        Objects.requireNonNull(clearance, "clearance");
        mounts = HardwareSpecSupport.enumSet(mounts);
    }

    public static HardwareSlotAssignment of(String id, HardwareSlotKind kind, int capacity, boolean exclusive) {
        return new HardwareSlotAssignment(id, kind, capacity, exclusive, Optional.empty(), Optional.empty(), Set.of());
    }
}
