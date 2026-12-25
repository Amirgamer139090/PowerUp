package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareCategory;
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
import dev.powerup.hardware.HardwarePeripheralPerformance;
import dev.powerup.hardware.HardwarePlatformPerformance;
import dev.powerup.hardware.HardwarePowerChemistry;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.HardwareSubtype;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

public final class DevicePlatformFixtureModels {
    public static final String LAPTOP_MB_ID = "PU-LAPTOP-MB";
    public static final String LAPTOP_CASE_ID = "PU-LAPTOP-CASE";
    public static final String LAPTOP_BATTERY_ID = "PU-LAPTOP-BATTERY";
    public static final String LAPTOP_CHARGER_ID = "PU-LAPTOP-CHARGER";
    public static final String LAPTOP_DISPLAY_ID = "PU-LAPTOP-DISPLAY";
    public static final String LAPTOP_KEYBOARD_ID = "PU-LAPTOP-KEYBOARD";
    public static final String LAPTOP_TRACKPAD_ID = "PU-LAPTOP-TRACKPAD";
    public static final String LAPTOP_RAM_DDR4_ID = "PU-LAPTOP-RAM-DDR4";
    public static final String LAPTOP_STORAGE_SATA_ID = "PU-LAPTOP-STORAGE-SATA";
    public static final String LAPTOP_BATTERY_LOW_ID = "PU-LAPTOP-BATTERY-LOW";
    public static final String SERVER_MB_ID = "PU-SERVER-MB";
    public static final String SERVER_CASE_ID = "PU-SERVER-CASE";
    public static final String SERVER_CPU_LGA_ID = "PU-SERVER-CPU-LGA";
    public static final String SERVER_RAM_DDR4_ID = "PU-SERVER-RAM-DDR4";
    public static final String SERVER_STORAGE_SATA_ID = "PU-SERVER-STORAGE-SATA";
    public static final String MCU_BOARD_ID = "PU-MCU-BOARD";
    public static final String MCU_CONTROLLER_ID = "PU-MCU-CONTROLLER";
    public static final String MCU_RAM_ID = "PU-MCU-RAM";
    public static final String MCU_FLASH_ID = "PU-MCU-FLASH";
    public static final String MCU_GPIO_DEVICE_ID = "PU-MCU-GPIO-DEVICE";
    public static final String MCU_UART_DEVICE_ID = "PU-MCU-UART-DEVICE";
    public static final String MCU_I2C_DEVICE_ID = "PU-MCU-I2C-DEVICE";
    public static final String MCU_SPI_DEVICE_ID = "PU-MCU-SPI-DEVICE";
    public static final String MCU_CAN_DEVICE_ID = "PU-MCU-CAN-DEVICE";
    public static final String MCU_ADC_DEVICE_ID = "PU-MCU-ADC-DEVICE";
    public static final String MCU_PWM_DEVICE_ID = "PU-MCU-PWM-DEVICE";
    public static final String MCU_VOLTAGE_DEVICE_ID = "PU-MCU-VOLTAGE-DEVICE";
    public static final String MCU_DIRECTION_DEVICE_ID = "PU-MCU-ADC-DIRECTION-INVALID";
    public static final String MCU_CAPABILITY_DEVICE_ID = "PU-MCU-GPIO-CAPABILITY-INVALID";

    private DevicePlatformFixtureModels() {
    }

