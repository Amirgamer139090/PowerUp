package dev.powerup.hardware;

import java.util.List;

public final class HardwareCompatibilityRules {
    private HardwareCompatibilityRules() {
    }

    public static List<HardwareCompatibilityRule> defaults() {
        return List.of(new PhysicalCompatibilityRule(), new ElectricalCompatibilityRule(),
                new InterfaceCompatibilityRule(), new FirmwareCompatibilityRule(), new ConfigurationCompatibilityRule());
    }
}
