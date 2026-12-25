package dev.powerup.runtime.device;

import java.util.Set;

public final class DeviceModules {
    public static final Set<String> MODULES = Set.of("powerup.system", "powerup.time", "powerup.energy",
            "powerup.machine", "powerup.sensor", "powerup.robot", "powerup.network", "powerup.storage", "powerup.file", "powerup.package");

    private DeviceModules() {
    }
}