    public static List<HardwareModel> builtins() {
        List<HardwareModel> models = new ArrayList<>();
        models.add(laptopMotherboard());
        models.add(laptopCase());
        models.add(laptopBattery());
        models.add(laptopBatteryLow());
        models.add(laptopCharger());
        models.add(laptopDisplay());
        models.add(laptopKeyboard());
        models.add(laptopTrackpad());
        models.add(laptopRamDdr4());
        models.add(laptopStorageSata());
        models.add(serverMotherboard());
        models.add(serverCase());
        models.add(serverCpuLga());
        models.add(serverRamDdr4());
        models.add(serverStorageSata());
        models.add(mcuBoard());
        models.add(mcuController());
        models.add(mcuRam());
        models.add(mcuFlash());
        models.add(mcuDevice(MCU_GPIO_DEVICE_ID, HardwareInterfaceSpec.Type.GPIO, HardwareInterfaceSpec.ConnectorType.GPIO_HEADER,
                HardwareInterfaceSpec.Protocol.GPIO, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3));
        models.add(mcuDevice(MCU_UART_DEVICE_ID, HardwareInterfaceSpec.Type.UART, HardwareInterfaceSpec.ConnectorType.UART_HEADER,
                HardwareInterfaceSpec.Protocol.UART, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3));
        models.add(mcuDevice(MCU_I2C_DEVICE_ID, HardwareInterfaceSpec.Type.I2C, HardwareInterfaceSpec.ConnectorType.I2C_HEADER,
                HardwareInterfaceSpec.Protocol.I2C, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3));
        models.add(mcuDevice(MCU_SPI_DEVICE_ID, HardwareInterfaceSpec.Type.SPI, HardwareInterfaceSpec.ConnectorType.SPI_HEADER,
                HardwareInterfaceSpec.Protocol.SPI, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3));
        models.add(mcuDevice(MCU_CAN_DEVICE_ID, HardwareInterfaceSpec.Type.CAN, HardwareInterfaceSpec.ConnectorType.CAN_HEADER,
                HardwareInterfaceSpec.Protocol.CAN, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3));
        models.add(mcuDevice(MCU_ADC_DEVICE_ID, HardwareInterfaceSpec.Type.ADC, HardwareInterfaceSpec.ConnectorType.ADC_PIN,
                HardwareInterfaceSpec.Protocol.ADC, HardwareInterfaceSpec.Direction.OUTPUT, 3.3));
        models.add(mcuDevice(MCU_PWM_DEVICE_ID, HardwareInterfaceSpec.Type.PWM, HardwareInterfaceSpec.ConnectorType.PWM_PIN,
                HardwareInterfaceSpec.Protocol.PWM, HardwareInterfaceSpec.Direction.INPUT, 3.3));
        models.add(mcuDevice(MCU_VOLTAGE_DEVICE_ID, HardwareInterfaceSpec.Type.UART, HardwareInterfaceSpec.ConnectorType.UART_HEADER,
                HardwareInterfaceSpec.Protocol.UART, HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 5.0));
        models.add(mcuDevice(MCU_DIRECTION_DEVICE_ID, HardwareInterfaceSpec.Type.ADC, HardwareInterfaceSpec.ConnectorType.ADC_PIN,
                HardwareInterfaceSpec.Protocol.ADC, HardwareInterfaceSpec.Direction.INPUT, 3.3));
        models.add(mcuDeviceWithCapabilities(MCU_CAPABILITY_DEVICE_ID, HardwareInterfaceSpec.Type.GPIO,
                HardwareInterfaceSpec.ConnectorType.GPIO_HEADER, HardwareInterfaceSpec.Protocol.GPIO,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, 3.3, Set.of(HardwareInterfaceSpec.Capability.POWER)));
        return List.copyOf(models);
    }

    public static void registerBuiltins(HardwareModelRegistry registry) {
        DesktopFixtureModels.registerBuiltins(registry);
        for (HardwareModel model : builtins()) {
            var existing = registry.find(model.key());
            if (existing.isPresent()) {
                if (!existing.orElseThrow().equals(model)) {
                    throw new DevicePlatformException("FIXTURE_MODEL_CONFLICT", "Device platform fixture model conflict");
                }
            } else {
                registry.registerBuiltIn(model);
            }
        }
    }

