package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

public record HardwarePortProfile(String id, HardwareInterfaceSpec specification, OptionalInt lanes,
                                   OptionalInt requiredLanes,
                                   Set<HardwareInterfaceSpec.Capability> requiredCapabilities) {
    public HardwarePortProfile {
        id = HardwareSpecSupport.text("id", id, 128);
        Objects.requireNonNull(specification, "specification");
        Objects.requireNonNull(lanes, "lanes");
        Objects.requireNonNull(requiredLanes, "requiredLanes");
        if (lanes.isPresent() && (lanes.getAsInt() < 1 || lanes.getAsInt() > 1_000_000)
                || requiredLanes.isPresent() && (requiredLanes.getAsInt() < 1 || requiredLanes.getAsInt() > 1_000_000)) {
            throw new IllegalArgumentException("Port lane requirements are invalid");
        }
        requiredCapabilities = HardwareSpecSupport.enumSet(requiredCapabilities);
    }

    public static HardwarePortProfile of(String id, HardwareInterfaceSpec specification) {
        return new HardwarePortProfile(id, specification, OptionalInt.empty(), OptionalInt.empty(), Set.of());
    }
}
