package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.MapModuleLoader;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Stage15BenchmarkTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/stage15-benchmarks.csv");
    private static final Path ENVIRONMENT = Path.of("build/reports/powerup-benchmarks/stage15-benchmark-environment.txt");
    private static final int WARMUP = 2;
    private static final int ITERATIONS = 7;

    @BeforeAll
    static void initializeReport() throws IOException {
        Files.deleteIfExists(REPORT);
        Files.deleteIfExists(ENVIRONMENT);
        Files.createDirectories(REPORT.getParent());
        Runtime runtime = Runtime.getRuntime();
        String environment = "javaVersion=" + System.getProperty("java.version") + "\n"
                + "javaVendor=" + System.getProperty("java.vendor") + "\n"
                + "osName=" + System.getProperty("os.name") + "\n"
                + "osArch=" + System.getProperty("os.arch") + "\n"
                + "processors=" + runtime.availableProcessors() + "\n"
                + "maxHeapBytes=" + runtime.maxMemory() + "\n"
                + "warmup=" + WARMUP + "\niterations=" + ITERATIONS + "\n";
        Files.writeString(ENVIRONMENT, environment, StandardCharsets.UTF_8);
        Files.writeString(REPORT, "category,host,medianNanos,p95Nanos,minNanos,maxNanos,samplesNanos\n",
                StandardCharsets.UTF_8);
    }

    @Test
    void languageAndVmBenchmarkCampaign() {
        measureSourceCategory("arithmetic", "total = 0\ni = 0\nwhile i < 500:\n    total = total + i * 3\n    i = i + 1\nresult = total\n");
        measureSourceCategory("function_calls_recursion", "def f(n):\n    if n == 0:\n        return 0\n    return f(n - 1) + n\nresult = f(20)\n");
        measureSourceCategory("collection_iteration", "values = [x for x in range(200)]\ntotal = 0\nfor value in values:\n    total = total + value\nresult = total\n");
        measureSourceCategory("dictionary_lookup", "mapping = {x: x * 2 for x in range(100)}\ntotal = 0\nfor x in range(100):\n    total = total + mapping[x]\nresult = total\n");
        measureSourceCategory("string_processing", "import string\ntext = \"abcd\"\nfor i in range(100):\n    text = string.replace(text, \"a\", \"a\")\nresult = len(text)\n");
        measureSourceCategory("comprehension_slicing", "values = [x * x for x in range(100)]\nresult = len(values[10:50])\n");
        measureSourceCategory("object_method_calls", "class Box:\n    field value\n    def __init__(self, value):\n        self.value = value\n    def get(self):\n        return self.value\ntotal = 0\nfor i in range(50):\n    box = Box(i)\n    total = total + box.get()\nresult = total\n");
        measureSourceCategory("generator_execution", "def values():\n    yield 1\n    yield 2\n    yield 3\ntotal = 0\nfor value in values():\n    total = total + value\nresult = total\n");
        measureSourceCategory("allocation_gc_pressure", "values = []\ni = 0\nwhile i < 200:\n    values = [i]\n    i = i + 1\nresult = len(values)\n");
    }

    @Test
    void moduleAsyncVfsPbcAndStartupBenchmarkCampaign() {
        measureModuleImports();
        measureSourceCategory("async_task_switching", "async def worker(value):\n    return value\ntask0 = spawn(worker(1))\ntask1 = spawn(worker(2))\ntask2 = spawn(worker(3))\ntask3 = spawn(worker(4))\nresult = await task0 + await task1 + await task2 + await task3\n");
        measureVfs();
        measurePbcLoadingAndVerification();
        measureStartupOverhead();
    }

    private static void measureSourceCategory(String category, String source) {
        RuntimeLimits limits = limits();
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source(category, source), limits, true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        try (StandaloneRuntime runtime = runtime(limits, CapabilityPolicy.defaults())) {
            measure(category, "canonical", () -> canonical(compiled.module(), limits, null, null));
            measure(category, "standalone", () -> standalone(runtime,
                    ProgramSource.pbc(category, compiled.pbc()), List.of()));
        }
    }

    private static void measureModuleImports() {
        RuntimeLimits limits = limits();
        SourceCompilationResult helper = ProgramCompiler.compile(ProgramSource.source("helper",
                "def answer():\n    return 42\nexport answer\n"), limits, true);
        SourceCompilationResult main = ProgramCompiler.compile(ProgramSource.source("main",
                "import helper\nresult = helper.answer()\n"), limits, true);
        assertTrue(helper.success() && main.success());
        MapModuleLoader loader = new MapModuleLoader().register("helper", helper.module());
        try (StandaloneRuntime runtime = runtime(limits, CapabilityPolicy.defaults())) {
            measure("module_imports", "canonical", () -> canonical(main.module(), limits, loader, null));
            measure("module_imports", "standalone", () -> standalone(runtime, ProgramSource.pbc("main", main.pbc()),
                    List.of(ProgramSource.pbc("helper", helper.pbc()))));
        }
    }

    private static void measureVfs() {
        RuntimeLimits limits = limits();
        String source = "handle = powerup.file.open(\"/data/bench\", \"w\")\n"
                + "powerup.file.write(handle, \"benchmark\")\n"
                + "powerup.file.close(handle)\n"
                + "reader = powerup.file.open(\"/data/bench\", \"r\")\n"
                + "text = powerup.file.read(reader, -1)\n"
                + "powerup.file.close(reader)\n";
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source("vfs_bench", source), limits, true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        try (StandaloneRuntime runtime = runtime(limits, CapabilityPolicy.defaults().with(
                CapabilityPolicy.Capability.VIRTUAL_STORAGE))) {
            measure("vfs_operations", "standalone", () -> standalone(runtime,
                    ProgramSource.pbc("vfs_bench", compiled.pbc()), List.of()));
        }
        StorageProfile profile = limits.toStorageProfile();
        InMemoryStorageBackend backend = new InMemoryStorageBackend(profile);
        ComputerFileSystem files = new ComputerFileSystem(backend, profile,
                new ProgramRepository(backend, PbcVerificationProfile.defaults()));
        measure("vfs_operations", "canonical_vfs_backend", () -> {
            if (files.exists("/data/bench")) {
                files.deleteFile("/data/bench");
            }
            files.write("/data/bench", "benchmark".getBytes(StandardCharsets.UTF_8));
            files.append("/data/bench", "!".getBytes(StandardCharsets.UTF_8));
            assertTrue(files.read("/data/bench").length == 10);
            files.deleteFile("/data/bench");
        });
        backend.close();
    }

    private static void measurePbcLoadingAndVerification() {
        RuntimeLimits limits = limits();
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source("pbc_bench", "value = 42\n"),
                limits, true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        byte[] pbc = compiled.pbc();
        measure("pbc_loading_verification", "canonical", () -> {
            PbcDecodingResult decoded = PbcCodec.decode(pbc);
            assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
            assertTrue(PbcVerifier.verify(decoded.moduleOrThrow()).isValid());
        });
        try (StandaloneRuntime runtime = runtime(limits, CapabilityPolicy.defaults())) {
            measure("pbc_loading_verification", "standalone", () -> standalone(runtime,
                    ProgramSource.pbc("pbc_bench", pbc), List.of()));
        }
    }

    private static void measureStartupOverhead() {
        RuntimeLimits limits = limits();
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source("startup_bench", "value = 1\n"),
                limits, true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        measure("standalone_startup", "standalone", () -> {
            try (StandaloneRuntime runtime = runtime(limits, CapabilityPolicy.defaults())) {
                RuntimeResult result = runtime.executePbc("startup_bench", compiled.pbc());
                assertTrue(result.isSuccess(), result.diagnostics().toString());
            }
        });
        measure("canonical_session_startup", "canonical", () -> canonical(compiled.module(), limits, null, null));
    }

    private static RuntimeLimits limits() {
        return RuntimeLimits.builder().maxInstructions(2_000_000).maxMemoryBytes(64_000_000)
                .maxCollectionElements(100_000).maxOutputBytes(1_048_576).build();
    }

    private static StandaloneRuntime runtime(RuntimeLimits limits, CapabilityPolicy capabilities) {
        return StandaloneRuntime.create(StandaloneTestSupport.configuration(limits, capabilities,
                new ByteArrayOutputStream(), new ByteArrayOutputStream()));
    }

    private static void canonical(dev.powerup.runtime.pbc.PbcModule module, RuntimeLimits limits,
                                  MapModuleLoader loader, List<String> output) {
        VmExecutionProfile profile = limits.toVmExecutionProfile();
        VmSessionCreationResult created = VirtualMachine.createSession(module, profile, null, null, null,
                output == null ? null : output::add, loader, dev.powerup.runtime.vm.NativeRegistries.createDefault());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        VmExecutionSession session = created.sessionOrThrow();
        while (!session.isTerminated()) {
            session.runSlice(10_000);
        }
        assertTrue(session.result().orElseThrow().isSuccess(), session.result().orElseThrow().diagnostics().toString());
        session.release();
    }

    private static void standalone(StandaloneRuntime runtime, ProgramSource program, List<ProgramSource> modules) {
        RuntimeSession session = runtime.createSession(program, modules);
        try {
            RuntimeResult result = session.run();
            assertTrue(result.isSuccess(), result.diagnostics().toString());
        } finally {
            session.close();
        }
    }

    private static void measure(String category, String host, BenchmarkOperation operation) {
        try {
            for (int index = 0; index < WARMUP; index++) {
                operation.run();
            }
            long[] samples = new long[ITERATIONS];
            for (int index = 0; index < ITERATIONS; index++) {
                long start = System.nanoTime();
                operation.run();
                samples[index] = System.nanoTime() - start;
            }
            long[] sorted = samples.clone();
            Arrays.sort(sorted);
            long median = sorted[sorted.length / 2];
            long p95 = sorted[(int) Math.ceil(sorted.length * 0.95) - 1];
            String line = category + "," + host + "," + median + "," + p95 + "," + sorted[0] + ","
                    + sorted[sorted.length - 1] + "," + Arrays.toString(samples).replace(" ", "").replace(",", ";");
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.APPEND);
            System.out.println("BENCH_STAGE15 " + line);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write benchmark report", error);
        } catch (Exception error) {
            throw new AssertionError("Benchmark operation failed: " + category + "/" + host, error);
        }
    }

    @FunctionalInterface
    private interface BenchmarkOperation {
        void run() throws Exception;
    }
}
