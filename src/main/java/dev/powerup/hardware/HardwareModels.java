package dev.powerup.hardware;

import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

public final class HardwareModels {
    private HardwareModels() {
    }

    public static List<HardwareModel> builtins() {
        return List.of(cpu(), ram());
    }

    public static HardwareModel cpu() {
        HardwarePhysicalSpec physical = new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE,
                37.5, 37.5, 3.5, OptionalDouble.of(10), 1_000,
                Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET), Set.of(HardwarePhysicalSpec.SocketType.AM5));
        HardwareElectricalSpec electrical = new HardwareElectricalSpec(OptionalDouble.of(1.2), 65,
                OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                OptionalDouble.of(1.8), OptionalDouble.of(10), OptionalDouble.of(95));
        HardwareInterfaceSpec interfaceSpec = new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.INTERNAL_CONTROLLER,
                HardwareInterfaceSpec.ConnectorType.CPU_SOCKET, HardwareInterfaceSpec.Protocol.CPU_BUS, 1,
                OptionalDouble.empty(), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.POWER, HardwareInterfaceSpec.Capability.CLOCK,
                        HardwareInterfaceSpec.Capability.CONTROL));
        return new HardwareModel(new HardwareModelKey("PU-CPU-08C-35", 1), HardwareCategory.PROCESSING,
                HardwareSubtype.CPU, "Example 8-Core CPU", "Power Up! Example Hardware", physical, electrical,
                List.of(interfaceSpec),
                new HardwareProcessingPerformance(8, 16, 3_500, OptionalDouble.of(4_000), 33_554_432,
                        OptionalDouble.of(80), OptionalDouble.empty()),
                Set.of(new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5", 1, 0),
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE,
                                "CPU_FIRMWARE_1", 1, 1)),
                Set.of(HardwareTechnology.SILICON_05NM, HardwareTechnology.PRECISION_ASSEMBLY),
                new HardwareModelProvenance("builtin:hardware", "TheAGX", "docs/hardware-foundation.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    public static HardwareModel ram() {
        HardwarePhysicalSpec physical = new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.MEMORY_MODULE,
                133.35, 31.25, 1.2, OptionalDouble.of(10), 500, Set.of(HardwarePhysicalSpec.MountType.DIMM_SLOT),
                Set.of(HardwarePhysicalSpec.SocketType.DIMM));
        HardwareElectricalSpec electrical = new HardwareElectricalSpec(OptionalDouble.of(1.1), 5,
                OptionalDouble.empty(), Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                OptionalDouble.of(1.2), OptionalDouble.empty(), OptionalDouble.of(10));
        HardwareInterfaceSpec interfaceSpec = new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.DIMM,
                HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR, HardwareInterfaceSpec.Protocol.DDR5, 1,
                OptionalDouble.of(358_400), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CLOCK));
        return new HardwareModel(new HardwareModelKey("PU-DDR5-16GB-5600", 1), HardwareCategory.MEMORY,
                HardwareSubtype.RAM, "Example DDR5-5600 16GB Memory", "Power Up! Example Hardware", physical,
                electrical, List.of(interfaceSpec),
                new HardwareMemoryPerformance(16L * 1024 * 1024 * 1024, 5_600, OptionalDouble.of(40),
                        HardwareMemoryTechnology.DDR5),
                Set.of(new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "DDR5", 1, 0),
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.VOLTAGE, "1.1", 1, 0)),
                Set.of(HardwareTechnology.MEMORY_DDR5, HardwareTechnology.PRECISION_ASSEMBLY),
                new HardwareModelProvenance("builtin:hardware", "TheAGX", "docs/hardware-foundation.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }
}
