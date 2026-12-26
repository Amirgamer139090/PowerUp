package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareCategory;
import dev.powerup.hardware.HardwareCompatibilityRequirement;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.HardwareModelProvenance;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwarePlatformPerformance;
import dev.powerup.hardware.HardwarePowerChemistry;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwareTechnology;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

public final class DesktopFixtureModels {
    public static final String MOTHERBOARD_ID = "PU-DESKTOP-MB-ATX";
    public static final String CASE_ID = "PU-DESKTOP-CASE-ATX";
    public static final String PSU_ID = "PU-DESKTOP-PSU-650";
    public static final String NVME_ID = "PU-DESKTOP-NVME-1TB";
    public static final String COOLER_ID = "PU-DESKTOP-COOLER-AM5";
    public static final String GPU_ID = "PU-DESKTOP-GPU-PCIE";

    private DesktopFixtureModels() {
    }

    public static List<HardwareModel> builtins() {
        List<HardwareModel> models = new ArrayList<>();
        models.add(motherboard());
        models.add(caseModel());
        models.add(psu());
        models.add(nvme());
        models.add(cooler());
        models.add(gpu());
        models.add(cpuLga());
        models.add(ramDdr4());
        models.add(psuLowPower());
        models.add(unknownFirmwareCpu());
        models.add(firmwareUpdateCpu());
        models.add(armCpu());
        models.add(largeGpu());
        return List.copyOf(models);
    }

    public static void registerBuiltins(HardwareModelRegistry registry) {
        for (HardwareModel model : builtins()) {
            if (registry.find(model.key()).isPresent()) {
                if (!registry.find(model.key()).orElseThrow().equals(model)) {
                    throw new DesktopException("FIXTURE_MODEL_CONFLICT", "Desktop fixture model conflicts with a registered model");
                }
            } else {
                registry.registerBuiltIn(model);
            }
        }
    }

