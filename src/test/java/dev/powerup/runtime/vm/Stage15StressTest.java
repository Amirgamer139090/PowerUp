package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Stage15StressTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/stage15-stress.txt");

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @Test
    void recursionAndInstructionLimitsAreBounded() {
        String recursive = "def f(n):\n"
                + "    if n == 0:\n"
                + "        return 0\n"
                + "    return f(n - 1) + 1\n"
                + "result = f(20)\n";
        Outcome completed = execute("recursion_20", compile(recursive), profile(100_000, 64, 4_194_304, 1_000), null, null);
        assertTrue(completed.result().isSuccess(), completed.result().diagnostics().toString());
        assertEquals(20, ((IntValue) completed.result().globals().get("result")).value());
        record(completed, "maxCallDepth=64,maxInstructions=100000");

        Outcome limited = execute("recursion_unbounded", compile("def recurse(n):\n    return recurse(n + 1)\nrecurse(0)\n"),
                profile(100_000, 2, 4_194_304, 1_000), null, null);
        assertEquals(VmExecutionStatus.CALL_DEPTH_EXCEEDED, limited.result().status());
        record(limited, "maxCallDepth=2,maxInstructions=100000");

        Outcome instructions = execute("instruction_budget", compile("i = 0\nwhile True:\n    i = i + 1\n"),
                profile(2_000, 64, 4_194_304, 1_000), null, null);
        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, instructions.result().status());
        assertTrue(instructions.instructions() <= 2_000);
        record(instructions, "maxInstructions=2000");
    }

    @Test
    void collectionsAllocationAndGarbageCollectionStayBounded() {
        Outcome collection = execute("large_collection", compile("values = [x for x in range(2000)]\nresult = len(values)\n"),
                profile(200_000, 64, 16_777_216, 5_000), null, null);
        assertTrue(collection.result().isSuccess(), collection.result().diagnostics().toString());
        assertEquals(2000, ((IntValue) collection.result().globals().get("result")).value());
        record(collection, "maxCollectionElements=5000,maxMemoryBytes=16777216");

        Outcome rejected = execute("collection_over_limit", compile("values = [x for x in range(100)]\n"),
                profile(100_000, 64, 4_194_304, 16), null, null);
        assertEquals(VmExecutionStatus.MEMORY_LIMIT_EXCEEDED, rejected.result().status());
        record(rejected, "maxCollectionElements=16");

        String allocationSource = "values = []\n"
                + "i = 0\n"
                + "while i < 300:\n"
                + "    values = [i]\n"
                + "    i = i + 1\n"
                + "result = len(values)\n";
        Outcome allocation = execute("allocation_gc_pressure", compile(allocationSource),
                profile(100_000, 64, 1_000_000, 1_000), null, null);
        assertTrue(allocation.result().isSuccess(), allocation.result().diagnostics().toString());
        assertTrue(allocation.peakLogicalMemory() <= 1_000_000);
        record(allocation, "maxMemoryBytes=1000000,allocations=300");
    }

    @Test
    void cyclicGraphsAreTracedAndReclaimed() {
        ManagedHeap heap = new ManagedHeap();
        ValueRuntime values = new ValueRuntime();
        ListValue rooted = values.list();
        rooted.add(rooted);
        heap.allocate(rooted, rooted.resourceBytes(), true, null);
        heap.collect(List.of(rooted));
        assertTrue(heap.isManaged(rooted));
        heap.collect(List.of());
        assertFalse(heap.isManaged(rooted));
        for (int index = 0; index < 100; index++) {
            ListValue cyclic = values.list();
            cyclic.add(cyclic);
            heap.allocate(cyclic, cyclic.resourceBytes(), true, null);
        }
        long start = System.nanoTime();
        heap.collect(List.of());
        long duration = System.nanoTime() - start;
        assertEquals(0, heap.managedObjectCount());
        assertTrue(heap.reclaimedObjectCount() >= 101);
        record("cyclic_graph_gc", VmExecutionStatus.COMPLETED, 0, heap.usedBytes(), heap.peakBytes(), duration,
                "objects=101,roots=0");
    }

    @Test
    void largeModuleGraphUsesCanonicalLoader() {
        MapModuleLoader loader = new MapModuleLoader();
        for (int index = 0; index < 20; index++) {
            String source = index == 0 ? "value = 0\nexport value\n"
                    : "from module_" + (index - 1) + " import value as previous\nvalue = previous + 1\nexport value\n";
            loader.register("module_" + index, compile(source));
        }
        PbcModule main = compile("from module_19 import value\nprint(value)\n");
        List<String> output = new ArrayList<>();
        Outcome outcome = execute("module_graph_20", main, profile(100_000, 64, 4_194_304, 1_000), loader, output);
        assertTrue(outcome.result().isSuccess(), outcome.result().diagnostics().toString());
        assertEquals(List.of("19"), output);
        record(outcome, "modules=20,maxModules=64");
    }

    @Test
    void manyTasksAndCancellationRemainCooperative() {
        StringBuilder source = new StringBuilder("async def worker(value):\n    return value\n");
        for (int index = 0; index < 16; index++) {
            source.append("task").append(index).append(" = spawn(worker(").append(index).append("))\n");
        }
        source.append("total = 0\n");
        for (int index = 0; index < 16; index++) {
            source.append("total = total + await task").append(index).append('\n');
        }
        source.append("result = total\n");
        Outcome tasks = execute("async_tasks_16", compile(source.toString()),
                profile(200_000, 64, 4_194_304, 1_000), null, null);
        assertTrue(tasks.result().isSuccess(), tasks.result().diagnostics().toString());
        assertEquals(120, ((IntValue) tasks.result().globals().get("result")).value());
        record(tasks, "tasks=16,maxTasks=64,maxSuspendedTasks=64");

        PbcModule cancellable = compile("async def worker():\n    while True:\n        pass\ntask = spawn(worker())\nwhile True:\n    pass\n");
        VmExecutionSession session = VirtualMachine.createSession(cancellable, profile(100_000, 64, 4_194_304, 1_000))
                .sessionOrThrow();
        long start = System.nanoTime();
        long instructions = 0;
        for (int index = 0; index < 20 && !session.isTerminated(); index++) {
            instructions += session.runSlice(10).instructionsExecuted();
        }
        session.requestCancellation();
        for (int index = 0; index < 1_000 && !session.isTerminated(); index++) {
            instructions += session.runSlice(100).instructionsExecuted();
        }
        assertTrue(session.isTerminated());
        VmExecutionResult result = session.result().orElseThrow();
        assertEquals(VmExecutionStatus.CANCELLED, result.status());
        long logical = session.context().heap().usedBytes();
        long peak = session.context().heap().peakBytes();
        long duration = System.nanoTime() - start;
        session.release();
        record("cancellation_under_load", result.status(), instructions, logical, peak, duration,
                "maxInstructions=100000,cancelAfterSlices=20");
    }

    @Test
    void repeatedSessionsAndVerificationCachePressureReleaseCleanly() {
        PbcModule module = compile("def f():\n    return 1\n");
        long start = System.nanoTime();
        long instructions = 0;
        for (int index = 0; index < 50; index++) {
            VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                    .sessionOrThrow();
            while (!session.isTerminated()) {
                instructions += session.runSlice(100).instructionsExecuted();
            }
            assertTrue(session.result().orElseThrow().isSuccess());
            session.release();
        }
        long duration = System.nanoTime() - start;
        record("session_reuse_50", VmExecutionStatus.COMPLETED, instructions, 0, 0, duration, "sessions=50");

        PbcModule first = null;
        start = System.nanoTime();
        for (int index = 0; index < 80; index++) {
            PbcModule current = compile("value = " + index + "\n");
            if (index == 0) {
                first = current;
            }
            assertTrue(PbcVerifier.verify(current).isValid());
            assertTrue(PbcVerifier.verify(current).isValid());
        }
        assertTrue(first != null && PbcVerifier.verify(first).isValid());
        record("verification_cache_pressure_80", VmExecutionStatus.COMPLETED, 0, 0, 0,
                System.nanoTime() - start, "distinctModules=80,cacheEntries=64");
    }

    private static Outcome execute(String name, PbcModule module, VmExecutionProfile profile,
                                   VmModuleLoader loader, List<String> output) {
        long start = System.nanoTime();
        VmSessionCreationResult created = VirtualMachine.createSession(module, profile, null, null, null,
                output == null ? null : output::add, loader, NativeRegistries.createDefault());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        VmExecutionSession session = created.sessionOrThrow();
        long instructions = 0;
        int slices = 0;
        while (!session.isTerminated() && slices++ < 5_000) {
            instructions += session.runSlice(1_000).instructionsExecuted();
        }
        if (!session.isTerminated()) {
            session.requestCancellation();
            for (int index = 0; index < 100 && !session.isTerminated(); index++) {
                instructions += session.runSlice(100).instructionsExecuted();
            }
        }
        assertTrue(session.isTerminated(), name + " did not reach a terminal state");
        VmExecutionResult result = session.result().orElseThrow();
        long logical = session.context().heap().usedBytes();
        long peak = session.context().heap().peakBytes();
        long duration = System.nanoTime() - start;
        session.release();
        return new Outcome(name, result, instructions, logical, peak, duration);
    }

    private static VmExecutionProfile profile(long maxInstructions, int maxCallDepth, long maxMemoryBytes,
                                               long maxCollectionElements) {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), maxInstructions, maxCallDepth, 256,
                maxMemoryBytes, maxCollectionElements, 64, 64, 64, 65, 64, maxInstructions, 100);
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static void record(Outcome outcome, String limits) {
        record(outcome.workload(), outcome.result().status(), outcome.instructions(), outcome.logicalMemory(),
                outcome.peakLogicalMemory(), outcome.durationNanos(), limits + ",diagnostics=" + outcome.result().diagnostics().stream()
                        .map(VmDiagnostic::code).toList());
    }

    private static void record(String workload, VmExecutionStatus status, long instructions, long logicalMemory,
                               long peakMemory, long durationNanos, String parameters) {
        String line = workload + "|status=" + status + "|instructions=" + instructions + "|logicalBytes=" + logicalMemory
                + "|peakLogicalBytes=" + peakMemory + "|durationNanos=" + durationNanos + "|" + parameters;
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write Stage 15 stress report", error);
        }
    }

    private record Outcome(String workload, VmExecutionResult result, long instructions, long logicalMemory,
                           long peakLogicalMemory, long durationNanos) {
    }
}
