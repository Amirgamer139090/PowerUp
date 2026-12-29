package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareClearance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareFirmwareCapability;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.HardwareSlotAssignment;
import dev.powerup.hardware.HardwareSlotKind;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.desktop.DesktopElectricalRequirements;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPlatformOrigin;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopSlotDefinition;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

public final class DevicePlatforms {
    public static final DesktopPlatformKey LAPTOP_KEY = new DesktopPlatformKey("PU-LAPTOP-01", 1);
    public static final DesktopPlatformKey LAPTOP_LOW_POWER_KEY = new DesktopPlatformKey("PU-LAPTOP-LOW-POWER", 1);
    public static final DesktopPlatformKey LAPTOP_THERMAL_KEY = new DesktopPlatformKey("PU-LAPTOP-THERMAL", 1);
    public static final DesktopPlatformKey LAPTOP_BATTERY_KEY = new DesktopPlatformKey("PU-LAPTOP-BATTERY-INVALID", 1);
    public static final DesktopPlatformKey LAPTOP_FIRMWARE_KEY = new DesktopPlatformKey("PU-LAPTOP-FIRMWARE-UNKNOWN", 1);
    public static final DesktopPlatformKey SERVER_KEY = new DesktopPlatformKey("PU-SERVER-01", 1);
    public static final DesktopPlatformKey SERVER_LOW_POWER_KEY = new DesktopPlatformKey("PU-SERVER-LOW-POWER", 1);
    public static final DesktopPlatformKey SERVER_THERMAL_KEY = new DesktopPlatformKey("PU-SERVER-THERMAL", 1);
    public static final DesktopPlatformKey MCU_KEY = new DesktopPlatformKey("PU-MCU-01", 1);
    public static final DesktopPlatformKey MCU_FIRMWARE_KEY = new DesktopPlatformKey("PU-MCU-FIRMWARE-UNKNOWN", 1);
    public static final DesktopPlatformKey EMBEDDED_KEY = new DesktopPlatformKey("PU-EMBEDDED-01", 1);
    public static final DesktopPlatformKey EMBEDDED_INVALID_KEY = new DesktopPlatformKey("PU-EMBEDDED-INVALID", 1);

    private DevicePlatforms() {
    }

    public static List<DesktopPlatformDefinition> builtins() {
        return List.of(laptop(), laptopLowPower(), laptopThermal(), laptopBatteryInvalid(), laptopFirmwareUnknown(),
                server(), serverLowPower(), serverThermal(), microcontroller(), microcontrollerFirmwareUnknown(),
                embedded(), embeddedInvalid());
    }

    public static void registerBuiltins(DesktopPlatformCatalog catalog) {
        for (DesktopPlatformDefinition definition : builtins()) {
            var existing = catalog.find(definition.key());
            if (existing.isPresent()) {
                if (!existing.orElseThrow().equals(definition)) {
                    throw new DevicePlatformException("FIXTURE_PLATFORM_CONFLICT", "Device platform fixture conflict");
                }
            } else {
                catalog.registerBuiltIn(definition);
            }
        }
    }

    public static DesktopPlatformDefinition laptop() {
        return laptopDefinition(LAPTOP_KEY, DevicePlatformFixtureModels.LAPTOP_BATTERY_ID, 180, 200, false);
    }

    public static DesktopPlatformDefinition laptopLowPower() {
        return laptopDefinition(LAPTOP_LOW_POWER_KEY, DevicePlatformFixtureModels.LAPTOP_BATTERY_ID, 10, 200, false);
    }

    public static DesktopPlatformDefinition laptopThermal() {
        return laptopDefinition(LAPTOP_THERMAL_KEY, DevicePlatformFixtureModels.LAPTOP_BATTERY_ID, 180, 1, false);
    }

    public static DesktopPlatformDefinition laptopBatteryInvalid() {
        return laptopDefinition(LAPTOP_BATTERY_KEY, DevicePlatformFixtureModels.LAPTOP_BATTERY_LOW_ID, 180, 200, false);
    }

