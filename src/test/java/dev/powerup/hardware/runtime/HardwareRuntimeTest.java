package dev.powerup.hardware.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatforms;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.platform.DevicePlatformFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.DevicePlatforms;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HardwareRuntimeTest {
    private HardwareModelRegistry registry;
    private DevicePlatformService service;
    private UUID owner;

    @BeforeEach
    void setUp() {
        registry = HardwareModelRegistry.withBuiltins();
        DevicePlatformFixtureModels.registerBuiltins(registry);
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        DevicePlatforms.registerBuiltins(platforms);
        service = new DevicePlatformService(registry, platforms);
        owner = UUID.nameUUIDFromBytes("stage8-owner".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void validLaptopRunsSourceThroughHardwareRuntime() {
        DesktopComputer computer = validLaptop("source");
        HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, service);
        assertTrue(profile.valid(), profile.issues().toString());
        assertEquals(268_435_456L, profile.memory().logicalCapacityBytes());
        assertEquals(16_777_216L, profile.logicalStorageCapacityBytes());
        HardwareRuntime runtime = new HardwareRuntime(computer, service, new InMemoryStorageBackend(), null);
        long revision = runtime.sourcePrograms().create("/programs/demo.pys",
                "def main():\n    info = powerup.system.info()\n    return 42\n");
        HardwareExecutionResult started = runtime.startSource("/programs/demo.pys", revision, -1);
        assertTrue(started.isSuccess(), started.toString());
        for (int index = 0; index < 100 && runtime.state() == HardwareExecutionState.RUNNING; index++) {
            assertTrue(runtime.tick().isSuccess(), runtime.diagnostic());
        }
        assertEquals(HardwareExecutionState.STOPPED, runtime.state());
        assertEquals("COMPLETED", runtime.diagnostic());
        runtime.remove();
    }

    @Test
    void multipleProgramsShareBudgetAndResumeTogether() {
        HardwareRuntime runtime = new HardwareRuntime(validLaptop("multi"), service, new InMemoryStorageBackend(), null);
        long first = runtime.sourcePrograms().create("/programs/first.pys", "def main():\n    while True:\n        pass\n");
        long second = runtime.sourcePrograms().create("/programs/second.pys", "def main():\n    while True:\n        pass\n");
        assertTrue(runtime.startSource("/programs/first.pys", first, -1).isSuccess());
        assertTrue(runtime.startSource("/programs/second.pys", second, -1).isSuccess());
        assertEquals(2, runtime.activeTaskCount());
        assertTrue(runtime.tick().isSuccess());
        assertEquals(2, runtime.activeTaskCount());
        assertTrue(runtime.suspend().isSuccess());
        assertEquals(HardwareExecutionState.SUSPENDED, runtime.state());
        assertTrue(runtime.resume().isSuccess(), runtime.diagnostic());
        assertEquals(2, runtime.activeTaskCount());
        assertTrue(runtime.stop().isSuccess());
        runtime.remove();
    }

    @Test
    void duplicateProgramIsRejectedWithoutStoppingExistingProgram() {
        HardwareRuntime runtime = new HardwareRuntime(validLaptop("duplicate"), service, new InMemoryStorageBackend(), null);
        long revision = runtime.sourcePrograms().create("/programs/loop.pys", "def main():\n    while True:\n        pass\n");
        assertTrue(runtime.startSource("/programs/loop.pys", revision, -1).isSuccess());
        HardwareExecutionResult duplicate = runtime.startSource("/programs/loop.pys", revision, 1);
        assertFalse(duplicate.isSuccess());
        assertEquals("DUPLICATE_PROGRAM", duplicate.code());
        assertEquals(HardwareExecutionState.RUNNING, runtime.state());
        runtime.remove();
    }

    @Test
    void hardwareChangeStopsExecutionAndRequiresRevalidation() {
        DesktopComputer computer = validLaptop("change");
        HardwareRuntime runtime = new HardwareRuntime(computer, service, new InMemoryStorageBackend(), null);
        long revision = runtime.sourcePrograms().create("/programs/loop.pys", "def main():\n    while True:\n        pass\n");
        assertTrue(runtime.startSource("/programs/loop.pys", revision, -1).isSuccess());
        DesktopComputer changed = service.removeForMaintenance(computer,
                component(computer, DesktopSlotType.MEMORY, 0).instance().id());
        runtime.updateComputer(changed);
        HardwareExecutionResult result = runtime.tick();
        assertFalse(result.isSuccess());
        assertEquals("HARDWARE_CHANGED", result.code());
        assertEquals(HardwareExecutionState.SUSPENDED, runtime.state());
        assertFalse(runtime.resume().isSuccess());
        runtime.remove();
    }

    @Test
    void invalidPlatformsProduceDiagnosticsInsteadOfExecution() {
        for (dev.powerup.hardware.desktop.DesktopPlatformKey key : List.of(DevicePlatforms.LAPTOP_LOW_POWER_KEY,
                DevicePlatforms.LAPTOP_THERMAL_KEY, DevicePlatforms.LAPTOP_FIRMWARE_KEY)) {
            DesktopComputer computer = service.create(id(key.platformId()), key, Optional.of(owner));
            HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, service);
            assertFalse(profile.valid(), key.platformId());
            assertTrue(profile.issues().stream().anyMatch(issue -> issue.severity() == HardwareProfileIssue.Severity.ERROR),
                    profile.issues().toString());
        }
    }

    @Test
    void constrainedMcuHasSmallerExecutionBudget() {
        HardwareExecutionProfile laptop = HardwareExecutionProfile.from(validLaptop("budget-laptop"), service);
        DesktopComputer mcuComputer = service.create(id("budget-mcu"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        HardwareExecutionProfile mcu = HardwareExecutionProfile.from(mcuComputer, service);
        assertTrue(mcu.valid(), mcu.issues().toString());
        assertTrue(mcu.cpu().instructionsPerTick() < laptop.cpu().instructionsPerTick());
        assertTrue(mcu.memory().logicalCapacityBytes() < laptop.memory().logicalCapacityBytes());
    }

    @Test
    void storageCapacityAndUnavailableDeviceAreEnforced() {
        DesktopComputer computer = service.create(id("storage-mcu"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        HardwareRuntime runtime = new HardwareRuntime(computer, service, new InMemoryStorageBackend(), null);
        byte[] tooLarge = new byte[(int) runtime.profile().logicalStorageCapacityBytes()];
        assertThrows(StorageException.class, () -> runtime.fileSystem().write("/data/large.bin", tooLarge));
        runtime.fileSystem().write("/data/small.bin", new byte[]{1, 2, 3});
        String device = runtime.profile().storage().getFirst().componentId();
        runtime.setStorageUnavailable(device, true);
        assertThrows(StorageException.class, () -> runtime.fileSystem().read("/data/small.bin"));
        runtime.setStorageUnavailable(device, false);
        assertEquals(3, runtime.fileSystem().read("/data/small.bin").length);
        runtime.remove();
    }

    @Test
    void managerEnforcesOwnershipAndServerIsolation() {
        DesktopComputer computer = validLaptop("manager");
        HardwareRuntimeManager first = new HardwareRuntimeManager(service);
        HardwareRuntimeManager second = new HardwareRuntimeManager(service);
        first.create(computer, owner, new InMemoryStorageBackend(), null);
        assertEquals(1, first.size());
        assertEquals(0, second.size());
        assertThrows(RuntimeException.class, () -> first.get(computer.id(), UUID.randomUUID()));
        assertEquals(computer.id(), first.get(computer.id(), owner).computer().id());
        first.remove(computer.id(), owner);
        assertEquals(0, first.size());
    }

    @Test
    void runtimeStateCodecRoundTripAndRejectsCorruption() {
        HardwareRuntimeState state = new HardwareRuntimeState(id("codec"), "0123456789abcdef".repeat(4),
                HardwareExecutionState.RUNNING, OptionalDouble.of(12.5), 42, List.of("demo", "other"));
        byte[] encoded = HardwareRuntimeStateCodec.encode(state);
        assertEquals(state, HardwareRuntimeStateCodec.decode(encoded));
        assertEquals(state, HardwareRuntimeStateCodec.decodeBase64(HardwareRuntimeStateCodec.encodeBase64(state)));
        assertThrows(IllegalArgumentException.class, () -> HardwareRuntimeStateCodec.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        byte[] corrupt = encoded.clone();
        corrupt[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> HardwareRuntimeStateCodec.decode(corrupt));
        byte[] unsupported = encoded.clone();
        unsupported[5] = 2;
        assertThrows(IllegalArgumentException.class, () -> HardwareRuntimeStateCodec.decode(unsupported));
    }

    @Test
    void staleCheckpointFingerprintIsRejectedBeforeDecoding() {
        HardwareRuntime runtime = new HardwareRuntime(validLaptop("checkpoint"), service, new InMemoryStorageBackend(), null);
        long revision = runtime.sourcePrograms().create("/programs/demo.pys", "def main():\n    return 1\n");
        assertTrue(runtime.startSource("/programs/demo.pys", revision, -1).isSuccess());
        var module = runtime.runtime().installedModule().orElseThrow();
        DeviceRestoreResult restored = runtime.restore(new byte[0], module, "0".repeat(64));
        assertFalse(restored.isSuccess());
        assertEquals("STALE_HARDWARE_PROFILE", restored.errors().getFirst().code());
        runtime.remove();
    }

    @Test
    void storageRoutingDecodesVfsPathsAndPerformanceIsDeterministic() {
        InMemoryStorageBackend firstBackend = new InMemoryStorageBackend();
        InMemoryStorageBackend secondBackend = new InMemoryStorageBackend();
        StorageDeviceRouter router = new StorageDeviceRouter(List.of(
                new StorageDeviceRouter.Device("first", firstBackend, 100, 100, OptionalDouble.of(100)),
                new StorageDeviceRouter.Device("second", secondBackend, 1_000, 1_000, OptionalDouble.of(1))),
                "first");
        String guest = "/data/second/file.bin";
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(guest.getBytes(StandardCharsets.UTF_8));
        StorageIdentifier id = StorageIdentifier.of("data", "vfs/f/v1" + encoded);
        router.write(id, new byte[1024]);
        assertFalse(firstBackend.exists(id));
        assertTrue(secondBackend.exists(id));
        assertEquals(1024, router.read(id).length);
        long firstCost = router.modeledIoNanoseconds();
        assertTrue(firstCost > 0);
        router.resetModeledIo();
        assertEquals(0, router.modeledIoNanoseconds());
        router.read(id);
        long readCost = router.modeledIoNanoseconds();
        assertTrue(readCost > 0);
        assertTrue(readCost < firstCost);
        router.resetModeledIo();
        router.read(id);
        assertEquals(readCost, router.modeledIoNanoseconds());
    }

    @Test
    void batteryDepletionStopsWithoutDestroyingCommittedData() {
        HardwareRuntime runtime = new HardwareRuntime(validLaptop("battery"), service, new InMemoryStorageBackend(), null);
        runtime.fileSystem().write("/data/committed.bin", new byte[]{4, 5, 6});
        long revision = runtime.sourcePrograms().create("/programs/loop.pys", "def main():\n    while True:\n        pass\n");
        assertTrue(runtime.startSource("/programs/loop.pys", revision, -1).isSuccess());
        runtime.setBatteryChargeWattHours(0.000001);
        HardwareExecutionResult result = runtime.tick();
        assertFalse(result.isSuccess());
        assertEquals("INSUFFICIENT_ENERGY", result.code());
        assertEquals(HardwareExecutionState.STOPPED, runtime.state());
        assertThrows(StorageException.class, () -> runtime.fileSystem().read("/data/committed.bin"));
        runtime.setBatteryChargeWattHours(60);
        assertTrue(runtime.start().isSuccess());
        assertEquals(3, runtime.fileSystem().read("/data/committed.bin").length);
        runtime.remove();
    }

    @Test
    void ordinaryDesktopPlatformAlsoExecutes() {
        DesktopComputer computer = validDesktop("desktop");
        HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, service);
        assertTrue(profile.valid(), profile.issues().toString());
        assertEquals(dev.powerup.hardware.platform.PlatformFamily.DESKTOP, profile.family());
        HardwareRuntime runtime = new HardwareRuntime(computer, service, new InMemoryStorageBackend(), null);
        long revision = runtime.sourcePrograms().create("/programs/demo.pys", "def main():\n    return 7\n");
        assertTrue(runtime.startSource("/programs/demo.pys", revision, -1).isSuccess());
        for (int index = 0; index < 100 && runtime.state() == HardwareExecutionState.RUNNING; index++) {
            assertTrue(runtime.tick().isSuccess());
        }
        assertEquals(HardwareExecutionState.STOPPED, runtime.state());
        runtime.remove();
    }

    private DesktopComputer validDesktop(String name) {
        DesktopComputer computer = service.create(id(name), DesktopPlatforms.ATX_KEY, Optional.of(owner));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CASE), 0,
                instance(DesktopFixtureModels.CASE_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), 0,
                instance(DesktopFixtureModels.MOTHERBOARD_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CPU), 0, instance(HardwareModels.cpu().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, instance(HardwareModels.ram().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.PSU), 0, instance(DesktopFixtureModels.PSU_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0, instance(DesktopFixtureModels.NVME_ID));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.COOLING), 0, instance(DesktopFixtureModels.COOLER_ID));
        DesktopComponentAssignment motherboard = component(computer, DesktopSlotType.MOTHERBOARD, 0);
        DesktopComponentAssignment storage = component(computer, DesktopSlotType.STORAGE, 0);
        DesktopComponentAssignment psu = component(computer, DesktopSlotType.PSU, 0);
        computer = service.connectData(computer, "nvme", ref(storage, dataPort(storage.instance())),
                ref(motherboard, protocolPort(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.NVME_1_4)));
        return service.connectPower(computer, "psu-power", ref(psu, "power-0"), ref(motherboard, "power-0"));
    }

    private DesktopComputer validLaptop(String name) {
        DesktopComputer computer = service.create(id(name), DevicePlatforms.LAPTOP_KEY, Optional.of(owner));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, instance(HardwareModels.ram().modelId()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0, instance(DesktopFixtureModels.NVME_ID));
        DesktopComponentAssignment motherboard = component(computer, DesktopSlotType.MOTHERBOARD, 0);
        DesktopComponentAssignment storage = component(computer, DesktopSlotType.STORAGE, 0);
        DesktopComponentAssignment battery = component(computer, DesktopSlotType.BATTERY, 0);
        computer = service.connectData(computer, "nvme", ref(storage, dataPort(storage.instance())),
                ref(motherboard, protocolPort(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.NVME_1_4)));
        return service.connectPower(computer, "battery-power", ref(battery, "power-0"), ref(motherboard, "power-0"));
    }

    private HardwareComponentInstance instance(String modelId) {
        HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
        return HardwareComponentInstance.create(model, modelId, owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "stage8-test", Optional.of(owner)));
    }

    private static DesktopComponentAssignment component(DesktopComputer computer, DesktopSlotType type, int index) {
        return computer.components().stream().filter(assignment -> assignment.slot().type() == type
                && assignment.slot().index() == index).findFirst().orElseThrow();
    }

    private static HardwareComponentPortRef ref(DesktopComponentAssignment assignment, String port) {
        return new HardwareComponentPortRef(assignment.instance().id(), port);
    }

    private static String dataPort(HardwareComponentInstance instance) {
        return DesktopPorts.dataPorts(instance.model().orElseThrow()).getFirst().id();
    }

    private static String protocolPort(HardwareModel model, HardwareInterfaceSpec.Protocol protocol) {
        return DesktopPorts.dataPorts(model).stream().filter(port -> port.specification().protocol() == protocol)
                .findFirst().orElseThrow().id();
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
