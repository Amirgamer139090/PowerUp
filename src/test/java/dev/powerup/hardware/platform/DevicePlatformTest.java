package dev.powerup.hardware.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareComponentInstanceState;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComputerCodec;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopLimits;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopSlotDefinition;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.desktop.DevicePlatformDefinitionCodec;
import dev.powerup.hardware.desktop.DesktopValidationResult;
import dev.powerup.hardware.desktop.DesktopValidationStatus;
import dev.powerup.hardware.peripheral.PeripheralConnectionCodec;
import dev.powerup.hardware.peripheral.PeripheralConnectionState;
import dev.powerup.hardware.peripheral.PeripheralConnectionStatus;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DevicePlatformTest {
    private HardwareModelRegistry registry;
    private DesktopPlatformCatalog platforms;
    private DevicePlatformService service;
    private DevicePlatformConnectionService connections;
    private UUID owner;

    @BeforeEach
    void setUp() {
        registry = HardwareModelRegistry.withBuiltins();
        DevicePlatformFixtureModels.registerBuiltins(registry);
        platforms = DesktopPlatformCatalog.withBuiltins();
        DevicePlatforms.registerBuiltins(platforms);
        service = new DevicePlatformService(registry, platforms);
        connections = new DevicePlatformConnectionService(service);
        owner = UUID.nameUUIDFromBytes("stage7-owner".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void allPlatformFamiliesAndDefinitionsRoundTrip() {
        Set<PlatformFamily> families = EnumSet.noneOf(PlatformFamily.class);
        for (DesktopPlatformDefinition definition : DevicePlatforms.builtins()) {
            families.add(definition.family());
            assertEquals(definition, DevicePlatformDefinitionCodec.decodeBase64(
                    DevicePlatformDefinitionCodec.encodeBase64(definition)), definition.key().platformId());
        }
        assertEquals(EnumSet.of(PlatformFamily.LAPTOP, PlatformFamily.SERVER, PlatformFamily.MICROCONTROLLER,
                PlatformFamily.EMBEDDED), families);
    }

    @Test
    void validLaptopHasIndependentIntegratedInstancesAndReadyPost() {
        DesktopComputer computer = validLaptop();
        assertEquals(11, computer.components().size());
        assertEquals(computer.components().size(), computer.components().stream().map(assignment -> assignment.instance().id())
                .distinct().count());
        assertEquals(DesktopValidationStatus.COMPATIBLE, service.validate(computer).overall());
        assertEquals(dev.powerup.hardware.desktop.DesktopReadinessState.READY, service.assess(computer).state());
        assertEquals(5, service.hostPorts(computer).size());
        assertEquals(3, service.internalPorts(computer).size());
        assertThrows(RuntimeException.class, () -> service.remove(computer,
                component(computer, DesktopSlotType.CPU, 0).instance().id()));
    }

    @Test
    void laptopNegativeFixturesKeepSpecificDiagnostics() {
        DesktopValidationResult lowPower = service.validate(service.create(id("low-power"), DevicePlatforms.LAPTOP_LOW_POWER_KEY,
                Optional.of(owner)));
        assertTrue(codes(lowPower).contains("INSUFFICIENT_POWER_CAPACITY"), codes(lowPower).toString());
        DesktopValidationResult thermal = service.validate(service.create(id("thermal"), DevicePlatforms.LAPTOP_THERMAL_KEY,
                Optional.of(owner)));
        assertTrue(codes(thermal).contains("THERMAL_OVERLOAD"), codes(thermal).toString());
        DesktopValidationResult battery = service.validate(service.create(id("battery"), DevicePlatforms.LAPTOP_BATTERY_KEY,
                Optional.of(owner)));
        assertTrue(codes(battery).containsAll(Set.of("BATTERY_CAPACITY_MISMATCH", "BATTERY_VOLTAGE_MISMATCH",
                "BATTERY_CHARGING_INCOMPATIBLE")), codes(battery).toString());
        DesktopValidationResult firmware = service.validate(service.create(id("firmware"), DevicePlatforms.LAPTOP_FIRMWARE_KEY,
                Optional.of(owner)));
        assertTrue(codes(firmware).containsAll(Set.of("FIRMWARE_CAPABILITY_METADATA_MISSING", "FIRMWARE_VERSION_UNKNOWN")),
                codes(firmware).toString());
    }

    @Test
    void invalidLaptopComponentsAreRejectedWithoutMutation() {
        DesktopComputer computer = service.create(id("invalid-laptop"), DevicePlatforms.LAPTOP_KEY, Optional.of(owner));
        HardwareComponentInstance wrongRam = instance(DevicePlatformFixtureModels.LAPTOP_RAM_DDR4_ID);
        assertThrows(RuntimeException.class, () -> service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0,
                wrongRam));
        assertEquals(9, computer.components().size());
        DesktopValidationResult result = service.validate(candidate(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY),
                wrongRam));
        assertTrue(codes(result).contains("MEMORY_TYPE_MISMATCH") || codes(result).contains("PROTOCOL_MISMATCH"),
                codes(result).toString());
        HardwareComponentInstance wrongStorage = instance(DevicePlatformFixtureModels.LAPTOP_STORAGE_SATA_ID);
        assertThrows(RuntimeException.class, () -> service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0,
                wrongStorage));
        assertEquals(9, computer.components().size());
    }

    @Test
    void serverSingleAndMultiSocketConfigurationsAreReady() {
        DesktopComputer single = validServer(false);
        assertEquals(DesktopValidationStatus.COMPATIBLE, service.validate(single).overall());
        assertEquals(dev.powerup.hardware.desktop.DesktopReadinessState.READY, service.assess(single).state());
        DesktopComputer multi = validServer(true);
        assertEquals(12, multi.components().size());
        assertEquals(multi.components().size(), multi.components().stream().map(assignment -> assignment.instance().id())
                .distinct().count());
        assertEquals(DesktopValidationStatus.COMPATIBLE, service.validate(multi).overall());
        assertEquals(dev.powerup.hardware.desktop.DesktopReadinessState.READY, service.assess(multi).state());
    }

    @Test
    void serverRejectsSocketMemoryPowerAndThermalProblems() {
        DesktopComputer server = service.create(id("server-negative"), DevicePlatforms.SERVER_KEY, Optional.of(owner));
        DesktopValidationResult socket = service.validate(candidate(server, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                instance(DevicePlatformFixtureModels.SERVER_CPU_LGA_ID)));
        assertTrue(codes(socket).contains("SOCKET_MISMATCH"), codes(socket).toString());
        DesktopValidationResult memory = service.validate(candidate(server, DesktopSlotKey.singleton(DesktopSlotType.MEMORY),
                instance(DevicePlatformFixtureModels.SERVER_RAM_DDR4_ID)));
        assertTrue(codes(memory).contains("MEMORY_TYPE_MISMATCH") || codes(memory).contains("PROTOCOL_MISMATCH"),
                codes(memory).toString());
        DesktopComputer lowPower = service.create(id("server-low-power"), DevicePlatforms.SERVER_LOW_POWER_KEY, Optional.of(owner));
        DesktopValidationResult power = service.validate(candidate(lowPower, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                instance(HardwareModels.cpu().modelId())));
        assertTrue(codes(power).contains("INSUFFICIENT_POWER_CAPACITY"), codes(power).toString());
        DesktopValidationResult thermal = service.validate(service.create(id("server-thermal"), DevicePlatforms.SERVER_THERMAL_KEY,
                Optional.of(owner)));
        assertTrue(codes(thermal).contains("THERMAL_OVERLOAD"), codes(thermal).toString());
    }

    @Test
    void mcuEmbeddedAndUnknownFirmwareHaveDistinctOutcomes() {
        for (DesktopPlatformKey key : List.of(DevicePlatforms.MCU_KEY, DevicePlatforms.EMBEDDED_KEY)) {
            DesktopComputer computer = service.create(id(key.platformId()), key, Optional.of(owner));
            assertEquals(DesktopValidationStatus.COMPATIBLE, service.validate(computer).overall(), key.platformId());
            assertEquals(dev.powerup.hardware.desktop.DesktopReadinessState.READY, service.assess(computer).state());
        }
        DesktopValidationResult invalid = service.validate(service.create(id("embedded-invalid"),
                DevicePlatforms.EMBEDDED_INVALID_KEY, Optional.of(owner)));
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, invalid.overall());
        assertTrue(codes(invalid).contains("PIN_VOLTAGE_MISMATCH"), codes(invalid).toString());
        DesktopValidationResult unknown = service.validate(service.create(id("mcu-unknown"), DevicePlatforms.MCU_FIRMWARE_KEY,
                Optional.of(owner)));
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, unknown.overall());
        assertTrue(codes(unknown).contains("MEMORY_PLATFORM_METADATA_MISSING"), codes(unknown).toString());
    }

    @Test
    void everyPinTypeConnectsAndPersists() {
        DesktopComputer computer = service.create(id("mcu-pins"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        PeripheralConnectionState state = PeripheralConnectionState.empty();
        String[][] fixtures = {
                {"gpio-0", DevicePlatformFixtureModels.MCU_GPIO_DEVICE_ID},
                {"uart-0", DevicePlatformFixtureModels.MCU_UART_DEVICE_ID},
                {"i2c-0", DevicePlatformFixtureModels.MCU_I2C_DEVICE_ID},
                {"spi-0", DevicePlatformFixtureModels.MCU_SPI_DEVICE_ID},
                {"can-0", DevicePlatformFixtureModels.MCU_CAN_DEVICE_ID},
                {"adc-0", DevicePlatformFixtureModels.MCU_ADC_DEVICE_ID},
                {"pwm-0", DevicePlatformFixtureModels.MCU_PWM_DEVICE_ID}};
        for (String[] fixture : fixtures) {
            HardwareComponentInstance device = instance(fixture[1]);
            state = connections.connectPin(state, computer, "link-" + fixture[0], new DevicePinKey(fixture[0]), device,
                    devicePort(device));
            assertEquals(PeripheralConnectionStatus.CONNECTED, connections.status(state, computer, device.id()));
        }
        assertEquals(7, state.connections().size());
        String encoded = PeripheralConnectionCodec.encodeBase64(state);
        assertEquals(state, PeripheralConnectionCodec.decodeBase64(encoded, registry));
        assertEquals(encoded, PeripheralConnectionCodec.encodeBase64(PeripheralConnectionCodec.decodeBase64(encoded, registry)));
    }

    @Test
    void pinVoltageDirectionAndCapabilityFailuresAreAtomic() {
        DesktopComputer computer = service.create(id("mcu-negative-pins"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        assertPinRejected(computer, "uart-0", DevicePlatformFixtureModels.MCU_VOLTAGE_DEVICE_ID, "PIN_VOLTAGE_MISMATCH");
        assertPinRejected(computer, "adc-0", DevicePlatformFixtureModels.MCU_DIRECTION_DEVICE_ID, "PIN_DIRECTION_MISMATCH");
        assertPinRejected(computer, "gpio-0", DevicePlatformFixtureModels.MCU_CAPABILITY_DEVICE_ID,
                "PIN_CAPABILITY_UNSUPPORTED");
        PeripheralConnectionState state = PeripheralConnectionState.empty();
        HardwareComponentInstance gpio = instance(DevicePlatformFixtureModels.MCU_GPIO_DEVICE_ID);
        state = connections.connectPin(state, computer, "gpio-link", new DevicePinKey("gpio-0"), gpio, devicePort(gpio));
        HardwareComponentInstance second = instance(DevicePlatformFixtureModels.MCU_GPIO_DEVICE_ID);
        PeripheralConnectionState beforeDuplicate = state;
        assertThrows(RuntimeException.class, () -> connections.connectPin(beforeDuplicate, computer, "duplicate-pin",
                new DevicePinKey("gpio-0"), second, devicePort(second)));
        assertEquals(1, state.connections().size());
    }

    @Test
    void pinReplacementIsAtomic() {
        DesktopComputer computer = service.create(id("mcu-replace-pin"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        HardwareComponentInstance first = instance(DevicePlatformFixtureModels.MCU_UART_DEVICE_ID);
        PeripheralConnectionState state = connections.connectPin(PeripheralConnectionState.empty(), computer, "uart-link",
                new DevicePinKey("uart-0"), first, devicePort(first));
        HardwareComponentInstance invalid = instance(DevicePlatformFixtureModels.MCU_VOLTAGE_DEVICE_ID);
        assertThrows(RuntimeException.class, () -> connections.replacePin(state, computer, "uart-link", new DevicePinKey("uart-0"),
                invalid, devicePort(invalid)));
        assertEquals(1, state.connections().size());
        assertEquals(first.id(), state.connections().getFirst().peripheral().peripheralInstanceId());
        HardwareComponentInstance replacement = instance(DevicePlatformFixtureModels.MCU_UART_DEVICE_ID);
        PeripheralConnectionState replaced = connections.replacePin(state, computer, "uart-link", new DevicePinKey("uart-0"),
                replacement, devicePort(replacement));
        assertEquals(1, replaced.connections().size());
        assertEquals(replacement.id(), replaced.connections().getFirst().peripheral().peripheralInstanceId());
    }

    @Test
    void computerAndDefinitionPersistenceRejectCorruptionAndTrailingData() {
        DesktopComputer computer = validLaptop();
        String encoded = DesktopComputerCodec.encodeBase64(computer);
        assertEquals(computer, DesktopComputerCodec.decodeBase64(encoded, registry, platforms));
        byte[] record = DesktopComputerCodec.encode(computer);
        byte[] corrupt = record.clone();
        corrupt[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> DesktopComputerCodec.decode(corrupt, registry, platforms));
        assertThrows(IllegalArgumentException.class, () -> DesktopComputerCodec.decode(trailing(record), registry, platforms));
        assertThrows(IllegalArgumentException.class, () -> DesktopComputerCodec.decode(
                new byte[DesktopLimits.MAX_RECORD_BYTES + 1], registry, platforms));
        byte[] definition = DevicePlatformDefinitionCodec.encode(DevicePlatforms.laptop());
        byte[] invalidUtf8 = invalidUtf8(definition, "Illustrative Laptop");
        assertThrows(IllegalArgumentException.class, () -> DevicePlatformDefinitionCodec.decode(invalidUtf8));
        assertThrows(IllegalArgumentException.class, () -> DevicePlatformDefinitionCodec.decode(trailing(definition)));
        assertThrows(IllegalArgumentException.class, () -> DevicePlatformDefinitionCodec.decodeBase64("not base64!"));
    }

    @Test
    void unresolvedReferencesRemainDiagnosable() {
        DesktopComputer computer = validLaptop();
        String encoded = DesktopComputerCodec.encodeBase64(computer);
        DesktopPlatformCatalog empty = new DesktopPlatformCatalog();
        DesktopComputer unresolvedPlatform = DesktopComputerCodec.decodeBase64(encoded, registry, empty);
        DevicePlatformService unresolvedService = new DevicePlatformService(registry, empty);
        DesktopValidationResult platformResult = unresolvedService.validate(unresolvedPlatform);
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, platformResult.overall());
        assertTrue(codes(platformResult).contains("PLATFORM_UNKNOWN"), codes(platformResult).toString());
        HardwareComponentInstance resolved = instance(HardwareModels.ram().modelId());
        HardwareComponentInstance missing = new HardwareComponentInstance(UUID.randomUUID(), new HardwareModelKey("PU-MISSING", 1),
                Optional.empty(), HardwareModelReferenceStatus.UNKNOWN_MODEL, Optional.of("missing"), Optional.of(owner),
                resolved.manufacturing(), new HardwareComponentInstanceState(100));
        DesktopComputer populated = validLaptop();
        List<DesktopComponentAssignment> assignments = new ArrayList<>();
        for (DesktopComponentAssignment assignment : populated.components()) {
            if (assignment.slot().type() == DesktopSlotType.MEMORY) {
                assignments.add(new DesktopComponentAssignment(assignment.slot(), assignment.position(),
                        DesktopInstalledComponent.of(missing, assignment.component().role())));
            } else {
                assignments.add(assignment);
            }
        }
        DesktopComputer unresolvedComponent = populated.withComponents(assignments);
        DesktopValidationResult componentResult = service.validate(unresolvedComponent);
        assertTrue(codes(componentResult).contains("MODEL_UNKNOWN"), codes(componentResult).toString());
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, componentResult.overall());
    }

    @Test
    void ownershipAndDeterminismAreEnforced() {
        DesktopComputer computer = validLaptop();
        assertThrows(RuntimeException.class, () -> service.requireOwner(computer, UUID.randomUUID()));
        service.requireOwner(computer, owner);
        assertEquals(service.validate(computer), service.validate(computer));
        DesktopComputer first = service.create(id("deterministic-platform"), DevicePlatforms.LAPTOP_KEY, Optional.of(owner));
        DesktopComputer second = service.create(id("deterministic-platform"), DevicePlatforms.LAPTOP_KEY, Optional.of(owner));
        assertEquals(first.components().stream().map(assignment -> assignment.instance().id()).toList(),
                second.components().stream().map(assignment -> assignment.instance().id()).toList());
        HardwareComponentInstance firstInstance = computer.components().getFirst().instance();
        assertEquals(firstInstance, HardwareComponentInstanceCodec.decodeBase64(
                HardwareComponentInstanceCodec.encodeBase64(firstInstance), registry));
    }

    private void assertPinRejected(DesktopComputer computer, String pin, String modelId, String expectedCode) {
        HardwareComponentInstance device = instance(modelId);
        PeripheralConnectionState state = PeripheralConnectionState.empty();
        List<dev.powerup.hardware.desktop.DesktopDiagnostic> diagnostics = connections.validatePin(computer,
                new DevicePinKey(pin), device, devicePort(device));
        assertTrue(diagnostics.stream().map(dev.powerup.hardware.desktop.DesktopDiagnostic::code).toList().contains(expectedCode),
                diagnostics.toString());
        assertThrows(RuntimeException.class, () -> connections.connectPin(state, computer, "rejected-" + pin,
                new DevicePinKey(pin), device, devicePort(device)));
        assertTrue(state.connections().isEmpty());
    }

    private DesktopComputer validLaptop() {
        DesktopComputer computer = service.create(id("valid-laptop"), DevicePlatforms.LAPTOP_KEY, Optional.of(owner));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0,
                instance(HardwareModels.ram().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0,
                instance(DesktopFixtureModels.NVME_ID));
        DesktopComponentAssignment motherboard = component(computer, DesktopSlotType.MOTHERBOARD, 0);
        DesktopComponentAssignment storage = component(computer, DesktopSlotType.STORAGE, 0);
        DesktopComponentAssignment battery = component(computer, DesktopSlotType.BATTERY, 0);
        computer = service.connectData(computer, "nvme", ref(storage, devicePort(storage.instance())),
                ref(motherboard, port(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.NVME_1_4)));
        return service.connectPower(computer, "battery-power", ref(battery, "power-0"), ref(motherboard, "power-0"));
    }

    private DesktopComputer validServer(boolean multi) {
        DesktopComputer computer = service.create(id("valid-server-" + multi), DevicePlatforms.SERVER_KEY, Optional.of(owner));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CPU), 0, instance(HardwareModels.cpu().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, instance(HardwareModels.ram().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0, instance(DesktopFixtureModels.NVME_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.PSU), 0, instance(DesktopFixtureModels.PSU_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.COOLING), 0, instance(DesktopFixtureModels.COOLER_ID));
        if (multi) {
            computer = service.install(computer, DesktopSlotKey.of(DesktopSlotType.CPU, 1), 0, instance(HardwareModels.cpu().modelId()));
            computer = service.install(computer, DesktopSlotKey.of(DesktopSlotType.MEMORY, 1), 0, instance(HardwareModels.ram().modelId()));
            computer = service.install(computer, DesktopSlotKey.of(DesktopSlotType.STORAGE, 1), 0,
                    instance(DevicePlatformFixtureModels.SERVER_STORAGE_SATA_ID));
            computer = service.install(computer, DesktopSlotKey.of(DesktopSlotType.PSU, 1), 0, instance(DesktopFixtureModels.PSU_ID));
            computer = service.install(computer, DesktopSlotKey.of(DesktopSlotType.COOLING, 1), 0, instance(DesktopFixtureModels.COOLER_ID));
        }
        DesktopComponentAssignment motherboard = component(computer, DesktopSlotType.MOTHERBOARD, 0);
        DesktopComponentAssignment storage = component(computer, DesktopSlotType.STORAGE, 0);
        DesktopComponentAssignment psu = component(computer, DesktopSlotType.PSU, 0);
        computer = service.connectData(computer, "nvme", ref(storage, devicePort(storage.instance())),
                ref(motherboard, port(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.NVME_1_4)));
        if (multi) {
            DesktopComponentAssignment sata = component(computer, DesktopSlotType.STORAGE, 1);
            computer = service.connectData(computer, "sata", ref(sata, devicePort(sata.instance())),
                    ref(motherboard, port(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.SATA_3_0)));
        }
        return service.connectPower(computer, "psu-power", ref(psu, "power-0"), ref(motherboard, "power-0"));
    }

    private HardwareComponentInstance instance(String modelId) {
        HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
        return HardwareComponentInstance.create(model, modelId, owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "stage7-test", Optional.of(owner)));
    }

    private static DesktopComponentAssignment component(DesktopComputer computer, DesktopSlotType type, int index) {
        return computer.components().stream().filter(assignment -> assignment.slot().type() == type
                && assignment.slot().index() == index).findFirst().orElseThrow();
    }

    private static DesktopComputer candidate(DesktopComputer computer, DesktopSlotKey slot, HardwareComponentInstance instance) {
        DesktopSlotDefinition definition = computer.platform().orElseThrow().slot(slot).orElseThrow();
        List<DesktopComponentAssignment> assignments = new ArrayList<>(computer.components());
        assignments.add(new DesktopComponentAssignment(slot, 0, DesktopInstalledComponent.of(instance, definition.role())));
        return computer.withComponents(assignments);
    }

    private static HardwareComponentPortRef ref(DesktopComponentAssignment assignment, String port) {
        return new HardwareComponentPortRef(assignment.instance().id(), port);
    }

    private static String devicePort(HardwareComponentInstance instance) {
        return DesktopPorts.dataPorts(instance.model().orElseThrow()).getFirst().id();
    }

    private static String port(HardwareModel model, HardwareInterfaceSpec.Protocol protocol) {
        return DesktopPorts.dataPorts(model).stream().filter(port -> port.specification().protocol() == protocol)
                .findFirst().orElseThrow().id();
    }

    private static List<String> codes(DesktopValidationResult result) {
        return result.diagnostics().stream().map(dev.powerup.hardware.desktop.DesktopDiagnostic::code).toList();
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] trailing(byte[] record) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        return reseal(Arrays.copyOf(payload, payload.length + 1));
    }

    private static byte[] invalidUtf8(byte[] record, String text) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        byte[] needle = text.getBytes(StandardCharsets.UTF_8);
        int index = -1;
        for (int candidate = 0; candidate <= payload.length - needle.length; candidate++) {
            if (Arrays.equals(Arrays.copyOfRange(payload, candidate, candidate + needle.length), needle)) {
                index = candidate;
                break;
            }
        }
        if (index < 0) {
            throw new AssertionError("text not found");
        }
        payload[index] = (byte) 0xC0;
        payload[index + 1] = (byte) 0xAF;
        return reseal(payload);
    }

    private static byte[] reseal(byte[] payload) {
        CRC32 crc = new CRC32();
        crc.update(payload, 0, payload.length);
        long value = crc.getValue();
        byte[] result = Arrays.copyOf(payload, payload.length + 4);
        for (int index = 0; index < 4; index++) {
            result[payload.length + index] = (byte) (value >>> (24 - index * 8));
        }
        return result;
    }
}
