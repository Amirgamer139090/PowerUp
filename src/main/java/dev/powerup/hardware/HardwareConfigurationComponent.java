package dev.powerup.hardware;

import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareConfigurationComponent(HardwareComponentInstance instance, HardwareComponentRole role,
                                              List<HardwareSlotAssignment> slots, List<HardwarePortProfile> ports,
                                              List<HardwarePowerPortProfile> powerPorts,
                                              OptionalDouble powerDemandWatts, OptionalDouble peakPowerDemandWatts) {
    public HardwareConfigurationComponent {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(role, "role");
        slots = List.copyOf(Objects.requireNonNull(slots, "slots"));
        ports = List.copyOf(Objects.requireNonNull(ports, "ports"));
        powerPorts = List.copyOf(Objects.requireNonNull(powerPorts, "powerPorts"));
        Objects.requireNonNull(powerDemandWatts, "powerDemandWatts");
        Objects.requireNonNull(peakPowerDemandWatts, "peakPowerDemandWatts");
        HardwareSpecSupport.optionalNonNegative("powerDemandWatts", powerDemandWatts);
        HardwareSpecSupport.optionalNonNegative("peakPowerDemandWatts", peakPowerDemandWatts);
        if (slots.size() > 64 || ports.size() > 64 || powerPorts.size() > 64) {
            throw new IllegalArgumentException("A configuration component exceeds its metadata bound");
        }
    }

    public static HardwareConfigurationComponent of(HardwareComponentInstance instance, HardwareComponentRole role) {
        return new HardwareConfigurationComponent(instance, role, List.of(), List.of(), List.of(), OptionalDouble.empty(),
                OptionalDouble.empty());
    }

    public static HardwareConfigurationComponent of(HardwareComponentInstance instance, HardwareComponentRole role,
                                                     List<HardwareSlotAssignment> slots,
                                                     List<HardwarePortProfile> ports,
                                                     List<HardwarePowerPortProfile> powerPorts) {
        return new HardwareConfigurationComponent(instance, role, slots, ports, powerPorts, OptionalDouble.empty(),
                OptionalDouble.empty());
    }
}
