package dev.powerup.runtime;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * M39 profiling microbenchmarks. Breaks the VM execution cost into session
 * creation (which includes full PBC verification), pure slice execution, and
 * release, and compares per-instruction cost across program shapes (constants,
 * arithmetic loop, allocation-heavy list building, nested calls). These are
 * simulated JVM measurements of the JDK-only runtime core, not Minecraft
 * server measurements. Results are appended to
 * {@code build/reports/powerup-benchmarks/m39-profiling.txt}.
 */
class PerformanceProfilingBenchmarkTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/m39-profiling.txt");

    private static final String STANDARD = """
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

    private static final String CONSTANTS = """
            def main():
                return 42
            """;

    private static final String ARITHMETIC_LOOP = """
            def main():
                total = 0
                i = 0
                while i < 500:
                    total = total + i * 3
                    i = i + 1
                return total
            """;

    private static final String ALLOCATION_HEAVY = """
            def rec(n):
                if n <= 0:
                    return 0
                return rec(n - 1) + n

            def main():
                return rec(50)
            """;

    private static final String NESTED_CALLS = """
            def leaf(x):
                return x * 2 + 1

            def mid(x):
                return leaf(x) + leaf(x + 1)

            def main():
                total = 0
                i = 0
                while i < 200:
                    total = total + mid(i)
                    i = i + 1
                return total
            """;

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @Test
    void vmExecutionCostBreakdown() {
        PbcModule module = compile(STANDARD);
        long[] instructions = new long[1];
        long[] createNanos = new long[1];
        long[] sliceNanos = new long[1];
        long[] releaseNanos = new long[1];
        for (int warmup = 0; warmup < 3; warmup++) {
            runBreakdown(module, instructions, createNanos, sliceNanos, releaseNanos);
        }
        long createTotal = 0;
        long sliceTotal = 0;
        long releaseTotal = 0;
        long instructionTotal = 0;
        int iterations = 10;
        for (int index = 0; index < iterations; index++) {
            long[] c = new long[1];
            long[] s = new long[1];
            long[] r = new long[1];
            long[] i2 = new long[1];
            runBreakdown(module, i2, c, s, r);
            createTotal += c[0];
            sliceTotal += s[0];
            releaseTotal += r[0];
            instructionTotal += i2[0];
        }
        record("m39_vm_create_ns_per_run", createTotal / iterations);
        record("m39_vm_slices_ns_per_run", sliceTotal / iterations);
        record("m39_vm_release_ns_per_run", releaseTotal / iterations);
        record("m39_vm_instructions_per_run", instructionTotal / iterations);
        record("m39_vm_pure_execution_ns_per_instruction",
                instructionTotal == 0 ? 0 : sliceTotal / instructionTotal);
        record("m39_vm_overhead_ns_per_instruction",
                instructionTotal == 0 ? 0 : (createTotal + releaseTotal) / instructionTotal);
    }

    private static void runBreakdown(PbcModule module, long[] instructions, long[] createNanos,
                                     long[] sliceNanos, long[] releaseNanos) {
        long start = System.nanoTime();
        VmExecutionSession session = newSession(module);
        createNanos[0] = System.nanoTime() - start;
        start = System.nanoTime();
        long count = 0;
        while (!session.isTerminated()) {
            count += session.runSlice(1000).instructionsExecuted();
        }
        sliceNanos[0] = System.nanoTime() - start;
        instructions[0] = count;
        start = System.nanoTime();
        session.release();
        releaseNanos[0] = System.nanoTime() - start;
        assertTrue(session.result().isPresent()
                && session.result().orElseThrow().status().name().equals("COMPLETED"));
    }

    @Test
    void vmProgramShapeComparison() {
        shape("m39_shape_constants", CONSTANTS);
        shape("m39_shape_arithmetic_loop", ARITHMETIC_LOOP);
        shape("m39_shape_allocation_heavy", ALLOCATION_HEAVY);
        shape("m39_shape_nested_calls", NESTED_CALLS);
        shape("m39_shape_standard", STANDARD);
    }

    private static void shape(String name, String source) {
        PbcModule module = compile(source);
        long[] instructions = new long[1];
        long[] sliceNanos = new long[1];
        for (int warmup = 0; warmup < 3; warmup++) {
            measureShape(module, instructions, sliceNanos);
        }
        long totalNanos = 0;
        long totalInstructions = 0;
        int iterations = 10;
        for (int index = 0; index < iterations; index++) {
            long[] i2 = new long[1];
            long[] s = new long[1];
            measureShape(module, i2, s);
            totalNanos += s[0];
            totalInstructions += i2[0];
        }
        record(name + "_instructions_per_run", totalInstructions / iterations);
        record(name + "_ns_per_instruction",
                totalInstructions == 0 ? 0 : totalNanos / totalInstructions);
    }

    private static void measureShape(PbcModule module, long[] instructions, long[] sliceNanos) {
        VmExecutionSession session = newSession(module);
        long start = System.nanoTime();
        long count = 0;
        while (!session.isTerminated()) {
            count += session.runSlice(1000).instructionsExecuted();
        }
        sliceNanos[0] = System.nanoTime() - start;
        instructions[0] = count;
        session.release();
        assertTrue(session.result().isPresent()
                && session.result().orElseThrow().status().name().equals("COMPLETED"));
    }

    @Test
    void heapIdleCollectionCheckCost() {
        ManagedHeap heap = new ManagedHeap();
        for (int index = 0; index < 1_000; index++) {
            heap.collectIfRequested();
        }
        long start = System.nanoTime();
        int iterations = 100_000;
        for (int index = 0; index < iterations; index++) {
            heap.collectIfRequested();
        }
        long total = System.nanoTime() - start;
        record("m39_heap_idle_collect_check_ns_per_call", total / iterations);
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
}
