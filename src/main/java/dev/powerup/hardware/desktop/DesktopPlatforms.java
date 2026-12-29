package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareClearance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.HardwareSlotAssignment;
import dev.powerup.hardware.HardwareSlotKind;
import dev.powerup.hardware.engineering.EngineeringQuantity;
import dev.powerup.hardware.engineering.EngineeringUnit;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public final class DesktopPlatforms {
    public static final DesktopPlatformKey ATX_KEY = new DesktopPlatformKey("PU-DESKTOP-ATX-01", 1);

    private DesktopPlatforms() {
    }

    public static List<DesktopPlatformDefinition> builtins() {
        return List.of(atx());
    }

    public static DesktopPlatformDefinition atx() {
        List<DesktopSlotDefinition> slots = List.of(
                slot(DesktopSlotKey.singleton(DesktopSlotType.CASE), HardwareComponentRole.CASE, true,
                        assignment("CASE", HardwareSlotKind.CASE_BAY, Optional.empty(), new HardwareClearance(500, 500, 500),
                                Set.of(HardwarePhysicalSpec.MountType.CASE_MOUNT, HardwarePhysicalSpec.MountType.SCREW_MOUNT)),
                        Set.of(HardwarePhysicalSpec.FormFactor.CASE_CHASSIS)),
                slot(DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), HardwareComponentRole.MOTHERBOARD, true,
                        assignment("MOTHERBOARD", HardwareSlotKind.CASE_BAY, Optional.empty(), new HardwareClearance(500, 500, 500),
                                Set.of(HardwarePhysicalSpec.MountType.CASE_MOUNT, HardwarePhysicalSpec.MountType.SCREW_MOUNT)),
                        Set.of(HardwarePhysicalSpec.FormFactor.ATX, HardwarePhysicalSpec.FormFactor.MICRO_ATX)),
                slot(DesktopSlotKey.singleton(DesktopSlotType.CPU), HardwareComponentRole.CPU, true,
                        assignment("CPU", HardwareSlotKind.CPU_SOCKET, Optional.of(HardwarePhysicalSpec.SocketType.AM5), null,
                                Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET)), Set.of()),
                memorySlot(0, true), memorySlot(1, false), nvmeSlot(), sataSlot(), expansionSlot(), psuSlot(), coolingSlot());
        HardwarePlatformContext context = new HardwarePlatformContext(ATX_KEY.platformId(), Optional.of("X86_64"),
                OptionalInt.of(1), Optional.of(Set.of(new dev.powerup.hardware.HardwareFirmwareCapability("PLATFORM_FIRMWARE", 1),
                        new dev.powerup.hardware.HardwareFirmwareCapability("CPU_FIRMWARE_1", 1),
                        new dev.powerup.hardware.HardwareFirmwareCapability("NVME_FIRMWARE_1", 1))),
                Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_1_4, HardwareInterfaceSpec.Protocol.NVME_2_0,
                        HardwareInterfaceSpec.Protocol.SATA_3_0)), Optional.of(false), Optional.of(true));
        return new DesktopPlatformDefinition(ATX_KEY, "Illustrative ATX Desktop", "Power Up! Desktop Fixtures", slots, context,
                DesktopPlatformOrigin.BUILT_IN, false,
                Optional.of(new HardwareModelKey(DesktopFixtureModels.MOTHERBOARD_ID, 1)),
                Optional.of(new HardwareModelKey(DesktopFixtureModels.CASE_ID, 1)));
    }

    private static DesktopSlotDefinition memorySlot(int index, boolean required) {
        DesktopSlotKey key = DesktopSlotKey.of(DesktopSlotType.MEMORY, index);
        return new DesktopSlotDefinition(key, HardwareComponentRole.MEMORY, required, false,
                assignment(key.id(), HardwareSlotKind.MEMORY_SLOT, Optional.of(HardwarePhysicalSpec.SocketType.DIMM), null,
                        Set.of(HardwarePhysicalSpec.MountType.DIMM_SLOT)),
                Optional.of(Set.of(HardwareMemoryTechnology.DDR5)), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.DDR5)),
                OptionalInt.empty(), Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CLOCK), Set.of(),
                Optional.empty());
    }

    private static DesktopSlotDefinition nvmeSlot() {
        DesktopSlotKey key = DesktopSlotKey.singleton(DesktopSlotType.STORAGE);
        return new DesktopSlotDefinition(key, HardwareComponentRole.STORAGE, true, true,
                assignment(key.id(), HardwareSlotKind.STORAGE_SLOT, Optional.of(HardwarePhysicalSpec.SocketType.M_2_M_KEY),
                        new HardwareClearance(100, 100, 20), Set.of(HardwarePhysicalSpec.MountType.M_2_SLOT)),
                Optional.empty(), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_1_4, HardwareInterfaceSpec.Protocol.NVME_2_0)),
                OptionalInt.empty(), Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE), Set.of(),
                Optional.empty());
    }

    private static DesktopSlotDefinition sataSlot() {
        DesktopSlotKey key = DesktopSlotKey.of(DesktopSlotType.STORAGE, 1);
        return new DesktopSlotDefinition(key, HardwareComponentRole.STORAGE, false, true,
                assignment(key.id(), HardwareSlotKind.STORAGE_SLOT, Optional.of(HardwarePhysicalSpec.SocketType.SATA),
                        new HardwareClearance(150, 150, 30), Set.of(HardwarePhysicalSpec.MountType.SATA)),
                Optional.empty(), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.SATA_3_0)), OptionalInt.empty(),
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE), Set.of(), Optional.empty());
    }

    private static DesktopSlotDefinition expansionSlot() {
        DesktopSlotKey key = DesktopSlotKey.singleton(DesktopSlotType.EXPANSION);
        return new DesktopSlotDefinition(key, HardwareComponentRole.EXPANSION, false, false,
                assignment(key.id(), HardwareSlotKind.EXPANSION_SLOT, Optional.of(HardwarePhysicalSpec.SocketType.PCI_E),
                        new HardwareClearance(350, 150, 50), Set.of(HardwarePhysicalSpec.MountType.PCIE_X16)),
                Optional.empty(), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.PCIE_4_0, HardwareInterfaceSpec.Protocol.PCIE_5_0,
                        HardwareInterfaceSpec.Protocol.PCIE_6_0)), OptionalInt.of(4),
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.EXPANSION), Set.of(), Optional.empty());
    }

    private static DesktopSlotDefinition psuSlot() {
        DesktopSlotKey key = DesktopSlotKey.singleton(DesktopSlotType.PSU);
        DesktopElectricalRequirements electrical = new DesktopElectricalRequirements(
                Optional.of(EngineeringQuantity.of(12, EngineeringUnit.VOLTS)),
                Set.of(dev.powerup.hardware.HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER,
                        dev.powerup.hardware.HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN),
                Optional.of(EngineeringQuantity.of(300, EngineeringUnit.WATTS)),
                Optional.of(EngineeringQuantity.of(1_000, EngineeringUnit.WATTS)));
        return new DesktopSlotDefinition(key, HardwareComponentRole.PSU, true, false,
                assignment(key.id(), HardwareSlotKind.CASE_BAY, Optional.empty(), new HardwareClearance(200, 200, 200),
                        Set.of(HardwarePhysicalSpec.MountType.SCREW_MOUNT)), Optional.empty(), Optional.empty(),
                OptionalInt.empty(), Set.of(), Set.of(), Optional.of(electrical));
    }

    private static DesktopSlotDefinition coolingSlot() {
        DesktopSlotKey key = DesktopSlotKey.singleton(DesktopSlotType.COOLING);
        return new DesktopSlotDefinition(key, HardwareComponentRole.COOLING, true, false,
                assignment(key.id(), HardwareSlotKind.COOLING_MOUNT, Optional.of(HardwarePhysicalSpec.SocketType.AM5),
                        new HardwareClearance(200, 200, 200),
                        Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET, HardwarePhysicalSpec.MountType.FAN_MOUNT)),
                Optional.empty(), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.GPIO)), OptionalInt.empty(),
                Set.of(HardwareInterfaceSpec.Capability.CONTROL), Set.of(), Optional.empty());
    }

    private static DesktopSlotDefinition slot(DesktopSlotKey key, HardwareComponentRole role, boolean required,
                                               HardwareSlotAssignment assignment, Set<HardwarePhysicalSpec.FormFactor> formFactors) {
        return new DesktopSlotDefinition(key, role, required, false, assignment, Optional.empty(), Optional.empty(),
                OptionalInt.empty(), Set.of(), formFactors, Optional.empty());
    }

    private static HardwareSlotAssignment assignment(String id, HardwareSlotKind kind,
                                                      Optional<HardwarePhysicalSpec.SocketType> socket,
                                                      HardwareClearance clearance, Set<HardwarePhysicalSpec.MountType> mounts) {
        return new HardwareSlotAssignment(id, kind, 1, true, socket, Optional.ofNullable(clearance), mounts);
    }
}
