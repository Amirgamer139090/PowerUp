package dev.powerup.hardware.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.platform.DevicePlatformFixtureModels;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.DevicePlatforms;
import dev.powerup.standalone.InMemoryStorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class Stage8HardwareBenchmarkTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/stage8-hardware-benchmarks.txt");
    private HardwareModelRegistry registry;
    private DevicePlatformService service;
    private UUID owner;

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @BeforeEach
    void setUp() {
        registry = HardwareModelRegistry.withBuiltins();
        DevicePlatformFixtureModels.registerBuiltins(registry);
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        DevicePlatforms.registerBuiltins(platforms);
        service = new DevicePlatformService(registry, platforms);
        owner = UUID.nameUUIDFromBytes("stage8-benchmark-owner".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void cpuProfilesChangeMeasuredTickThroughput() {
        DesktopComputer low = replaceCpu(validServer("bench-low"), cpu("BENCH-CPU-LOW", 1, 500));
        DesktopComputer high = replaceCpu(validServer("bench-high"), cpu("BENCH-CPU-HIGH", 2, 2_000));
        Measurement lowMeasurement = runWorkload(low);
        Measurement highMeasurement = runWorkload(high);
        assertTrue(highMeasurement.instructionsPerTick() > lowMeasurement.instructionsPerTick());
        assertTrue(highMeasurement.ticks() < lowMeasurement.ticks(),
                "high=" + highMeasurement + " low=" + lowMeasurement);
        record("cpu_low,ticks=" + lowMeasurement.ticks() + ",instructions=" + lowMeasurement.instructions()
                + ",instructions_per_tick=" + lowMeasurement.instructionsPerTick());
        record("cpu_high,ticks=" + highMeasurement.ticks() + ",instructions=" + highMeasurement.instructions()
                + ",instructions_per_tick=" + highMeasurement.instructionsPerTick());
    }

    @Test
    void platformFamiliesHaveDifferentBoundedProfiles() {
        Measurement server = runWorkload(validServer("bench-server"));
        DesktopComputer mcuComputer = service.create(id("bench-mcu"), DevicePlatforms.MCU_KEY, Optional.of(owner));
        Measurement mcu = runWorkload(mcuComputer);
        assertTrue(mcu.ramBytes() < server.ramBytes());
        assertTrue(mcu.storageBytes() < server.storageBytes());
        record("platform_server,ticks=" + server.ticks() + ",ram=" + server.ramBytes()
                + ",storage=" + server.storageBytes());
        record("platform_mcu,ticks=" + mcu.ticks() + ",ram=" + mcu.ramBytes()
                + ",storage=" + mcu.storageBytes());
    }

    @Test
    void schedulerContentionAndStorageCostsAreReproducible() {
        HardwareRuntime runtime = runtime(validServer("bench-contention"));
        long first = runtime.sourcePrograms().create("/programs/first.pys", "def main():\n    while True:\n        pass\n");
        long second = runtime.sourcePrograms().create("/programs/second.pys", "def main():\n    while True:\n        pass\n");
        assertTrue(runtime.startSource("/programs/first.pys", first, -1).isSuccess());
        assertTrue(runtime.startSource("/programs/second.pys", second, -1).isSuccess());
        for (int index = 0; index < 10; index++) {
            assertTrue(runtime.tick().isSuccess());
        }
        long instructions = runtime.runtime().scheduler().orElseThrow().statistics().totalInstructions();
        assertEquals(2, runtime.activeTaskCount());
        record("scheduler_contention,ticks=10,tasks=2,instructions=" + instructions);
        runtime.remove();

        long slow = storageCost(10);
        long fast = storageCost(1_000);
        assertTrue(fast < slow, "fast=" + fast + " slow=" + slow);
        assertEquals(slow, storageCost(10));
        record("storage_slow,bytes=4096,modeled_ns=" + slow);
        record("storage_fast,bytes=4096,modeled_ns=" + fast);
    }

    private Measurement runWorkload(DesktopComputer computer) {
        HardwareRuntime runtime = runtime(computer);
        long revision = runtime.sourcePrograms().create("/programs/work.pys",
                "def main():\n    x = 0\n    i = 0\n    while i < 300:\n        x = x + i\n        i = i + 1\n    return x\n");
        assertTrue(runtime.startSource("/programs/work.pys", revision, -1).isSuccess(), runtime.diagnostic());
        for (int index = 0; index < 10_000 && runtime.state() == HardwareExecutionState.RUNNING; index++) {
            assertTrue(runtime.tick().isSuccess(), runtime.diagnostic());
        }
        assertEquals(HardwareExecutionState.STOPPED, runtime.state(), runtime.diagnostic());
        long instructions = runtime.runtime().scheduler().orElseThrow().statistics().totalInstructions();
        Measurement result = new Measurement(runtime.tickCount(), instructions, runtime.profile().cpu().instructionsPerTick(),
                runtime.profile().memory().logicalCapacityBytes(), runtime.profile().logicalStorageCapacityBytes());
        runtime.remove();
        return result;
    }

    private HardwareRuntime runtime(DesktopComputer computer) {
        try {
            HardwareExecutionProfile profile = HardwareExecutionProfile.from(computer, service);
            if (profile.storage().size() == 1) {
                return new HardwareRuntime(computer, service, new InMemoryStorageBackend(), null);
            }
            List<dev.powerup.runtime.storage.StorageBackend> backends = new ArrayList<>();
            for (int index = 0; index < profile.storage().size(); index++) {
                backends.add(new InMemoryStorageBackend());
            }
            return new HardwareRuntime(computer, service, backends, null);
        } catch (RuntimeException error) {
            throw error;
        }
    }

    private DesktopComputer validServer(String name) {
        DesktopComputer computer = service.create(id(name), DevicePlatforms.SERVER_KEY, Optional.of(owner));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CPU), 0, instance(HardwareModels.cpu()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, instance(HardwareModels.ram()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0,
                instance(registry.findLatestActive(DesktopFixtureModels.NVME_ID).orElseThrow()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.PSU), 0,
                instance(registry.findLatestActive(DesktopFixtureModels.PSU_ID).orElseThrow()));
        computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.COOLING), 0,
                instance(registry.findLatestActive(DesktopFixtureModels.COOLER_ID).orElseThrow()));
        DesktopComponentAssignment motherboard = component(computer, DesktopSlotType.MOTHERBOARD, 0);
        DesktopComponentAssignment storage = component(computer, DesktopSlotType.STORAGE, 0);
        DesktopComponentAssignment psu = component(computer, DesktopSlotType.PSU, 0);
        computer = service.connectData(computer, "nvme", ref(storage, dataPort(storage.instance())),
                ref(motherboard, protocolPort(motherboard.instance().model().orElseThrow(), HardwareInterfaceSpec.Protocol.NVME_1_4)));
        return service.connectPower(computer, "psu-power", ref(psu, "power-0"), ref(motherboard, "power-0"));
    }

    private DesktopComputer replaceCpu(DesktopComputer computer, HardwareModel model) {
        DesktopComponentAssignment previous = component(computer, DesktopSlotType.CPU, 0);
        var definition = computer.platform().orElseThrow().slot(previous.slot()).orElseThrow();
        DesktopComponentAssignment replacement = new DesktopComponentAssignment(previous.slot(), previous.position(),
                DesktopInstalledComponent.of(instance(model), definition.role()));
        return service.replace(computer, previous.instance().id(), replacement);
    }

    private HardwareModel cpu(String id, int cores, double clock) {
        HardwareModel base = HardwareModels.cpu();
        HardwareProcessingPerformance performance = (HardwareProcessingPerformance) base.performance();
        HardwareModel model = new HardwareModel(new HardwareModelKey(id, 1), base.category(), base.subtype(), id,
                base.manufacturer(), base.physical(), base.electrical(), base.interfaces(),
                new HardwareProcessingPerformance(cores, cores, clock, OptionalDouble.empty(), performance.cacheBytes(),
                        performance.latencyNanoseconds(), OptionalDouble.empty()), base.compatibilityRequirements(),
                base.requiredTechnologies(), base.provenance(), HardwareModelOrigin.CUSTOM, false);
        registry.register(model);
        return model;
    }

    private HardwareComponentInstance instance(HardwareModel model) {
        return HardwareComponentInstance.create(model, model.key().modelId(), owner,
                new HardwareManufacturingMetadata(model.manufacturer(), "stage8-benchmark", Optional.of(owner)));
    }

    private static long storageCost(double rate) {
        InMemoryStorageBackend backend = new InMemoryStorageBackend();
        StorageDeviceRouter router = new StorageDeviceRouter(List.of(new StorageDeviceRouter.Device("disk", backend,
                rate, rate, OptionalDouble.of(10))), "disk");
        StorageIdentifier id = StorageIdentifier.of("data", "disk/file.bin");
        router.write(id, new byte[4_096]);
        router.resetModeledIo();
        router.read(id);
        return router.modeledIoNanoseconds();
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

    private static void record(String line) {
        System.out.println("BENCH_STAGE8 " + line);
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot write Stage 8 benchmark report", error);
        }
    }

    private record Measurement(long ticks, long instructions, long instructionsPerTick, long ramBytes, long storageBytes) {
    }
}
