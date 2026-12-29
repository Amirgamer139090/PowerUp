package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareConfiguration;
import dev.powerup.hardware.HardwareConfigurationComponent;
import dev.powerup.hardware.HardwareComponentRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class DesktopConfigurations {
    private DesktopConfigurations() {
    }

    public static Optional<HardwareConfiguration> create(DesktopComputer computer) {
        return create(computer, false);
    }

    public static Optional<HardwareConfiguration> create(DesktopComputer computer, boolean includeRequiredRoles) {
        if (computer.platform().isEmpty()) {
            return Optional.empty();
        }
        DesktopPlatformDefinition platform = computer.platform().orElseThrow();
        List<HardwareConfigurationComponent> components = new ArrayList<>();
        Set<HardwareComponentRole> requiredRoles = EnumSet.noneOf(HardwareComponentRole.class);
        if (includeRequiredRoles) {
            for (DesktopSlotDefinition slot : platform.requiredSlots()) {
                requiredRoles.add(slot.role());
            }
        }
        for (DesktopComponentAssignment assignment : computer.components()) {
            Optional<DesktopSlotDefinition> slot = platform.slot(assignment.slot());
            if (slot.isEmpty()) {
                return Optional.empty();
            }
            DesktopInstalledComponent component = assignment.component();
            components.add(new HardwareConfigurationComponent(component.instance(), component.role(),
                    List.of(slot.orElseThrow().assignment()), component.ports(), component.powerPorts(),
                    component.powerDemandWatts(), component.peakPowerDemandWatts()));
        }
        return Optional.of(new HardwareConfiguration(components, computer.connections(), computer.powerConnections(),
                requiredRoles, Optional.of(platform.context())));
    }
}
