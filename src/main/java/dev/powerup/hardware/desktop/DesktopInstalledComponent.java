package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwarePowerPortProfile;
import dev.powerup.hardware.HardwarePortProfile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;

public record DesktopInstalledComponent(HardwareComponentInstance instance, HardwareComponentRole role,
                                        List<HardwarePortProfile> ports, List<HardwarePowerPortProfile> powerPorts,
                                        OptionalDouble powerDemandWatts, OptionalDouble peakPowerDemandWatts) {
    public DesktopInstalledComponent {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(ports, "ports");
        Objects.requireNonNull(powerPorts, "powerPorts");
        Objects.requireNonNull(powerDemandWatts, "powerDemandWatts");
        Objects.requireNonNull(peakPowerDemandWatts, "peakPowerDemandWatts");
        if (ports.size() > DesktopLimits.MAX_PORTS || powerPorts.size() > DesktopLimits.MAX_PORTS) {
            throw new IllegalArgumentException("Too many desktop component ports");
        }
        requireDemand(powerDemandWatts);
        requireDemand(peakPowerDemandWatts);
        if (powerDemandWatts.isPresent() && peakPowerDemandWatts.isPresent()
                && peakPowerDemandWatts.getAsDouble() < powerDemandWatts.getAsDouble()) {
            throw new IllegalArgumentException("Peak desktop power demand is below normal demand");
        }
        List<HardwarePortProfile> sortedPorts = new ArrayList<>(ports);
        sortedPorts.sort(Comparator.comparing(HardwarePortProfile::id));
        List<HardwarePowerPortProfile> sortedPowerPorts = new ArrayList<>(powerPorts);
        sortedPowerPorts.sort(Comparator.comparing(HardwarePowerPortProfile::id));
        ports = List.copyOf(sortedPorts);
        powerPorts = List.copyOf(sortedPowerPorts);
        for (int index = 1; index < ports.size(); index++) {
            if (ports.get(index - 1).id().equals(ports.get(index).id())) {
                throw new IllegalArgumentException("Duplicate desktop data port identifier");
            }
        }
        for (int index = 1; index < powerPorts.size(); index++) {
            if (powerPorts.get(index - 1).id().equals(powerPorts.get(index).id())) {
                throw new IllegalArgumentException("Duplicate desktop power port identifier");
            }
        }
    }

    public static DesktopInstalledComponent of(HardwareComponentInstance instance, HardwareComponentRole role) {
        HardwareModel model = instance.model().orElse(null);
        if (model == null) {
            return new DesktopInstalledComponent(instance, role, List.of(), List.of(), OptionalDouble.empty(),
                    OptionalDouble.empty());
        }
        OptionalDouble normal = model.electrical().powerConsumptionWatts() > 0
                ? OptionalDouble.of(model.electrical().powerConsumptionWatts()) : OptionalDouble.empty();
        OptionalDouble peak = model.electrical().maximumPowerWatts().isPresent()
                ? model.electrical().maximumPowerWatts() : normal;
        return new DesktopInstalledComponent(instance, role, DesktopPorts.dataPorts(model), DesktopPorts.powerPorts(model),
                normal, peak);
    }

    private static void requireDemand(OptionalDouble value) {
        if (value.isPresent() && (!Double.isFinite(value.getAsDouble()) || value.getAsDouble() < 0)) {
            throw new IllegalArgumentException("Desktop power demand must be finite and nonnegative");
        }
    }
}
