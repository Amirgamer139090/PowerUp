package dev.powerup.runtime;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.NetworkPayload;
import dev.powerup.runtime.network.NetworkPos;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import dev.powerup.runtime.network.WirelessEndpoint;
import dev.powerup.runtime.network.WirelessNetworkManager;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.robot.RobotMovementAction;
import dev.powerup.runtime.robot.RobotMovementController;
import dev.powerup.runtime.robot.RobotMovementPose;
import dev.powerup.runtime.robot.RobotMovementDirection;
import dev.powerup.runtime.robot.RobotMovementWorld;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Repeatable runtime-core microbenchmarks. Each benchmark warms up, repeats
 * measurements, and appends a machine-readable line to
 * {@code build/reports/powerup-benchmarks/runtime-benchmarks.txt}. These are
 * simulated JVM measurements of the JDK-only runtime core; they are not real
 * Minecraft server measurements. Real-server stress measurements live in the
 * env-gated server integration harness.
 */
class PerformanceBenchmarkTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/runtime-benchmarks.txt");

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }
    private static final String PROGRAM = """
            def compute(n):
                total = 0
                i = 0
                while i < n:
                    total = total + i * i
                    i = i + 1
                return total

            def main():
                total = 0
                i = 0
                while i < 20:
                    total = total + compute(8)
                    i = i + 1
                return total
            """;

    @Test
    void compilePipelineBenchmark() {
        benchmark("compile_pipeline", 3, 20, () -> compile(PROGRAM));
    }

    @Test
    void bytecodeVerificationBenchmark() {
        PbcModule module = compile(PROGRAM);
        benchmark("bytecode_verification", 3, 50, () -> PbcVerifier.verify(module));
    }

    @Test
    void pbcCodecRoundTripBenchmark() {
        PbcModule module = compile(PROGRAM);
        long[] bytes = new long[1];
        benchmark("pbc_codec_roundtrip", 3, 50, () -> {
            PbcEncodingResult encoded = PbcCodec.encode(module);
            assertTrue(encoded.isSuccess());
            PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
            assertTrue(decoded.isSuccess());
            bytes[0] = encoded.bytesOrThrow().length;
        });
        record("pbc_codec_bytes", bytes[0]);
    }

    @Test
    void vmExecutionThroughputBenchmark() {
        PbcModule module = compile(PROGRAM);
        long[] instructions = new long[1];
        long nanos = benchmarkNanos("vm_execution", 3, 10, () -> {
            VmExecutionSession session = newSession(module);
            long count = 0;
            while (!session.isTerminated()) {
                count += session.runSlice(1000).instructionsExecuted();
            }
            assertTrue(session.result().isPresent()
                    && session.result().orElseThrow().status().name().equals("COMPLETED"));
            session.release();
            instructions[0] = count;
        });
        record("vm_execution_instructions_per_run", instructions[0]);
        record("vm_execution_ns_per_instruction", nanos / Math.max(1, instructions[0]));
    }

    @Test
    void programLifecycleBenchmark() {
        PbcModule module = compile(PROGRAM);
        benchmark("program_startup_shutdown", 3, 20, () -> {
            VmExecutionSession session = newSession(module);
            while (!session.isTerminated()) {
                session.runSlice(1000);
            }
            session.release();
        });
    }

    @Test
    void schedulerDispatchScalingBenchmark() {
        PbcModule module = compile(PROGRAM);
        for (int tasks : new int[]{1, 16, 64}) {
            long[] cyclesRef = new long[1];
            long nanos = benchmarkNanos("scheduler_dispatch_tasks_" + tasks, 2, 5, () -> {
                Scheduler scheduler = new Scheduler(new SchedulerProfile(64, 64, 64, 1024, 100, 10_000, 100_000,
                        1_048_576, Long.MAX_VALUE - 1));
                List<TaskSnapshot> snapshots = new ArrayList<>();
                for (int index = 0; index < tasks; index++) {
                    snapshots.add(scheduler.register(module, vmProfile(), "main", List.of()));
                }
                long cycles = 0;
                while (snapshots.stream().anyMatch(snapshot -> !isTerminal(
                        scheduler.task(snapshot.taskId()).status()))) {
                    scheduler.advanceCycle();
                    cycles++;
                }
                cyclesRef[0] = cycles;
            });
            record("scheduler_dispatch_cycles_tasks_" + tasks, cyclesRef[0]);
            record("scheduler_dispatch_ns_per_cycle_tasks_" + tasks, nanos / Math.max(1, cyclesRef[0]));
        }
    }

    @Test
    void schedulerRecordLifecycleBenchmark() {
        PbcModule module = compile(PROGRAM);
        benchmark("scheduler_record_lifecycle", 2, 20, () -> {
            Scheduler scheduler = new Scheduler();
            TaskSnapshot snapshot = scheduler.register(module, vmProfile(), "main", List.of());
            while (!isTerminal(scheduler.task(snapshot.taskId()).status())) {
                scheduler.advanceCycle();
            }
            scheduler.removeTask(snapshot.taskId());
        });
    }

    @Test
    void valueAllocationBenchmark() {
        ValueRuntime values = new ValueRuntime();
        benchmark("value_allocation", 3, 2000, () -> {
            ListValue list = values.list(values.integer(1), values.string("two"), values.integer(3));
            DictValue dictionary = values.dictionary();
            dictionary.put(values.string("key"), list);
            assertTrue(dictionary.get(values.string("key")) instanceof ListValue);
        });
    }

    @Test
    void wiredMessageDeliveryBenchmark() {
        WiredNetworkManager manager = new WiredNetworkManager();
        NetworkScope scope = NetworkScope.of("bench-world", "bench-dimension");
        DeviceId source = DeviceId.of("bench-source");
        DeviceId destination = DeviceId.of("bench-destination");
        manager.registerNode(scope, source, NetworkPos.of(0, 64, 0));
        manager.registerCable(scope, NetworkPos.of(1, 64, 0));
        manager.registerNode(scope, destination, NetworkPos.of(2, 64, 0));
        NetworkAddress address = manager.address(scope, destination).orElseThrow();
        benchmark("wired_message_delivery", 3, 200, () -> {
            manager.send(scope, source, address, NetworkPayload.text("benchmark"));
            manager.receive(scope, destination);
            manager.tick(1);
        });
    }

    @Test
    void wirelessDiscoveryBenchmark() {
        WirelessNetworkManager manager = new WirelessNetworkManager();
        DeviceId requester = DeviceId.of("bench-requester");
        manager.registerEndpoint(new WirelessEndpoint(requester, 0, 0, 64, 0, 1, "default", true));
        for (int index = 0; index < 16; index++) {
            manager.registerEndpoint(new WirelessEndpoint(DeviceId.of("bench-peer-" + index), 0, index * 4, 64, 0,
                    1, "default", true));
        }
        benchmark("wireless_discovery_scan_16_peers", 3, 200, () -> manager.discover(requester));
        benchmark("wireless_signal_lookup", 3, 500,
                () -> manager.signal(requester, DeviceId.of("bench-peer-3")));
    }

    @Test
    void robotMovementBenchmark() {
        RobotHardware hardware = RobotHardware.create("robot-bench", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(),
                2_000);
        RobotMovementWorld world = new RobotMovementWorld() {
            @Override
            public boolean isLoaded(long dimension, int x, int y, int z) {
                return true;
            }

            @Override
            public boolean isSolid(long dimension, int x, int y, int z) {
                return false;
            }
        };
        RobotMovementController controller = new RobotMovementController(hardware, world, (from, to) -> true,
                new RobotMovementPose(0, 0, 64, 0, RobotMovementDirection.NORTH));
        benchmark("robot_movement_request_tick", 3, 200, () -> {
            controller.request(RobotMovementAction.FORWARD);
            controller.applyPendingMove();
            for (int index = 0; index < 5; index++) {
                controller.tick();
            }
            hardware.energy().setStored(2_000);
        });
    }

    @Test
    void machineProcessingBenchmark() {
        ProgrammableMachine machine = ProgrammableMachine.create(DeviceId.of("machine-bench"), MachineKind.FABRICATOR);
        assertTrue(machine.configure("recipe", "fabricate_torch").success());
        machine.insertInput("minecraft:coal", 64);
        machine.insertInput("minecraft:stick", 64);
        machine.energy().insert(100_000);
        assertTrue(machine.start().success());
        benchmark("machine_processing_tick", 3, 500, () -> {
            machine.tick();
            if (machine.state().name().equals("IDLE")) {
                machine.insertInput("minecraft:coal", 64);
                machine.insertInput("minecraft:stick", 64);
                machine.start();
            }
        });
    }

    private static void benchmark(String name, int warmup, int iterations, BenchmarkOperation operation) {
        long nanos = benchmarkNanos(name, warmup, iterations, operation);
        record(name + "_ns_per_op", nanos / iterations);
    }

    private static long benchmarkNanos(String name, int warmup, int iterations, BenchmarkOperation operation) {
        for (int index = 0; index < warmup; index++) {
            operation.run();
        }
        long start = System.nanoTime();
        for (int index = 0; index < iterations; index++) {
            operation.run();
        }
        long total = System.nanoTime() - start;
        record(name + "_total_ns", total);
        return total;
    }

    private static void record(String name, long value) {
        String line = name + "=" + value;
        System.out.println("BENCH " + line);
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write benchmark report", error);
        }
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static VmExecutionSession newSession(PbcModule module) {
        VmSessionCreationResult created = VirtualMachine.createSession(module, vmProfile(), "main", List.of());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    private static VmExecutionProfile vmProfile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                1_000_000, 10_000, 64);
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    @FunctionalInterface
    private interface BenchmarkOperation {
        void run();
    }
}