    public static HardwareModel laptopMotherboard() {
        HardwareModel base = DesktopFixtureModels.motherboard();
        List<HardwareInterfaceSpec> interfaces = new ArrayList<>(base.interfaces());
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.OUTPUT,
                Set.of(HardwareInterfaceSpec.Capability.VIDEO, HardwareInterfaceSpec.Capability.AUDIO)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.AUDIO, HardwareInterfaceSpec.ConnectorType.AUDIO_JACK,
                HardwareInterfaceSpec.Protocol.ANALOG_AUDIO, 1, 1.5, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.AUDIO)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.ETHERNET, HardwareInterfaceSpec.ConnectorType.RJ45,
                HardwareInterfaceSpec.Protocol.GIGABIT_ETHERNET, 1, 1_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.NETWORK)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.WIRELESS, HardwareInterfaceSpec.ConnectorType.WIRELESS,
                HardwareInterfaceSpec.Protocol.WIFI, 1, 100, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.NETWORK)));
        HardwareElectricalSpec electrical = new HardwareElectricalSpec(OptionalDouble.of(12), 20, OptionalDouble.of(5),
                base.electrical().powerConnectors(), OptionalDouble.of(13.2), OptionalDouble.of(10), OptionalDouble.of(30));
        Set<dev.powerup.hardware.HardwareCompatibilityRequirement> requirements = base.compatibilityRequirements().stream()
                .map(requirement -> requirement.type() == dev.powerup.hardware.HardwareCompatibilityRequirement.Type.FORM_FACTOR
                        ? new dev.powerup.hardware.HardwareCompatibilityRequirement(requirement.type(), "LAPTOP_CHASSIS",
                                requirement.minimumVersion(), requirement.maximumVersion())
                        : requirement)
                .collect(java.util.stream.Collectors.toSet());
        return copy(base, LAPTOP_MB_ID, withFormFactor(base.physical(), HardwarePhysicalSpec.FormFactor.LAPTOP_CHASSIS),
                electrical, interfaces, base.performance(), requirements);
    }

    public static HardwareModel laptopCase() {
        return model(LAPTOP_CASE_ID, HardwareCategory.PLATFORM, HardwareSubtype.LAPTOP_CHASSIS, "Laptop chassis",
                physical(HardwarePhysicalSpec.FormFactor.LAPTOP_CHASSIS, 330, 230, 18,
                        Set.of(HardwarePhysicalSpec.MountType.CASE_MOUNT, HardwarePhysicalSpec.MountType.SCREW_MOUNT), Set.of()),
                electrical(OptionalDouble.empty(), 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(), Set.of()),
                List.of(), new HardwarePlatformPerformance(0, 1, 1, 32_000_000_000L, 180));
    }

    public static HardwareModel laptopBattery() {
        return battery(LAPTOP_BATTERY_ID, 60, 80, 12);
    }

    public static HardwareModel laptopBatteryLow() {
        return battery(LAPTOP_BATTERY_LOW_ID, 30, 20, 5);
    }

    public static HardwareModel laptopCharger() {
        return model(LAPTOP_CHARGER_ID, HardwareCategory.POWER, HardwareSubtype.POWER_CONTROLLER, "Laptop USB-C charger",
                physical(HardwarePhysicalSpec.FormFactor.POWER_MODULE, 60, 60, 25, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(12, 0, 13.2, 5, 80, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB4, 1, 40_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.POWER, HardwareInterfaceSpec.Capability.DATA))),
                new HardwarePowerPerformance(OptionalDouble.empty(), 80, HardwarePowerChemistry.PSU));
    }

    public static HardwareModel laptopDisplay() {
        return peripheral(LAPTOP_DISPLAY_ID, HardwareSubtype.MONITOR, "Integrated laptop display",
                new HardwarePeripheralPerformance(1920, 1080, OptionalDouble.of(60), OptionalDouble.of(8),
                        OptionalDouble.empty(), OptionalDouble.empty(), 2),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                        HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.VIDEO, HardwareInterfaceSpec.Capability.AUDIO))), 2);
    }

    public static HardwareModel laptopKeyboard() {
        return peripheral(LAPTOP_KEYBOARD_ID, HardwareSubtype.KEYBOARD, "Integrated laptop keyboard",
                new HardwarePeripheralPerformance(0, 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                        OptionalDouble.empty(), 0),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA))), 1);
    }

    public static HardwareModel laptopTrackpad() {
        return peripheral(LAPTOP_TRACKPAD_ID, HardwareSubtype.MOUSE, "Integrated laptop trackpad",
                new HardwarePeripheralPerformance(0, 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.of(1),
                        OptionalDouble.empty(), 0),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA))), 1);
    }

    public static HardwareModel laptopRamDdr4() {
        return ramDdr4(LAPTOP_RAM_DDR4_ID);
    }

    public static HardwareModel laptopStorageSata() {
        return storageSata(LAPTOP_STORAGE_SATA_ID);
    }

    public static HardwareModel serverMotherboard() {
        HardwareModel base = laptopMotherboard();
        Set<dev.powerup.hardware.HardwareCompatibilityRequirement> requirements = base.compatibilityRequirements().stream()
                .map(requirement -> requirement.type() == dev.powerup.hardware.HardwareCompatibilityRequirement.Type.FORM_FACTOR
                        ? new dev.powerup.hardware.HardwareCompatibilityRequirement(requirement.type(), "RACK_MOUNT",
                                requirement.minimumVersion(), requirement.maximumVersion())
                        : requirement)
                .collect(java.util.stream.Collectors.toSet());
        return copy(base, SERVER_MB_ID, withFormFactor(base.physical(), HardwarePhysicalSpec.FormFactor.RACK_MOUNT),
                base.electrical(), base.interfaces(),
                new HardwarePlatformPerformance(2, 2, 2, 128_000_000_000L, 1_200), requirements);
    }

    public static HardwareModel serverCase() {
        return model(SERVER_CASE_ID, HardwareCategory.PLATFORM, HardwareSubtype.SERVER_CHASSIS_BACKPLANE, "Server rack chassis",
                physical(HardwarePhysicalSpec.FormFactor.RACK_MOUNT, 480, 430, 44,
                        Set.of(HardwarePhysicalSpec.MountType.BACKPLANE, HardwarePhysicalSpec.MountType.SCREW_MOUNT,
                                HardwarePhysicalSpec.MountType.M_2_SLOT, HardwarePhysicalSpec.MountType.SATA), Set.of()),
                electrical(OptionalDouble.empty(), 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(), Set.of()),
                List.of(), new HardwarePlatformPerformance(4, 4, 4, 512_000_000_000L, 1_200));
    }

    public static HardwareModel serverCpuLga() {
        HardwareModel base = HardwareModels.cpu();
        return copy(base, SERVER_CPU_LGA_ID,
                new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, 37.5, 37.5, 3.5, OptionalDouble.of(10), 1_000,
                        Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET), Set.of(HardwarePhysicalSpec.SocketType.LGA1700)),
                base.electrical(), base.interfaces(), base.performance(),
                Set.of(new dev.powerup.hardware.HardwareCompatibilityRequirement(
                        dev.powerup.hardware.HardwareCompatibilityRequirement.Type.SOCKET, "LGA1700", 1, 0)));
    }

    public static HardwareModel serverRamDdr4() {
        return ramDdr4(SERVER_RAM_DDR4_ID);
    }

    public static HardwareModel serverStorageSata() {
        return storageSata(SERVER_STORAGE_SATA_ID);
    }

    public static HardwareModel mcuBoard() {
        return model(MCU_BOARD_ID, HardwareCategory.PLATFORM, HardwareSubtype.MOTHERBOARD, "MCU development board",
                physical(HardwarePhysicalSpec.FormFactor.PERIPHERAL, 80, 60, 16, Set.of(HardwarePhysicalSpec.MountType.USB),
                        Set.of()),
                electrical(5, 0.2, 5.5, 1, 0.5, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.POWER))),
                new HardwarePlatformPerformance(0, 1, 1, 1_000_000, 5));
    }

    public static HardwareModel mcuController() {
        List<HardwareInterfaceSpec> interfaces = new ArrayList<>();
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.GPIO, HardwareInterfaceSpec.ConnectorType.GPIO_HEADER,
                HardwareInterfaceSpec.Protocol.GPIO, 1, 1, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CONTROL)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.UART, HardwareInterfaceSpec.ConnectorType.UART_HEADER,
                HardwareInterfaceSpec.Protocol.UART, 1, 1, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.I2C, HardwareInterfaceSpec.ConnectorType.I2C_HEADER,
                HardwareInterfaceSpec.Protocol.I2C, 1, 1, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.SPI, HardwareInterfaceSpec.ConnectorType.SPI_HEADER,
                HardwareInterfaceSpec.Protocol.SPI, 1, 10, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.CAN, HardwareInterfaceSpec.ConnectorType.CAN_HEADER,
                HardwareInterfaceSpec.Protocol.CAN, 1, 1, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.ADC, HardwareInterfaceSpec.ConnectorType.ADC_PIN,
                HardwareInterfaceSpec.Protocol.ADC, 1, 1, HardwareInterfaceSpec.Direction.INPUT,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.PWM, HardwareInterfaceSpec.ConnectorType.PWM_PIN,
                HardwareInterfaceSpec.Protocol.PWM, 1, 1, HardwareInterfaceSpec.Direction.OUTPUT,
                Set.of(HardwareInterfaceSpec.Capability.CONTROL)));
        return model(MCU_CONTROLLER_ID, HardwareCategory.PROCESSING, HardwareSubtype.MICROCONTROLLER, "32-bit microcontroller",
                physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, 10, 10, 2, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(3.3, 0.1, 3.6, 1, 0.2, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)), interfaces,
                new HardwareProcessingPerformance(1, 1, 48, OptionalDouble.empty(), 0, OptionalDouble.empty(), OptionalDouble.empty()));
    }

    public static HardwareModel mcuRam() {
        return model(MCU_RAM_ID, HardwareCategory.MEMORY, HardwareSubtype.SPECIALIZED_MEMORY, "MCU SRAM",
                physical(HardwarePhysicalSpec.FormFactor.MEMORY_MODULE, 5, 5, 1, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(3.3, 0.02, 3.6, 1, 0.05, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)), List.of(),
                new HardwareMemoryPerformance(262_144, 48, OptionalDouble.empty(), HardwareMemoryTechnology.SPECIALIZED));
    }

    public static HardwareModel mcuFlash() {
        return model(MCU_FLASH_ID, HardwareCategory.STORAGE, HardwareSubtype.FUTURE_STORAGE, "MCU flash",
                physical(HardwarePhysicalSpec.FormFactor.STORAGE_MODULE, 8, 8, 1, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(3.3, 0.02, 3.6, 1, 0.05, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.SPI, HardwareInterfaceSpec.ConnectorType.SPI_HEADER,
                        HardwareInterfaceSpec.Protocol.SPI, 1, 10, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE))),
                new HardwareStoragePerformance(1_048_576, 10, 10, OptionalDouble.empty(), 1));
    }

    private static HardwareModel mcuDevice(String id, HardwareInterfaceSpec.Type type,
                                             HardwareInterfaceSpec.ConnectorType connector, HardwareInterfaceSpec.Protocol protocol,
                                             HardwareInterfaceSpec.Direction direction, double voltage) {
        return mcuDeviceWithCapabilities(id, type, connector, protocol, direction, voltage,
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CONTROL));
    }

    private static HardwareModel mcuDeviceWithCapabilities(String id, HardwareInterfaceSpec.Type type,
                                                            HardwareInterfaceSpec.ConnectorType connector,
                                                            HardwareInterfaceSpec.Protocol protocol,
                                                            HardwareInterfaceSpec.Direction direction, double voltage,
                                                            Set<HardwareInterfaceSpec.Capability> capabilities) {
        return model(id, HardwareCategory.PERIPHERAL, HardwareSubtype.OTHER_PERIPHERAL, id,
                physical(HardwarePhysicalSpec.FormFactor.PERIPHERAL, 20, 20, 5, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(voltage, 0.05, voltage + 0.5, 1, 0.1, Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)),
                List.of(interfaceSpec(type, connector, protocol, 1, 1, direction, capabilities)),
                new HardwarePeripheralPerformance(0, 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                        OptionalDouble.empty(), 0));
    }

    private static HardwareModel battery(String id, double capacity, double output, double voltage) {
        return model(id, HardwareCategory.POWER, HardwareSubtype.BATTERY, id,
                physical(HardwarePhysicalSpec.FormFactor.POWER_MODULE, 100, 60, 10, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(voltage, 0, voltage + 1, 5, output, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)), List.of(),
                new HardwarePowerPerformance(OptionalDouble.of(capacity), output, HardwarePowerChemistry.LITHIUM_POLYMER));
    }

    private static HardwareModel ramDdr4(String id) {
        HardwareModel base = HardwareModels.ram();
        return copy(base, id, base.physical(),
                new HardwareElectricalSpec(OptionalDouble.of(1.1), 5, OptionalDouble.empty(),
                        Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), OptionalDouble.of(1.2),
                        OptionalDouble.empty(), OptionalDouble.of(10)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.DIMM, HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR,
                        HardwareInterfaceSpec.Protocol.DDR4, 1, 34_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CLOCK))),
                new HardwareMemoryPerformance(16L * 1024 * 1024 * 1024, 3_200, OptionalDouble.of(40), HardwareMemoryTechnology.DDR4),
                Set.of(new dev.powerup.hardware.HardwareCompatibilityRequirement(
                        dev.powerup.hardware.HardwareCompatibilityRequirement.Type.PROTOCOL, "DDR4", 1, 0)));
    }

    private static HardwareModel storageSata(String id) {
        return model(id, HardwareCategory.STORAGE, HardwareSubtype.SATA_SSD, id,
                physical(HardwarePhysicalSpec.FormFactor.STORAGE_MODULE, 100, 70, 7, Set.of(HardwarePhysicalSpec.MountType.SATA),
                        Set.of(HardwarePhysicalSpec.SocketType.SATA)),
                electrical(5, 5, 5.25, 2, 10, Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER)),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.SATA, HardwareInterfaceSpec.ConnectorType.SATA_CONNECTOR,
                        HardwareInterfaceSpec.Protocol.SATA_3_0, 1, 6_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE))),
                new HardwareStoragePerformance(1_000_000_000_000L, 550, 520, OptionalDouble.of(100), 1));
    }

    private static HardwareModel peripheral(String id, HardwareSubtype subtype, String name,
                                             HardwarePeripheralPerformance performance, List<HardwareInterfaceSpec> interfaces,
                                             double power) {
        return model(id, HardwareCategory.PERIPHERAL, subtype, name,
                physical(HardwarePhysicalSpec.FormFactor.PERIPHERAL, 100, 100, 10, Set.of(HardwarePhysicalSpec.MountType.USB), Set.of()),
                electrical(5, power, 5.5, 1, Math.max(power, 1), Set.of(HardwareElectricalSpec.PowerConnectorType.USB_C_PD)), interfaces,
                performance);
    }

    private static HardwareModel copy(HardwareModel source, String id, HardwarePhysicalSpec physical,
                                      HardwareElectricalSpec electrical, List<HardwareInterfaceSpec> interfaces,
                                      dev.powerup.hardware.HardwarePerformanceSpec performance,
                                      Set<dev.powerup.hardware.HardwareCompatibilityRequirement> requirements) {
        return new HardwareModel(new HardwareModelKey(id, 1), source.category(), source.subtype(), source.modelName(), source.manufacturer(),
                physical, electrical, interfaces, performance, requirements, source.requiredTechnologies(),
                new HardwareModelProvenance("device-platform:fixtures", "TheAGX", "docs/device-platforms.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    private static HardwareModel model(String id, HardwareCategory category, HardwareSubtype subtype, String name,
                                       HardwarePhysicalSpec physical, HardwareElectricalSpec electrical,
                                       List<HardwareInterfaceSpec> interfaces,
                                       dev.powerup.hardware.HardwarePerformanceSpec performance) {
        return new HardwareModel(new HardwareModelKey(id, 1), category, subtype, name, "Power Up! Device Platform Fixtures", physical,
                electrical, interfaces, performance, Set.of(), Set.of(HardwareTechnology.PCB_MULTILAYER),
                new HardwareModelProvenance("device-platform:fixtures", "TheAGX", "docs/device-platforms.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    private static HardwarePhysicalSpec withFormFactor(HardwarePhysicalSpec source, HardwarePhysicalSpec.FormFactor formFactor) {
        return new HardwarePhysicalSpec(formFactor, source.widthMillimeters(), source.heightMillimeters(), source.depthMillimeters(),
                source.weightGrams(), source.conditionLimit(), source.mountingRequirements(), source.socketRequirements());
    }

    private static HardwarePhysicalSpec physical(HardwarePhysicalSpec.FormFactor formFactor, double width, double height, double depth,
                                                  Set<HardwarePhysicalSpec.MountType> mounts, Set<HardwarePhysicalSpec.SocketType> sockets) {
        return new HardwarePhysicalSpec(formFactor, width, height, depth, OptionalDouble.of(250), 1_000, mounts, sockets);
    }

    private static HardwareElectricalSpec electrical(OptionalDouble voltage, double power, OptionalDouble maximumVoltage,
                                                      OptionalDouble maximumCurrent, OptionalDouble maximumPower,
                                                      Set<HardwareElectricalSpec.PowerConnectorType> connectors) {
        return new HardwareElectricalSpec(voltage, power, OptionalDouble.of(1), connectors, maximumVoltage, maximumCurrent,
                maximumPower);
    }

    private static HardwareElectricalSpec electrical(double voltage, double power, double maximumVoltage, double maximumCurrent,
                                                      double maximumPower, Set<HardwareElectricalSpec.PowerConnectorType> connectors) {
        return new HardwareElectricalSpec(OptionalDouble.of(voltage), power, OptionalDouble.of(1), connectors,
                OptionalDouble.of(maximumVoltage), OptionalDouble.of(maximumCurrent), OptionalDouble.of(maximumPower));
    }

    private static HardwareInterfaceSpec interfaceSpec(HardwareInterfaceSpec.Type type,
                                                        HardwareInterfaceSpec.ConnectorType connector,
                                                        HardwareInterfaceSpec.Protocol protocol, int version, double bandwidth,
                                                        HardwareInterfaceSpec.Direction direction,
                                                        Set<HardwareInterfaceSpec.Capability> capabilities) {
        return new HardwareInterfaceSpec(type, connector, protocol, version, OptionalDouble.of(bandwidth), direction, capabilities);
    }
}