    public static HardwareModel motherboard() {
        return model(MOTHERBOARD_ID, HardwareCategory.PLATFORM, dev.powerup.hardware.HardwareSubtype.MOTHERBOARD,
                "Desktop ATX Motherboard", physical(HardwarePhysicalSpec.FormFactor.ATX, 305, 244, 20,
                        Set.of(HardwarePhysicalSpec.MountType.SCREW_MOUNT, HardwarePhysicalSpec.MountType.DIMM_SLOT,
                                HardwarePhysicalSpec.MountType.M_2_SLOT, HardwarePhysicalSpec.MountType.SATA,
                                HardwarePhysicalSpec.MountType.PCIE_X16, HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                        Set.of(HardwarePhysicalSpec.SocketType.AM5, HardwarePhysicalSpec.SocketType.DIMM,
                                HardwarePhysicalSpec.SocketType.M_2_M_KEY, HardwarePhysicalSpec.SocketType.SATA,
                                HardwarePhysicalSpec.SocketType.PCI_E)),
                electrical(12, 20, 5, 13.2, 10, 100, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.DIMM, HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR,
                                HardwareInterfaceSpec.Protocol.DDR5, 1, 51_200, Set.of(HardwareInterfaceSpec.Capability.DATA,
                                        HardwareInterfaceSpec.Capability.CLOCK)),
                        interfaceSpec(HardwareInterfaceSpec.Type.INTERNAL_CONTROLLER, HardwareInterfaceSpec.ConnectorType.CPU_SOCKET,
                                HardwareInterfaceSpec.Protocol.CPU_BUS, 1, 0, Set.of(HardwareInterfaceSpec.Capability.POWER,
                                        HardwareInterfaceSpec.Capability.CLOCK, HardwareInterfaceSpec.Capability.CONTROL)),
                        interfaceSpec(HardwareInterfaceSpec.Type.M_2_NVME, HardwareInterfaceSpec.ConnectorType.M_2_CONNECTOR,
                                HardwareInterfaceSpec.Protocol.NVME_1_4, 1, 7_000,
                                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE)),
                        interfaceSpec(HardwareInterfaceSpec.Type.PCI_E, HardwareInterfaceSpec.ConnectorType.PCIE_EDGE,
                                HardwareInterfaceSpec.Protocol.PCIE_4_0, 4, 16_000,
                                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.EXPANSION)),
                        interfaceSpec(HardwareInterfaceSpec.Type.SATA, HardwareInterfaceSpec.ConnectorType.SATA_CONNECTOR,
                                HardwareInterfaceSpec.Protocol.SATA_3_0, 1, 6_000,
                                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE))),
                new HardwarePlatformPerformance(2, 2, 2, 128_000_000_000L, 300),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5"),
                        requirement(HardwareCompatibilityRequirement.Type.FORM_FACTOR, "ATX"),
                        requirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "PLATFORM_FIRMWARE")),
                Set.of(HardwareTechnology.PCB_MULTILAYER, HardwareTechnology.PRECISION_ASSEMBLY));
    }

    public static HardwareModel caseModel() {
        return model(CASE_ID, HardwareCategory.PLATFORM, dev.powerup.hardware.HardwareSubtype.CASE_CHASSIS,
                "Desktop ATX Case", physical(HardwarePhysicalSpec.FormFactor.CASE_CHASSIS, 450, 450, 450,
                        Set.of(HardwarePhysicalSpec.MountType.CASE_MOUNT, HardwarePhysicalSpec.MountType.SCREW_MOUNT), Set.of()),
                electrical(OptionalDouble.empty(), 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                        OptionalDouble.empty(), Set.of()), List.of(),
                new HardwarePlatformPerformance(2, 4, 2, 128_000_000_000L, 300),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.FORM_FACTOR, "ATX")),
                Set.of(HardwareTechnology.PCB_MULTILAYER));
    }

    public static HardwareModel psu() {
        return model(PSU_ID, HardwareCategory.POWER, dev.powerup.hardware.HardwareSubtype.PSU, "Desktop 650 W PSU",
                physical(HardwarePhysicalSpec.FormFactor.POWER_MODULE, 150, 86, 160,
                        Set.of(HardwarePhysicalSpec.MountType.SCREW_MOUNT), Set.of()),
                electrical(12, 0, 54, 12.6, 60, 650,
                        Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER,
                                HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN)), List.of(),
                new HardwarePowerPerformance(OptionalDouble.of(1_000), 650, HardwarePowerChemistry.PSU), Set.of(),
                Set.of(HardwareTechnology.PCB_MULTILAYER, HardwareTechnology.PRECISION_ASSEMBLY));
    }

    public static HardwareModel nvme() {
        return model(NVME_ID, HardwareCategory.STORAGE, dev.powerup.hardware.HardwareSubtype.NVME_SSD, "Desktop NVMe 1 TB",
                physical(HardwarePhysicalSpec.FormFactor.STORAGE_MODULE, 22, 80, 10,
                        Set.of(HardwarePhysicalSpec.MountType.M_2_SLOT), Set.of(HardwarePhysicalSpec.SocketType.M_2_M_KEY)),
                electrical(12, 5, 1, 13.2, 2, 10, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.M_2_NVME, HardwareInterfaceSpec.ConnectorType.M_2_CONNECTOR,
                        HardwareInterfaceSpec.Protocol.NVME_1_4, 1, 7_000,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE))),
                new dev.powerup.hardware.HardwareStoragePerformance(1_000_000_000_000L, 7_000, 6_500,
                        OptionalDouble.of(100), 1),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "NVME_FIRMWARE_1"),
                        requirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "NVME_1_4")),
                Set.of(HardwareTechnology.STORAGE_NVME, HardwareTechnology.PRECISION_ASSEMBLY));
    }

    public static HardwareModel cooler() {
        return model(COOLER_ID, HardwareCategory.COOLING, dev.powerup.hardware.HardwareSubtype.AIR_COOLER,
                "Desktop AM5 Air Cooler", physical(HardwarePhysicalSpec.FormFactor.COOLING_MODULE, 120, 120, 160,
                        Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET, HardwarePhysicalSpec.MountType.FAN_MOUNT),
                        Set.of(HardwarePhysicalSpec.SocketType.AM5)),
                electrical(12, 5, 1, 13.2, 2, 10, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.INTERNAL_CONTROLLER, HardwareInterfaceSpec.ConnectorType.GPIO_HEADER,
                        HardwareInterfaceSpec.Protocol.GPIO, 1, 0, Set.of(HardwareInterfaceSpec.Capability.CONTROL))),
                new dev.powerup.hardware.HardwareCoolingPerformance(OptionalDouble.of(80), OptionalDouble.of(25),
                        OptionalDouble.empty(), OptionalDouble.empty()),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5")),
                Set.of(HardwareTechnology.PCB_MULTILAYER, HardwareTechnology.PRECISION_ASSEMBLY));
    }

    public static HardwareModel gpu() {
        return model(GPU_ID, HardwareCategory.CONNECTIVITY_EXPANSION, dev.powerup.hardware.HardwareSubtype.EXPANSION_CARD,
                "Desktop PCIe Expansion Card", physical(HardwarePhysicalSpec.FormFactor.EXPANSION_CARD, 300, 120, 40,
                        Set.of(HardwarePhysicalSpec.MountType.PCIE_X16), Set.of(HardwarePhysicalSpec.SocketType.PCI_E)),
                electrical(12, 75, 6, 13.2, 10, 95, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.PCI_E, HardwareInterfaceSpec.ConnectorType.PCIE_EDGE,
                        HardwareInterfaceSpec.Protocol.PCIE_4_0, 4, 16_000,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.EXPANSION))),
                new dev.powerup.hardware.HardwareConnectivityPerformance(OptionalDouble.of(10_000), 0, OptionalDouble.empty(), 1),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "PCIE_4_0")),
                Set.of(HardwareTechnology.PCB_MULTILAYER));
    }

    public static HardwareModel cpuLga() {
        HardwareModel cpu = HardwareModels.cpu();
        return copy(cpu, "PU-DESKTOP-CPU-LGA", physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, 37.5, 37.5, 3.5,
                Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET), Set.of(HardwarePhysicalSpec.SocketType.LGA1700)),
                cpu.electrical(), cpu.interfaces(), cpu.performance(),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "LGA1700"),
                        requirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "CPU_FIRMWARE_1")), cpu.requiredTechnologies());
    }

    public static HardwareModel ramDdr4() {
        HardwareModel ram = HardwareModels.ram();
        return copy(ram, "PU-DESKTOP-RAM-DDR4", ram.physical(), ram.electrical(),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.DIMM, HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR,
                        HardwareInterfaceSpec.Protocol.DDR4, 1, 34_000,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CLOCK))),
                new HardwareMemoryPerformance(16L * 1024 * 1024 * 1024, 3_200, OptionalDouble.of(40),
                        HardwareMemoryTechnology.DDR4),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "DDR4"),
                        requirement(HardwareCompatibilityRequirement.Type.VOLTAGE, "1.1")),
                Set.of(HardwareTechnology.MEMORY_DDR4, HardwareTechnology.PRECISION_ASSEMBLY));
    }

    public static HardwareModel psuLowPower() {
        HardwareModel psu = psu();
        return copy(psu, "PU-DESKTOP-PSU-100", psu.physical(),
                electrical(12, 0, 8, 12.6, 10, 100, psu.electrical().powerConnectors()), psu.interfaces(),
                new HardwarePowerPerformance(OptionalDouble.of(200), 100, HardwarePowerChemistry.PSU), psu.compatibilityRequirements(),
                psu.requiredTechnologies());
    }

    public static HardwareModel unknownFirmwareCpu() {
        HardwareModel cpu = HardwareModels.cpu();
        return copy(cpu, "PU-DESKTOP-CPU-UNKNOWN-FIRMWARE", cpu.physical(), cpu.electrical(), cpu.interfaces(), cpu.performance(),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5"),
                        requirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "UNKNOWN_CAPABILITY")), cpu.requiredTechnologies());
    }

    public static HardwareModel firmwareUpdateCpu() {
        HardwareModel cpu = HardwareModels.cpu();
        return copy(cpu, "PU-DESKTOP-CPU-FIRMWARE-UPDATE", cpu.physical(), cpu.electrical(), cpu.interfaces(), cpu.performance(),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5"),
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE,
                                "CPU_FIRMWARE_1", 2, 0)), cpu.requiredTechnologies());
    }

    public static HardwareModel armCpu() {
        HardwareModel cpu = HardwareModels.cpu();
        return copy(cpu, "PU-DESKTOP-CPU-ARM", cpu.physical(), cpu.electrical(), cpu.interfaces(), cpu.performance(),
                Set.of(requirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5"),
                        requirement(HardwareCompatibilityRequirement.Type.PLATFORM, "ARM64")), cpu.requiredTechnologies());
    }

    public static HardwareModel largeGpu() {
        HardwareModel gpu = gpu();
        return copy(gpu, "PU-DESKTOP-GPU-LARGE", physical(HardwarePhysicalSpec.FormFactor.EXPANSION_CARD, 500, 200, 100,
                Set.of(HardwarePhysicalSpec.MountType.PCIE_X16), Set.of(HardwarePhysicalSpec.SocketType.PCI_E)),
                gpu.electrical(), gpu.interfaces(), gpu.performance(), gpu.compatibilityRequirements(), gpu.requiredTechnologies());
    }

    private static HardwareModel model(String id, HardwareCategory category, dev.powerup.hardware.HardwareSubtype subtype,
                                       String name, HardwarePhysicalSpec physical, HardwareElectricalSpec electrical,
                                       List<HardwareInterfaceSpec> interfaces,
                                       dev.powerup.hardware.HardwarePerformanceSpec performance,
                                       Set<HardwareCompatibilityRequirement> requirements, Set<HardwareTechnology> technologies) {
        return new HardwareModel(new HardwareModelKey(id, 1), category, subtype, name, "Power Up! Desktop Fixtures", physical,
                electrical, interfaces, performance, requirements, technologies,
                new HardwareModelProvenance("desktop:fixtures", "TheAGX", "docs/desktop-computer-system.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    private static HardwareModel copy(HardwareModel source, String id, HardwarePhysicalSpec physical,
                                      HardwareElectricalSpec electrical, List<HardwareInterfaceSpec> interfaces,
                                      dev.powerup.hardware.HardwarePerformanceSpec performance,
                                      Set<HardwareCompatibilityRequirement> requirements, Set<HardwareTechnology> technologies) {
        return new HardwareModel(new HardwareModelKey(id, 1), source.category(), source.subtype(), source.modelName(),
                source.manufacturer(), physical, electrical, interfaces, performance, requirements, technologies,
                new HardwareModelProvenance("desktop:fixtures", "TheAGX", "docs/desktop-computer-system.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    private static HardwarePhysicalSpec physical(HardwarePhysicalSpec.FormFactor formFactor, double width, double height,
                                                  double depth, Set<HardwarePhysicalSpec.MountType> mounts,
                                                  Set<HardwarePhysicalSpec.SocketType> sockets) {
        return new HardwarePhysicalSpec(formFactor, width, height, depth, OptionalDouble.of(100), 1_000, mounts, sockets);
    }

    private static HardwareElectricalSpec electrical(double voltage, double power, double current, double maximumVoltage,
                                                      double maximumCurrent, double maximumPower,
                                                      Set<HardwareElectricalSpec.PowerConnectorType> connectors) {
        return new HardwareElectricalSpec(OptionalDouble.of(voltage), power, OptionalDouble.of(current), connectors,
                OptionalDouble.of(maximumVoltage), OptionalDouble.of(maximumCurrent), OptionalDouble.of(maximumPower));
    }

    private static HardwareElectricalSpec electrical(OptionalDouble voltage, double power, OptionalDouble current,
                                                      OptionalDouble maximumVoltage, OptionalDouble maximumCurrent,
                                                      OptionalDouble maximumPower,
                                                      Set<HardwareElectricalSpec.PowerConnectorType> connectors) {
        return new HardwareElectricalSpec(voltage, power, current, connectors, maximumVoltage, maximumCurrent, maximumPower);
    }

    private static HardwareInterfaceSpec interfaceSpec(HardwareInterfaceSpec.Type type,
                                                        HardwareInterfaceSpec.ConnectorType connector,
                                                        HardwareInterfaceSpec.Protocol protocol, int version, double bandwidth,
                                                        Set<HardwareInterfaceSpec.Capability> capabilities) {
        return new HardwareInterfaceSpec(type, connector, protocol, version,
                bandwidth > 0 ? OptionalDouble.of(bandwidth) : OptionalDouble.empty(), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                capabilities);
    }

    private static HardwareCompatibilityRequirement requirement(HardwareCompatibilityRequirement.Type type, String target) {
        return new HardwareCompatibilityRequirement(type, target, 1, 0);
    }
}
