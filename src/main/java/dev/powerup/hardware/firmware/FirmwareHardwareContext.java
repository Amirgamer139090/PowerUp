package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import java.util.Objects;
import java.util.Optional;

/**
 * Platform-neutral hardware information context for firmware execution.
 *
 * <p>Captures the scalar values that PIOS needs as guest input, derived from
 * the actual host platform state. Unknown values are represented explicitly
 * (empty strings, 0, false) rather than fabricated.
 *
 * <p>This abstraction allows future platform families (Laptop, Server,
 * Microcontroller, Embedded) to provide firmware hardware info without
 * modifying PIOS or the execution coordinator.
 */
public record FirmwareHardwareContext(String platformFamily, String architecture,
                                      int firmwareVersion, long memoryBytes, int cpuCores,
                                      boolean hasStorage, boolean hasPower, boolean supported) {

    public FirmwareHardwareContext {
        Objects.requireNonNull(platformFamily, "platformFamily");
        Objects.requireNonNull(architecture, "architecture");
        if (memoryBytes < 0 || cpuCores < 0 || firmwareVersion < 0) {
            throw new IllegalArgumentException("Hardware values must be non-negative");
        }
    }

    /**
     * Creates an unsupported context for platform types without an authoritative adapter.
     */
    public static FirmwareHardwareContext unsupported() {
        return new FirmwareHardwareContext("UNKNOWN", "UNKNOWN", 0, 0, 0, false, false, false);
    }

    /**
     * Creates a context from a DesktopComputer, extracting real hardware data
     * from installed components and platform definition.
     */
    public static FirmwareHardwareContext fromDesktop(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");

        String family = "UNKNOWN";
        String architecture = "UNKNOWN";
        int firmwareVersion = 0;
        boolean supported = false;

        if (computer.platform().isPresent()) {
            DesktopPlatformDefinition platform = computer.platform().orElseThrow();
            family = platform.family().name();
            architecture = platform.context().architecture().orElse("UNKNOWN");
            firmwareVersion = platform.context().firmwareVersion().orElse(0);
            supported = true;
        }

        long memoryBytes = 0;
        int cpuCores = 0;
        boolean hasStorage = false;
        boolean hasPower = false;

        for (DesktopComponentAssignment assignment : computer.components()) {
            HardwareComponentInstance instance = assignment.instance();
            Optional<dev.powerup.hardware.HardwareModel> modelOpt = instance.model();
            if (modelOpt.isEmpty()) continue;
            var model = modelOpt.get();
            HardwareComponentRole role = assignment.component().role();

            if (role == HardwareComponentRole.MEMORY
                    && model.performance() instanceof HardwareMemoryPerformance mem) {
                memoryBytes += mem.capacityBytes();
            }
            if (role == HardwareComponentRole.CPU
                    && model.performance() instanceof HardwareProcessingPerformance proc) {
                cpuCores += proc.cores();
            }
            if (role == HardwareComponentRole.STORAGE
                    && model.performance() instanceof HardwareStoragePerformance) {
                hasStorage = true;
            }
            if (role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY) {
                hasPower = true;
            }
        }

        return new FirmwareHardwareContext(family, architecture, firmwareVersion,
                memoryBytes, cpuCores, hasStorage, hasPower, supported);
    }
}