    public static DesktopPlatformDefinition laptopFirmwareUnknown() {
        return laptopDefinition(LAPTOP_FIRMWARE_KEY, DevicePlatformFixtureModels.LAPTOP_BATTERY_ID, 180, 200, true);
    }

    private static DesktopPlatformDefinition laptopDefinition(DesktopPlatformKey key, String batteryId, double maxInput,
                                                               double cooling, boolean unknownFirmware) {
        HardwareModel motherboard = DevicePlatformFixtureModels.laptopMotherboard();
        List<DesktopSlotDefinition> slots = new ArrayList<>();
        slots.add(slot(DesktopSlotType.CASE, 0, HardwareComponentRole.CASE, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(HardwarePhysicalSpec.FormFactor.LAPTOP_CHASSIS), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.MOTHERBOARD, 0, HardwareComponentRole.MOTHERBOARD, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(HardwarePhysicalSpec.FormFactor.LAPTOP_CHASSIS), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.CPU, 0, HardwareComponentRole.CPU, true, HardwareSlotKind.CPU_SOCKET,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.MEMORY, 0, HardwareComponentRole.MEMORY, true, HardwareSlotKind.MEMORY_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.DIMM), Set.of(),
                Optional.of(Set.of(HardwareMemoryTechnology.DDR5)), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.DDR5)), false));
        slots.add(slot(DesktopSlotType.STORAGE, 0, HardwareComponentRole.STORAGE, true, HardwareSlotKind.STORAGE_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.M_2_M_KEY), Set.of(), Optional.empty(),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_1_4, HardwareInterfaceSpec.Protocol.NVME_2_0)), true));
        slots.add(slot(DesktopSlotType.BATTERY, 0, HardwareComponentRole.BATTERY, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.CHARGER, 0, HardwareComponentRole.POWER_CONTROLLER, true, HardwareSlotKind.POWER_CONNECTOR,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.DISPLAY, 0, HardwareComponentRole.PERIPHERAL, true, HardwareSlotKind.CUSTOM,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.INPUT, 0, HardwareComponentRole.PERIPHERAL, true, HardwareSlotKind.CUSTOM,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.INPUT, 1, HardwareComponentRole.PERIPHERAL, true, HardwareSlotKind.CUSTOM,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.COOLING, 0, HardwareComponentRole.COOLING, true, HardwareSlotKind.COOLING_MOUNT,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        List<IntegratedComponentDefinition> integrated = new ArrayList<>();
        integrated.add(integrated(slots, DesktopSlotType.CASE, 0, DevicePlatformFixtureModels.LAPTOP_CASE_ID,
                HardwareComponentRole.CASE));
        integrated.add(integrated(slots, DesktopSlotType.MOTHERBOARD, 0, DevicePlatformFixtureModels.LAPTOP_MB_ID,
                HardwareComponentRole.MOTHERBOARD));
        integrated.add(integrated(slots, DesktopSlotType.CPU, 0, HardwareModels.cpu().modelId(), HardwareComponentRole.CPU));
        integrated.add(integrated(slots, DesktopSlotType.BATTERY, 0, batteryId, HardwareComponentRole.BATTERY));
        integrated.add(integrated(slots, DesktopSlotType.CHARGER, 0, DevicePlatformFixtureModels.LAPTOP_CHARGER_ID,
                HardwareComponentRole.POWER_CONTROLLER));
        integrated.add(integrated(slots, DesktopSlotType.DISPLAY, 0, DevicePlatformFixtureModels.LAPTOP_DISPLAY_ID,
                HardwareComponentRole.PERIPHERAL));
        integrated.add(integrated(slots, DesktopSlotType.INPUT, 0, DevicePlatformFixtureModels.LAPTOP_KEYBOARD_ID,
                HardwareComponentRole.PERIPHERAL));
        integrated.add(integrated(slots, DesktopSlotType.INPUT, 1, DevicePlatformFixtureModels.LAPTOP_TRACKPAD_ID,
                HardwareComponentRole.PERIPHERAL));
        integrated.add(integrated(slots, DesktopSlotType.COOLING, 0, DesktopFixtureModels.COOLER_ID, HardwareComponentRole.COOLING));
        List<PlatformPortDefinition> ports = new ArrayList<>();
        DesktopSlotKey motherboardSlot = DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD);
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.USB,
                HardwareInterfaceSpec.ConnectorType.USB_A, HardwareInterfaceSpec.Protocol.USB_3_2));
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.DISPLAY,
                HardwareInterfaceSpec.ConnectorType.HDMI, HardwareInterfaceSpec.Protocol.HDMI_2_1));
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.AUDIO,
                HardwareInterfaceSpec.ConnectorType.AUDIO_JACK, HardwareInterfaceSpec.Protocol.ANALOG_AUDIO));
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.ETHERNET,
                HardwareInterfaceSpec.ConnectorType.RJ45, HardwareInterfaceSpec.Protocol.GIGABIT_ETHERNET));
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.WIRELESS,
                HardwareInterfaceSpec.ConnectorType.WIRELESS, HardwareInterfaceSpec.Protocol.WIFI));
        ports.add(integratedPort(DevicePlatformFixtureModels.laptopDisplay(), DesktopSlotKey.singleton(DesktopSlotType.DISPLAY),
                HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI, HardwareInterfaceSpec.Protocol.HDMI_2_1));
        ports.add(integratedPort(DevicePlatformFixtureModels.laptopKeyboard(), DesktopSlotKey.of(DesktopSlotType.INPUT, 0),
                HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A, HardwareInterfaceSpec.Protocol.USB_3_2));
        ports.add(integratedPort(DevicePlatformFixtureModels.laptopTrackpad(), DesktopSlotKey.of(DesktopSlotType.INPUT, 1),
                HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A, HardwareInterfaceSpec.Protocol.USB_3_2));
        DevicePlatformMetadata metadata = new DevicePlatformMetadata(PlatformFamily.LAPTOP, integrated, ports, List.of(),
                new PlatformPowerSpec(OptionalDouble.of(12), OptionalDouble.of(maxInput), OptionalDouble.of(60),
                        OptionalDouble.of(Math.min(45, maxInput)), 0, 0),
                new PlatformThermalSpec(OptionalDouble.of(5), OptionalDouble.of(180), OptionalDouble.of(cooling), OptionalDouble.empty()),
                Set.of(PlatformCapability.INTEGRATED_DISPLAY, PlatformCapability.INTEGRATED_KEYBOARD,
                        PlatformCapability.INTEGRATED_TRACKPAD, PlatformCapability.BATTERY, PlatformCapability.CHARGER));
        return definition(key, "Illustrative Laptop", slots, context(key, unknownFirmware), motherboard.key(),
                new HardwareModelKey(DevicePlatformFixtureModels.LAPTOP_CASE_ID, 1), metadata);
    }

    public static DesktopPlatformDefinition server() {
        return serverDefinition(SERVER_KEY, 1_200, 600);
    }

    public static DesktopPlatformDefinition serverLowPower() {
        return serverDefinition(SERVER_LOW_POWER_KEY, 50, 600);
    }

    public static DesktopPlatformDefinition serverThermal() {
        return serverDefinition(SERVER_THERMAL_KEY, 1_200, 1);
    }

    private static DesktopPlatformDefinition serverDefinition(DesktopPlatformKey key, double maxInput, double cooling) {
        HardwareModel motherboard = DevicePlatformFixtureModels.serverMotherboard();
        List<DesktopSlotDefinition> slots = new ArrayList<>();
        slots.add(slot(DesktopSlotType.RACK, 0, HardwareComponentRole.CASE, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(HardwarePhysicalSpec.FormFactor.RACK_MOUNT), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.MOTHERBOARD, 0, HardwareComponentRole.MOTHERBOARD, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(HardwarePhysicalSpec.FormFactor.RACK_MOUNT), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.CPU, 0, HardwareComponentRole.CPU, true, HardwareSlotKind.CPU_SOCKET,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.CPU, 1, HardwareComponentRole.CPU, false, HardwareSlotKind.CPU_SOCKET,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.MEMORY, 0, HardwareComponentRole.MEMORY, true, HardwareSlotKind.MEMORY_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.DIMM), Set.of(), Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.DDR5)), false));
        slots.add(slot(DesktopSlotType.MEMORY, 1, HardwareComponentRole.MEMORY, false, HardwareSlotKind.MEMORY_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.DIMM), Set.of(), Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.DDR5)), false));
        slots.add(slot(DesktopSlotType.STORAGE, 0, HardwareComponentRole.STORAGE, true, HardwareSlotKind.STORAGE_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.M_2_M_KEY), Set.of(), Optional.empty(),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_1_4, HardwareInterfaceSpec.Protocol.NVME_2_0,
                        HardwareInterfaceSpec.Protocol.SATA_3_0)), true));
        slots.add(slot(DesktopSlotType.STORAGE, 1, HardwareComponentRole.STORAGE, false, HardwareSlotKind.STORAGE_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.SATA), Set.of(), Optional.empty(),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.SATA_3_0)), false));
        slots.add(slot(DesktopSlotType.EXPANSION, 0, HardwareComponentRole.EXPANSION, false, HardwareSlotKind.EXPANSION_SLOT,
                Optional.of(HardwarePhysicalSpec.SocketType.PCI_E), Set.of(), Optional.empty(),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.PCIE_4_0, HardwareInterfaceSpec.Protocol.PCIE_5_0,
                        HardwareInterfaceSpec.Protocol.PCIE_6_0)), false));
        slots.add(slot(DesktopSlotType.PSU, 0, HardwareComponentRole.PSU, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.PSU, 1, HardwareComponentRole.PSU, false, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.COOLING, 0, HardwareComponentRole.COOLING, true, HardwareSlotKind.COOLING_MOUNT,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.COOLING, 1, HardwareComponentRole.COOLING, false, HardwareSlotKind.COOLING_MOUNT,
                Optional.of(HardwarePhysicalSpec.SocketType.AM5), Set.of(), Optional.empty(), Optional.empty(), false));
        List<IntegratedComponentDefinition> integrated = new ArrayList<>();
        integrated.add(integrated(slots, DesktopSlotType.RACK, 0, DevicePlatformFixtureModels.SERVER_CASE_ID,
                HardwareComponentRole.CASE));
        integrated.add(integrated(slots, DesktopSlotType.MOTHERBOARD, 0, DevicePlatformFixtureModels.SERVER_MB_ID,
                HardwareComponentRole.MOTHERBOARD));
        List<PlatformPortDefinition> ports = new ArrayList<>();
        DesktopSlotKey motherboardSlot = DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD);
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.ETHERNET,
                HardwareInterfaceSpec.ConnectorType.RJ45, HardwareInterfaceSpec.Protocol.GIGABIT_ETHERNET));
        ports.add(externalPort(motherboard, motherboardSlot, HardwareInterfaceSpec.Type.USB,
                HardwareInterfaceSpec.ConnectorType.USB_A, HardwareInterfaceSpec.Protocol.USB_3_2));
        DevicePlatformMetadata metadata = new DevicePlatformMetadata(PlatformFamily.SERVER, integrated, ports, List.of(),
                new PlatformPowerSpec(OptionalDouble.of(12), OptionalDouble.of(maxInput), OptionalDouble.empty(), OptionalDouble.empty(),
                        1, 2),
                new PlatformThermalSpec(OptionalDouble.of(20), OptionalDouble.of(500), OptionalDouble.of(cooling), OptionalDouble.empty()),
                Set.of(PlatformCapability.MULTI_SOCKET, PlatformCapability.REDUNDANT_PSU, PlatformCapability.HOT_SWAP_STORAGE,
                        PlatformCapability.NETWORK));
        return definition(key, "Illustrative Rack Server", slots, context(key, false), motherboard.key(),
                new HardwareModelKey(DevicePlatformFixtureModels.SERVER_CASE_ID, 1), metadata);
    }

    public static DesktopPlatformDefinition microcontroller() {
        return microcontrollerDefinition(MCU_KEY, false, false);
    }

    public static DesktopPlatformDefinition microcontrollerFirmwareUnknown() {
        return microcontrollerDefinition(MCU_FIRMWARE_KEY, true, false);
    }

    public static DesktopPlatformDefinition embedded() {
        return microcontrollerDefinition(EMBEDDED_KEY, false, true);
    }

    public static DesktopPlatformDefinition embeddedInvalid() {
        return microcontrollerDefinition(EMBEDDED_INVALID_KEY, false, true, true);
    }

    private static DesktopPlatformDefinition microcontrollerDefinition(DesktopPlatformKey key, boolean unknownFirmware,
                                                                        boolean embedded) {
        return microcontrollerDefinition(key, unknownFirmware, embedded, false);
    }

    private static DesktopPlatformDefinition microcontrollerDefinition(DesktopPlatformKey key, boolean unknownFirmware,
                                                                        boolean embedded, boolean invalidVoltage) {
        HardwareModel controller = DevicePlatformFixtureModels.mcuController();
        List<DesktopSlotDefinition> slots = new ArrayList<>();
        slots.add(slot(DesktopSlotType.MOTHERBOARD, 0, HardwareComponentRole.MOTHERBOARD, true, HardwareSlotKind.CASE_BAY,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.INTEGRATED, 0, HardwareComponentRole.CONTROLLER, true, HardwareSlotKind.CUSTOM,
                Optional.empty(), Set.of(), Optional.empty(), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.MEMORY, 0, HardwareComponentRole.MEMORY, true, HardwareSlotKind.MEMORY_SLOT,
                Optional.empty(), Set.of(), Optional.of(Set.of(HardwareMemoryTechnology.SPECIALIZED)), Optional.empty(), false));
        slots.add(slot(DesktopSlotType.STORAGE, 0, HardwareComponentRole.STORAGE, true, HardwareSlotKind.STORAGE_SLOT,
                Optional.empty(), Set.of(), Optional.empty(), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.SPI)), false));
        List<IntegratedComponentDefinition> integrated = new ArrayList<>();
        integrated.add(integrated(slots, DesktopSlotType.MOTHERBOARD, 0, DevicePlatformFixtureModels.MCU_BOARD_ID,
                HardwareComponentRole.MOTHERBOARD));
        integrated.add(integrated(slots, DesktopSlotType.INTEGRATED, 0, DevicePlatformFixtureModels.MCU_CONTROLLER_ID,
                HardwareComponentRole.CONTROLLER));
        integrated.add(integrated(slots, DesktopSlotType.MEMORY, 0, DevicePlatformFixtureModels.MCU_RAM_ID,
                HardwareComponentRole.MEMORY));
        integrated.add(integrated(slots, DesktopSlotType.STORAGE, 0, DevicePlatformFixtureModels.MCU_FLASH_ID,
                HardwareComponentRole.STORAGE));
        List<DevicePinDefinition> pins = new ArrayList<>();
        List<PlatformPortDefinition> ports = new ArrayList<>();
        DesktopSlotKey controllerSlot = DesktopSlotKey.singleton(DesktopSlotType.INTEGRATED);
        addPin(controller, controllerSlot, pins, ports, "gpio-0", PinType.GPIO, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                HardwareInterfaceSpec.Protocol.GPIO, 3.3, Set.of(PinCapability.DIGITAL_INPUT, PinCapability.DIGITAL_OUTPUT), false);
        addPin(controller, controllerSlot, pins, ports, "uart-0", PinType.UART_TX, HardwareInterfaceSpec.Direction.OUTPUT,
                HardwareInterfaceSpec.Protocol.UART, invalidVoltage ? 5.0 : 3.3, Set.of(PinCapability.DIGITAL_OUTPUT), true);
        addPin(controller, controllerSlot, pins, ports, "i2c-0", PinType.I2C_SDA, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                HardwareInterfaceSpec.Protocol.I2C, 3.3, Set.of(PinCapability.DIGITAL_INPUT, PinCapability.DIGITAL_OUTPUT), false);
        addPin(controller, controllerSlot, pins, ports, "spi-0", PinType.SPI_MOSI, HardwareInterfaceSpec.Direction.OUTPUT,
                HardwareInterfaceSpec.Protocol.SPI, 3.3, Set.of(PinCapability.DIGITAL_OUTPUT), true);
        addPin(controller, controllerSlot, pins, ports, "can-0", PinType.CAN_TX, HardwareInterfaceSpec.Direction.OUTPUT,
                HardwareInterfaceSpec.Protocol.CAN, 3.3, Set.of(PinCapability.DIGITAL_OUTPUT), true);
        addPin(controller, controllerSlot, pins, ports, "adc-0", PinType.ADC, HardwareInterfaceSpec.Direction.INPUT,
                HardwareInterfaceSpec.Protocol.ADC, 3.3, Set.of(PinCapability.ANALOG_INPUT), true);
        addPin(controller, controllerSlot, pins, ports, "pwm-0", PinType.PWM, HardwareInterfaceSpec.Direction.OUTPUT,
                HardwareInterfaceSpec.Protocol.PWM, 3.3, Set.of(PinCapability.PWM_OUTPUT), true);
        DevicePlatformMetadata metadata = new DevicePlatformMetadata(embedded ? PlatformFamily.EMBEDDED : PlatformFamily.MICROCONTROLLER,
                integrated, ports, pins, new PlatformPowerSpec(OptionalDouble.of(5), OptionalDouble.of(5), OptionalDouble.empty(),
                        OptionalDouble.empty(), 0, 0),
                new PlatformThermalSpec(OptionalDouble.of(0.1), OptionalDouble.of(2), OptionalDouble.of(3), OptionalDouble.empty()),
                Set.of(PlatformCapability.GPIO, PlatformCapability.UART, PlatformCapability.I2C, PlatformCapability.SPI,
                        PlatformCapability.CAN, PlatformCapability.ADC, PlatformCapability.PWM));
        return definition(key, embedded ? "Illustrative Embedded Device" : "Illustrative Microcontroller", slots,
                context(key, unknownFirmware), new HardwareModelKey(DevicePlatformFixtureModels.MCU_BOARD_ID, 1),
                new HardwareModelKey(DevicePlatformFixtureModels.MCU_BOARD_ID, 1), metadata);
    }

    private static void addPin(HardwareModel controller, DesktopSlotKey slot, List<DevicePinDefinition> pins,
                               List<PlatformPortDefinition> ports, String id, PinType type,
                               HardwareInterfaceSpec.Direction direction, HardwareInterfaceSpec.Protocol protocol, double voltage,
                               Set<PinCapability> capabilities, boolean exclusive) {
        DevicePinKey key = new DevicePinKey(id);
        pins.add(new DevicePinDefinition(key, type, direction, OptionalDouble.of(voltage), Set.of(protocol), capabilities, exclusive));
        var profile = DesktopPorts.dataPorts(controller).stream()
                .filter(candidate -> candidate.specification().protocol() == protocol).findFirst().orElseThrow();
        ports.add(new PlatformPortDefinition(slot, 0, profile, PlatformPortDefinition.PortScope.EXTERNAL, 1, exclusive,
                Optional.of(key)));
    }

    private static DesktopPlatformDefinition definition(DesktopPlatformKey key, String name, List<DesktopSlotDefinition> slots,
                                                         HardwarePlatformContext context, HardwareModelKey motherboard,
                                                         HardwareModelKey caseModel, DevicePlatformMetadata metadata) {
        return new DesktopPlatformDefinition(key, name, "Power Up! Device Platform Fixtures", slots, context,
                DesktopPlatformOrigin.BUILT_IN, false, Optional.of(motherboard), Optional.of(caseModel), Optional.of(metadata));
    }

    private static HardwarePlatformContext context(DesktopPlatformKey key, boolean unknown) {
        if (unknown) {
            return HardwarePlatformContext.unknown(key.platformId());
        }
        return new HardwarePlatformContext(key.platformId(), Optional.of("X86_64"), OptionalInt.of(1),
                Optional.of(Set.of(new HardwareFirmwareCapability("PLATFORM_FIRMWARE", 1),
                        new HardwareFirmwareCapability("CPU_FIRMWARE_1", 1), new HardwareFirmwareCapability("NVME_FIRMWARE_1", 1),
                        new HardwareFirmwareCapability("MCU_FIRMWARE_1", 1))),
                Optional.of(Set.of(HardwareMemoryTechnology.DDR5, HardwareMemoryTechnology.SPECIALIZED)),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_1_4, HardwareInterfaceSpec.Protocol.NVME_2_0,
                        HardwareInterfaceSpec.Protocol.SATA_3_0, HardwareInterfaceSpec.Protocol.SPI)),
                Optional.of(false), Optional.of(true));
    }

    private static IntegratedComponentDefinition integrated(List<DesktopSlotDefinition> slots, DesktopSlotType type, int index,
                                                             String modelId, HardwareComponentRole role) {
        DesktopSlotKey key = DesktopSlotKey.of(type, index);
        if (slots.stream().noneMatch(slot -> slot.key().equals(key))) {
            throw new IllegalArgumentException("Missing fixture slot " + key.id());
        }
        return new IntegratedComponentDefinition(key, 0, new HardwareModelKey(modelId, 1), role, true);
    }

    private static PlatformPortDefinition externalPort(HardwareModel model, DesktopSlotKey slot,
                                                        HardwareInterfaceSpec.Type type, HardwareInterfaceSpec.ConnectorType connector,
                                                        HardwareInterfaceSpec.Protocol protocol) {
        return PlatformPortDefinition.external(slot, 0, port(model, type, connector, protocol));
    }

    private static PlatformPortDefinition integratedPort(HardwareModel model, DesktopSlotKey slot,
                                                          HardwareInterfaceSpec.Type type, HardwareInterfaceSpec.ConnectorType connector,
                                                          HardwareInterfaceSpec.Protocol protocol) {
        return new PlatformPortDefinition(slot, 0, port(model, type, connector, protocol),
                PlatformPortDefinition.PortScope.INTEGRATED_PERIPHERAL, 1, true, Optional.empty());
    }

    private static dev.powerup.hardware.HardwarePortProfile port(HardwareModel model, HardwareInterfaceSpec.Type type,
                                                                  HardwareInterfaceSpec.ConnectorType connector,
                                                                  HardwareInterfaceSpec.Protocol protocol) {
        return DesktopPorts.dataPorts(model).stream().filter(candidate -> candidate.specification().type() == type
                && candidate.specification().connectorType() == connector && candidate.specification().protocol() == protocol)
                .findFirst().orElseThrow();
    }

    private static DesktopSlotDefinition slot(DesktopSlotType type, int index, HardwareComponentRole role, boolean required,
                                               HardwareSlotKind kind, Optional<HardwarePhysicalSpec.SocketType> socket,
                                               Set<HardwarePhysicalSpec.FormFactor> formFactors,
                                               Optional<Set<HardwareMemoryTechnology>> memory,
                                               Optional<Set<HardwareInterfaceSpec.Protocol>> protocols, boolean boot) {
        DesktopSlotKey key = DesktopSlotKey.of(type, index);
        HardwareSlotAssignment assignment = new HardwareSlotAssignment(key.id(), kind, 1, true, socket,
                Optional.of(new HardwareClearance(1_000, 1_000, 1_000)), Set.of());
        return new DesktopSlotDefinition(key, role, required, boot, assignment, memory, protocols, OptionalInt.empty(), Set.of(),
                formFactors, Optional.<DesktopElectricalRequirements>empty());
    }
}
